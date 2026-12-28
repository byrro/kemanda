// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.softlock

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings

/**
 * The watcher: polls usage access for which app is in front, while the screen is on, and covers
 * blocked distractions. In the real app this loop lives in the VPN's service.
 */
class WatcherService : Service() {
  companion object {
    private const val CH_STATUS = "status"
    private const val CH_ALERT = "alerts"
    private const val ID_STATUS = 1
    private const val ID_ALERT = 2

    @Volatile var running = false
      private set

    @Volatile var lastStatus = ""
      private set

    fun start(ctx: Context) {
      Store.init(ctx)
      Store.watcherWanted = true
      ctx.startForegroundService(Intent(ctx, WatcherService::class.java))
    }

    fun stop(ctx: Context) {
      Store.init(ctx)
      Store.watcherWanted = false
      ctx.stopService(Intent(ctx, WatcherService::class.java))
    }

    fun usageAccessOn(ctx: Context): Boolean {
      val ops = ctx.getSystemService(AppOpsManager::class.java)
      val mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
      return if (mode == AppOpsManager.MODE_DEFAULT) {
        ctx.checkSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
      } else mode == AppOpsManager.MODE_ALLOWED
    }

    fun overlayOn(ctx: Context) = Settings.canDrawOverlays(ctx)
  }

  private lateinit var worker: HandlerThread
  private lateinit var bg: Handler
  private val main = Handler(Looper.getMainLooper())
  private lateinit var usm: UsageStatsManager
  private lateinit var pm: PowerManager
  private lateinit var overlay: OverlayCover

  // Activity state from usage events: package -> (activity class -> last event type).
  private val activities = HashMap<String, HashMap<String, Int>>()
  /** When each package last became visible (event time), for the latency log. */
  private val visibleSince = HashMap<String, Long>()
  /** When each package became paused without a resumed activity (event time). */
  private val pausedOnlySince = HashMap<String, Long>()
  private var lastResumed: String? = null
  private val fgServices = HashSet<String>()
  private var queriedUntil = 0L
  /** Events in the overlap window we've already handled. */
  private val seen = LinkedHashMap<String, Long>()

  private var usageOk = true
  private var overlayOk = true
  private var screenOn = true
  private var polls = 0L
  private var pollNanos = 0L
  private var screenOnSince = SystemClock.elapsedRealtime()
  private var screenOnMs = 0L
  private val cpuAtStart = Process.getElapsedCpuTime()
  private var lastStatsLog = SystemClock.elapsedRealtime()
  private var stillVisibleSince = 0L
  private var lastCoverPkg: String? = null
  private var episodeStart = 0L
  private var broughtToFront = false

  private val opsListener = AppOpsManager.OnOpChangedListener { op, pkg ->
    if (pkg == packageName) bg.post { checkPermissions("appops:$op") }
  }

  private val screenReceiver =
      object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
          when (i.action) {
            Intent.ACTION_SCREEN_ON -> bg.post {
              if (!screenOn) {
                screenOn = true
                screenOnSince = SystemClock.elapsedRealtime()
                checkPermissions("screen_on", repostAlert = true)
                bg.removeCallbacks(tick)
                bg.post(tick)
              }
            }
            Intent.ACTION_SCREEN_OFF -> bg.post {
              if (screenOn) {
                screenOn = false
                screenOnMs += SystemClock.elapsedRealtime() - screenOnSince
                bg.removeCallbacks(tick)
              }
            }
          }
        }
      }

  private val packageReceiver =
      object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
          val pkg = i.data?.schemeSpecificPart ?: return
          val replacing = i.getBooleanExtra(Intent.EXTRA_REPLACING, false)
          bg.post {
            Classifier.forget(pkg)
            val v = Classifier.verdict(this@WatcherService, pkg)
            Store.log("installed", mapOf("pkg" to pkg, "replacing" to replacing, "blocked" to v.blocked,
                "reason" to v.reason, "scanMs" to v.scanMs))
          }
        }
      }

  private val tick =
      object : Runnable {
        override fun run() {
          val t0 = System.nanoTime()
          try {
            poll()
          } catch (t: Throwable) {
            Store.log("poll_error", mapOf("error" to t.toString()))
          }
          pollNanos += System.nanoTime() - t0
          polls++
          if (screenOn) bg.postDelayed(this, Store.intervalMs)
        }
      }

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    Store.init(this)
    usm = getSystemService(UsageStatsManager::class.java)
    pm = getSystemService(PowerManager::class.java)
    overlay = OverlayCover(this)
    AudioGrab.coverUp = { CoverState.screenResumedFor != null || overlay.shownFor != null }
    createChannels()
    worker = HandlerThread("watcher").apply { start() }
    bg = Handler(worker.looper)
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    try {
      startForeground(ID_STATUS, statusNotification("Starting"), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    } catch (e: Exception) {
      Store.log("fgs_start_error", mapOf("error" to e.toString()))
      stopSelf()
      return START_NOT_STICKY
    }
    if (!running) {
      running = true
      Store.log("watcher_start", mapOf("intervalMs" to Store.intervalMs, "mode" to Store.mode.name,
          "restarted" to (intent == null)))
      val ops = getSystemService(AppOpsManager::class.java)
      ops.startWatchingMode(AppOpsManager.OPSTR_GET_USAGE_STATS, packageName, opsListener)
      ops.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, opsListener)
      registerReceiver(screenReceiver, IntentFilter().apply {
        addAction(Intent.ACTION_SCREEN_ON)
        addAction(Intent.ACTION_SCREEN_OFF)
      })
      registerReceiver(packageReceiver, IntentFilter().apply {
        addAction(Intent.ACTION_PACKAGE_ADDED)
        addDataScheme("package")
      })
      screenOn = pm.isInteractive
      bg.post {
        checkPermissions("start", repostAlert = true)
        if (screenOn) tick.run()
      }
    }
    return START_STICKY
  }

  override fun onDestroy() {
    running = false
    Store.log("watcher_stop", statsFields())
    runCatching { getSystemService(AppOpsManager::class.java).stopWatchingMode(opsListener) }
    runCatching { unregisterReceiver(screenReceiver) }
    runCatching { unregisterReceiver(packageReceiver) }
    bg.removeCallbacksAndMessages(null)
    worker.quitSafely()
    main.post { overlay.hide() }
    super.onDestroy()
  }

  private fun statsFields(): Map<String, Any?> {
    val on = screenOnMs + if (screenOn) SystemClock.elapsedRealtime() - screenOnSince else 0
    return mapOf(
        "polls" to polls,
        "pollCpuMs" to pollNanos / 1_000_000,
        "processCpuMs" to (Process.getElapsedCpuTime() - cpuAtStart),
        "screenOnMs" to on,
        "intervalMs" to Store.intervalMs)
  }

  // ---- Permissions ----

  private fun checkPermissions(why: String, repostAlert: Boolean = false) {
    val u = usageAccessOn(this)
    val o = overlayOn(this)
    val changed = u != usageOk || o != overlayOk
    if (changed) Store.log("permission", mapOf("usageAccess" to u, "overlay" to o, "why" to why))
    usageOk = u
    overlayOk = o
    if (changed || repostAlert || why == "start") updateNotifications(repostAlert || changed)
  }

  private fun createChannels() {
    val nm = getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel(CH_STATUS, "Watcher status", NotificationManager.IMPORTANCE_LOW))
    nm.createNotificationChannel(NotificationChannel(CH_ALERT, "Protection off", NotificationManager.IMPORTANCE_HIGH))
  }

  private fun openAppIntent(): PendingIntent =
      PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

  private fun statusNotification(text: String): Notification =
      Notification.Builder(this, CH_STATUS)
          .setSmallIcon(R.drawable.ic_launcher)
          .setContentTitle("Kemanda soft lock")
          .setContentText(text)
          .setContentIntent(openAppIntent())
          .setOngoing(true)
          .build()

  private fun updateNotifications(alert: Boolean) {
    val nm = getSystemService(NotificationManager::class.java)
    val missing = buildList {
      if (!usageOk) add("usage access")
      if (!overlayOk) add("display over other apps")
    }
    lastStatus = if (missing.isEmpty()) "Watching. Distractions are covered." else "Protection off: ${missing.joinToString(" and ")} is off"
    nm.notify(ID_STATUS, statusNotification(lastStatus))
    if (missing.isEmpty()) {
      nm.cancel(ID_ALERT)
    } else if (alert) {
      nm.notify(ID_ALERT,
          Notification.Builder(this, CH_ALERT)
              .setSmallIcon(R.drawable.ic_launcher)
              .setContentTitle("Kemanda protection is off")
              .setContentText("Turn ${missing.joinToString(" and ")} back on. Tap to fix.")
              .setContentIntent(openAppIntent())
              .setAutoCancel(true)
              .build())
    }
  }

  // ---- Watching ----

  private fun poll() {
    if (SystemClock.elapsedRealtime() - lastStatsLog > 15 * 60_000L) {
      lastStatsLog = SystemClock.elapsedRealtime()
      Store.log("stats", statsFields())
    }
    // Cheap enough to check every tick; catches a missed app-ops callback.
    if (usageAccessOn(this) != usageOk || overlayOn(this) != overlayOk) checkPermissions("poll")
    if (!usageOk) return

    val now = System.currentTimeMillis()
    // Overlap the last query by 2 s: an event can be stamped just before it's stored.
    val from = if (queriedUntil == 0L) now - 10 * 60_000L else queriedUntil - 2_000
    val events = usm.queryEvents(from, now)
    queriedUntil = now
    val e = UsageEvents.Event()
    while (events.hasNextEvent()) {
      events.getNextEvent(e)
      val ts = e.timeStamp
      if (ts > now + 1_000) continue // future-stamped junk
      val key = "$ts|${e.packageName}|${e.className}|${e.eventType}"
      if (seen.containsKey(key)) continue
      seen[key] = ts
      handle(e)
    }
    val it = seen.entries.iterator()
    while (it.hasNext()) if (it.next().value < now - 5_000) it.remove()

    decide(now)
  }

  private fun handle(e: UsageEvents.Event) {
    val pkg = e.packageName ?: return
    val cls = e.className ?: ""
    when (e.eventType) {
      UsageEvents.Event.ACTIVITY_RESUMED -> {
        val wasVisible = isVisible(pkg)
        val m = activities.getOrPut(pkg) { HashMap() }
        // Another activity of the same app resumed: a paused one behind it is either stopped soon
        // or finished without a "stopped" event (trampolines), so don't keep it around.
        m.entries.removeAll { it.value == UsageEvents.Event.ACTIVITY_PAUSED }
        m[cls] = e.eventType
        lastResumed = pkg
        if (!wasVisible) visibleSince[pkg] = e.timeStamp
      }
      UsageEvents.Event.ACTIVITY_PAUSED -> {
        val wasVisible = isVisible(pkg)
        activities.getOrPut(pkg) { HashMap() }[cls] = e.eventType
        if (!wasVisible) visibleSince[pkg] = e.timeStamp
      }
      UsageEvents.Event.ACTIVITY_STOPPED -> {
        activities[pkg]?.remove(cls)
        if (activities[pkg]?.isEmpty() == true) activities.remove(pkg)
      }
      else -> {}
    }
    // Track since when the app is paused but not stopped.
    when {
      isResumed(pkg) -> pausedOnlySince.remove(pkg)
      isVisible(pkg) -> pausedOnlySince.putIfAbsent(pkg, e.timeStamp)
      else -> pausedOnlySince.remove(pkg)
    }
    when (e.eventType) {
      UsageEvents.Event.FOREGROUND_SERVICE_START -> {
        if (fgServices.add(pkg) && pkg != packageName) Store.log("fgs_start", mapOf("pkg" to pkg))
        // A blocked app started a background service, likely playback from media controls or
        // background play: take audio focus so it pauses. Only for fresh events, not the replay.
        if (pkg != packageName && System.currentTimeMillis() - e.timeStamp < 10_000) {
          val v = Classifier.verdict(this, pkg)
          if (v.blocked && !Store.inSession(pkg)) AudioGrab.pulse(this, pkg)
        }
      }
      UsageEvents.Event.FOREGROUND_SERVICE_STOP -> fgServices.remove(pkg)
    }
  }

  /** Visible: an activity resumed, or paused but not stopped (picture-in-picture, split screen). */
  private fun isVisible(pkg: String) = activities[pkg]?.isNotEmpty() == true

  /**
   * Visible for covering: resumed, or paused for more than 3 s. Leaving an app passes through
   * "paused" for up to a couple of seconds before "stopped"; picture-in-picture stays paused.
   */
  private fun needsCover(pkg: String, now: Long) =
      isResumed(pkg) || (isVisible(pkg) && now - (pausedOnlySince[pkg] ?: now) > 3_000)

  private fun isResumed(pkg: String) = activities[pkg]?.values?.any { it == UsageEvents.Event.ACTIVITY_RESUMED } == true

  private fun launchScreen(req: CoverRequest, bringAppFirst: Boolean = false) {
    CoverState.screenLaunchedAt = SystemClock.elapsedRealtime()
    CoverState.screenPending = true
    main.post {
      try {
        // Bringing the app to the front first expands a picture-in-picture window, so the cover
        // screen can then send it to the background.
        if (bringAppFirst) CoverView.openApp(this, req.pkg)
        startActivity(CoverActivity.intent(this, req))
      } catch (e: Exception) {
        Store.log("screen_error", mapOf("pkg" to req.pkg, "error" to e.toString()))
      }
    }
  }

  private fun decide(now: Long) {
    val blocked =
        activities.keys
            .filter { it != packageName && needsCover(it, now) }
            .filter { (CoverState.graceUntil[it] ?: 0L) < now }
            .map { Classifier.verdict(this, it) }
            .filter { it.blocked && !Store.inSession(it.pkg) }
    if (blocked.isEmpty()) {
      stillVisibleSince = 0
      lastCoverPkg = null
      main.post { if (overlay.shownFor != null) overlay.hide() }
      return
    }
    // The most recently shown one.
    val v = blocked.maxBy { visibleSince[it.pkg] ?: 0L }
    val req = CoverRequest(v.pkg, v.label, v.reason, visibleSince[v.pkg] ?: now, now)
    if (lastCoverPkg != v.pkg) {
      lastCoverPkg = v.pkg
      episodeStart = now
      broughtToFront = false
      stillVisibleSince = 0
      Store.log("detected", mapOf("pkg" to v.pkg, "reason" to v.reason, "resumed" to isResumed(v.pkg),
          "eventToDetectedMs" to (now - req.eventTs), "mode" to Store.mode.name))
    }
    val mode = Store.mode
    val screenUp = CoverState.screenResumedFor != null
    if (mode == CoverMode.SCREEN || mode == CoverMode.AUTO) {
      // Open the cover screen unless a launch is still on its way (retry after 3 s).
      val pending = CoverState.screenPending && SystemClock.elapsedRealtime() - CoverState.screenLaunchedAt < 3_000
      if (!screenUp && !pending) launchScreen(req)
    }
    val useOverlay =
        when (mode) {
          CoverMode.OVERLAY -> true
          CoverMode.SCREEN -> false
          CoverMode.AUTO -> {
            if (screenUp) {
              // Still visible after the cover screen came up: pop-up window, split screen, PiP.
              if (stillVisibleSince == 0L) stillVisibleSince = now
              val stuck = now - stillVisibleSince
              if (!isResumed(v.pkg) && !broughtToFront && stuck > 1_000) {
                // Visible but not resumed: likely picture-in-picture. Expand it, then cover.
                broughtToFront = true
                Store.log("bring_to_front", mapOf("pkg" to v.pkg))
                launchScreen(req, bringAppFirst = true)
                false
              } else stuck > if (broughtToFront) 3_000 else 1_000
            } else {
              stillVisibleSince = 0
              // The cover screen didn't come up within 3 s: fall back to the overlay.
              now - episodeStart > 3_000
            }
          }
        }
    if (useOverlay && overlayOk) {
      main.post {
        if (overlay.shownFor != req.pkg) {
          Store.log("overlay_show", mapOf("pkg" to req.pkg, "screenUp" to screenUp, "mode" to mode.name))
          overlay.show(req)
        }
      }
    }
  }
}
