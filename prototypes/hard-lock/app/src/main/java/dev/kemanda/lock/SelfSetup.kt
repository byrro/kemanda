// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.lock

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import dev.kemanda.lock.adb.AdbClient
import dev.kemanda.lock.adb.AdbKey
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.Executors

/**
 * Hard lock setup with no computer: Kemanda pairs with this phone's own Wireless debugging and
 * runs `dpm set-device-owner` on itself, the way Shizuku starts its server.
 *
 * The user turns on developer options and Wireless debugging and opens "Pair device with pairing
 * code". The pairing dialog closes when Settings goes to the background, so the code is typed
 * into this service's notification. Each step is timestamped for the research ([timeline]).
 */
class SetupService : Service() {
  private val main = Handler(Looper.getMainLooper())
  private val worker = Executors.newSingleThreadExecutor()
  private lateinit var nsd: NsdManager
  private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
  private val observers = mutableListOf<ContentObserver>()
  @Volatile private var pairingPort = 0
  @Volatile private var connectPort = 0
  @Volatile private var busy = false

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    nsd = getSystemService(NsdManager::class.java)
    getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(CHANNEL, "Setup", NotificationManager.IMPORTANCE_HIGH))
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_START -> start()
      ACTION_CODE -> {
        val typed = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_CODE)?.toString() ?: intent.getStringExtra("code")
        val code = typed?.filter { it.isDigit() }
        if (code.isNullOrEmpty()) notify("No code received. Try again.", input = true)
        else onCode(code)
      }
      ACTION_RETRY -> worker.execute { becomeOwner() }
      ACTION_STOP -> stop()
    }
    return START_NOT_STICKY
  }

  private fun start() {
    val n = build("Waiting for you to turn on Wireless debugging", input = false, alert = false)
    if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    else startForeground(NOTIF, n)
    if (running) return
    running = true
    mark(this, "service started")
    watch(DEV_OPTIONS, "developer options") { on ->
      if (on) notify("Developer options are on. Tap here to open them, then turn on Wireless debugging.", input = false, open = devOptionsIntent())
    }
    watch(ADB_WIFI, "wireless debugging") { on ->
      if (on) notify("Now tap \"Wireless debugging\", then \"Pair device with pairing code\".", input = false)
    }
    if (canUseMdns(this)) {
      discover(PAIRING_SERVICE) { port ->
        pairingPort = port
        mark(this, "pairing service found (mDNS) port $port")
        notify("Type the 6-digit pairing code here.", input = true)
      }
      discover(CONNECT_SERVICE) { port ->
        connectPort = port
        mark(this, "connect service found (mDNS) port $port")
      }
    } else {
      mark(this, "no local network permission: will scan loopback instead of mDNS")
      // Without mDNS we can't tell when the dialog opens, so the code field is there from the start.
      notify("When the pairing code shows, type it here.", input = true, alert = false)
    }
  }

  private fun onCode(code: String) {
    if (busy) return
    busy = true
    mark(this, "code entered")
    notify("Pairing…", input = false, alert = false)
    worker.execute {
      try {
        val key = AdbKey.load(filesDir)
        pair(key, code)
        mark(this, "paired")
        becomeOwner(key)
      } catch (e: Exception) {
        mark(this, "pairing failed: $e")
        notify("Pairing failed (${e.message}). Check the code and type it again.", input = true)
      } finally {
        busy = false
      }
    }
  }

  private fun pair(key: AdbKey, code: String) {
    val viaMdns = pairingPort
    if (viaMdns != 0) return AdbClient.pair(viaMdns, code, key, KEY_NAME)
    // No mDNS: try every open loopback port that isn't adbd's own. Each wrong guess at the
    // pairing port costs one of the 20 tries adbd allows; other servers just see a TLS hello.
    val open = AdbClient.openLoopbackPorts()
    mark(this, "loopback ports open: $open")
    var last: Exception? = null
    val adbd = open.firstOrNull { AdbClient.isConnectPort(it) }
    if (adbd != null) connectPort = adbd
    for (port in open) {
      if (port == adbd) continue
      try {
        AdbClient.pair(port, code, key, KEY_NAME)
        mark(this, "pairing port found by scan: $port")
        return
      } catch (e: Exception) {
        last = e
      }
    }
    throw last ?: IllegalStateException("no pairing port found")
  }

  /** Connects with the paired key and makes Kemanda the device owner. */
  private fun becomeOwner(k: AdbKey? = null) {
    val key = k ?: AdbKey.load(filesDir)
    try {
      val port = findConnectPort()
      notify("Paired. Setting up the hard lock…", input = false, alert = false)
      val out = AdbClient.shell(port, key, "dpm set-device-owner $packageName/.LockAdmin 2>&1").trim()
      mark(this, "dpm: $out")
      if (!Lock.isOwner(this)) {
        val accounts = AdbClient.shell(port, key, "dumpsys account 2>&1 | grep -E '^ +Account \\{'").trim()
        val users = AdbClient.shell(port, key, "pm list users 2>&1").trim()
        mark(this, "accounts: ${accounts.ifEmpty { "none" }}; users: $users")
        notify("Couldn't turn on the hard lock: ${out.lineSequence().lastOrNull { it.isNotBlank() } ?: out}. " +
            "Remove the accounts listed in Kemanda, then tap Retry.", input = false, retry = true)
        return
      }
      mark(this, "device owner set")
      if (prefs(this).getBoolean("cleanup", true)) {
        // Developer options first, while the connection still works. Turning off Wireless
        // debugging ends the connection, so it goes last, through the device owner API.
        AdbClient.shell(port, key, "settings put global development_settings_enabled 0 2>&1").let { mark(this, "dev options off: '${it.trim()}'") }
        try {
          Lock.dpm(this).setGlobalSetting(Lock.admin(this), ADB_WIFI, "0")
          mark(this, "wireless debugging off (device owner)")
        } catch (e: Exception) {
          mark(this, "device owner couldn't turn wireless debugging off: $e; using adb")
          runCatching { AdbClient.shell(port, key, "settings put global adb_wifi_enabled 0 2>&1") }
          mark(this, "wireless debugging off (adb)")
        }
      }
      mark(this, "done")
      notify("Done. The hard lock is on. Open Kemanda to choose what to lock.", input = false, done = true)
      main.post { stop(keepNotification = true) }
    } catch (e: Exception) {
      mark(this, "setup failed: $e")
      notify("Setup failed: ${e.message}", input = false, retry = true)
    }
  }

  private fun findConnectPort(): Int {
    repeat(if (canUseMdns(this)) 20 else 1) { // mDNS may still be resolving: wait up to 5 s
      if (connectPort != 0 && AdbClient.isConnectPort(connectPort)) return connectPort
      Thread.sleep(250)
    }
    mark(this, "connect port not found by mDNS, scanning loopback")
    val port = AdbClient.openLoopbackPorts().firstOrNull { AdbClient.isConnectPort(it) }
        ?: throw IllegalStateException("Wireless debugging isn't on")
    mark(this, "connect port found by scan: $port")
    connectPort = port
    return port
  }

  // ---- discovery ----

  private fun discover(type: String, found: (Int) -> Unit) {
    val l = object : NsdManager.DiscoveryListener {
      override fun onDiscoveryStarted(t: String) = mark(this@SetupService, "mDNS discovery started: $t")
      override fun onDiscoveryStopped(t: String) {}
      override fun onStartDiscoveryFailed(t: String, err: Int) = mark(this@SetupService, "mDNS discovery failed: $t error $err")
      override fun onStopDiscoveryFailed(t: String, err: Int) {}
      override fun onServiceLost(info: NsdServiceInfo) {}
      override fun onServiceFound(info: NsdServiceInfo) = resolve(info, found, 0)
    }
    listeners += l
    nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, l)
  }

  @Suppress("DEPRECATION") // resolveService is simplest; this is a prototype
  private fun resolve(info: NsdServiceInfo, found: (Int) -> Unit, attempt: Int) {
    nsd.resolveService(info, object : NsdManager.ResolveListener {
      override fun onResolveFailed(i: NsdServiceInfo, err: Int) {
        if (err == NsdManager.FAILURE_ALREADY_ACTIVE && attempt < 10) main.postDelayed({ resolve(info, found, attempt + 1) }, 300)
        else mark(this@SetupService, "mDNS resolve failed: ${i.serviceName} error $err")
      }

      override fun onServiceResolved(i: NsdServiceInfo) {
        val hosts = if (Build.VERSION.SDK_INT >= 34) i.hostAddresses else listOfNotNull(i.host)
        val mine = hosts.any { it in ownAddresses() }
        mark(this@SetupService, "mDNS ${i.serviceType} ${i.serviceName} at ${hosts.joinToString()} port ${i.port}${if (mine) " (this phone)" else " (another device)"}")
        if (mine) found(i.port)
      }
    })
  }

  private fun ownAddresses(): Set<InetAddress> = NetworkInterface.getNetworkInterfaces().toList()
      .flatMap { it.inetAddresses.toList() }.toSet()

  private fun watch(name: String, label: String, changed: (Boolean) -> Unit) {
    var last = Settings.Global.getInt(contentResolver, name, 0) == 1
    mark(this, "$label ${if (last) "already on" else "off"}")
    val o = object : ContentObserver(main) {
      override fun onChange(selfChange: Boolean) {
        val on = Settings.Global.getInt(contentResolver, name, 0) == 1
        if (on == last) return
        last = on
        mark(this@SetupService, "$label ${if (on) "on" else "off"}")
        if (!busy) changed(on)
      }
    }
    observers += o
    contentResolver.registerContentObserver(Settings.Global.getUriFor(name), false, o)
  }

  private fun stop(keepNotification: Boolean = false) {
    listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
    listeners.clear()
    observers.forEach { contentResolver.unregisterContentObserver(it) }
    observers.clear()
    running = false
    stopForeground(if (keepNotification) STOP_FOREGROUND_DETACH else STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  override fun onDestroy() {
    running = false
    worker.shutdownNow()
    super.onDestroy()
  }

  // ---- notification ----

  private fun notify(text: String, input: Boolean, alert: Boolean = true, open: Intent? = null, retry: Boolean = false, done: Boolean = false) {
    status = text
    getSystemService(NotificationManager::class.java).notify(NOTIF, build(text, input, alert, open, retry, done))
  }

  private fun build(text: String, input: Boolean, alert: Boolean, open: Intent? = null, retry: Boolean = false, done: Boolean = false): Notification {
    status = text
    val app = PendingIntent.getActivity(this, 0, open ?: Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    val b = Notification.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.ic_lock_lock)
        .setContentTitle(if (done) "Kemanda hard lock is on" else "Kemanda hard lock setup")
        .setContentText(text)
        .setStyle(Notification.BigTextStyle().bigText(text))
        .setContentIntent(app)
        .setOnlyAlertOnce(!alert)
        .setOngoing(!done)
        .setAutoCancel(done)
    if (input) {
      val ri = RemoteInput.Builder(KEY_CODE).setLabel("Pairing code").build()
      val pi = PendingIntent.getService(this, 1, Intent(this, SetupService::class.java).setAction(ACTION_CODE),
          PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
      b.addAction(Notification.Action.Builder(null, "Enter code", pi).addRemoteInput(ri).build())
    }
    if (retry) {
      val pi = PendingIntent.getService(this, 2, Intent(this, SetupService::class.java).setAction(ACTION_RETRY), PendingIntent.FLAG_IMMUTABLE)
      b.addAction(Notification.Action.Builder(null, "Retry", pi).build())
    }
    if (!done) {
      val pi = PendingIntent.getService(this, 3, Intent(this, SetupService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
      b.addAction(Notification.Action.Builder(null, "Cancel", pi).build())
    }
    return b.build()
  }

  companion object {
    const val ACTION_START = "dev.kemanda.lock.setup.START"
    const val ACTION_CODE = "dev.kemanda.lock.setup.CODE"
    const val ACTION_RETRY = "dev.kemanda.lock.setup.RETRY"
    const val ACTION_STOP = "dev.kemanda.lock.setup.STOP"
    private const val KEY_CODE = "code"
    private const val CHANNEL = "setup"
    private const val NOTIF = 1
    private const val KEY_NAME = "Kemanda"
    private const val PAIRING_SERVICE = "_adb-tls-pairing._tcp"
    private const val CONNECT_SERVICE = "_adb-tls-connect._tcp"
    const val DEV_OPTIONS = Settings.Global.DEVELOPMENT_SETTINGS_ENABLED
    const val ADB_WIFI = "adb_wifi_enabled"

    @Volatile var running = false
    @Volatile var status = ""

    fun prefs(c: Context) = c.getSharedPreferences("setup", Context.MODE_PRIVATE)

    /** Android 17 puts mDNS behind the "Nearby devices" permission for apps that target it. */
    fun canUseMdns(c: Context) = Build.VERSION.SDK_INT < 37 ||
        c.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    /** Developer options, scrolled to Wireless debugging where Settings supports it. */
    fun devOptionsIntent() = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    // ---- timeline: each step with its time, for counting steps and timing them ----

    private val timelineLock = Any()

    fun mark(c: Context, event: String) {
      Lock.log(c, "setup: $event")
      synchronized(timelineLock) {
        val p = prefs(c)
        val now = System.currentTimeMillis()
        val t0 = p.getLong("t0", 0L).takeIf { it > 0 } ?: now.also { p.edit().putLong("t0", it).apply() }
        val lines = p.getString("timeline", "")!!
        p.edit().putString("timeline", lines + "%6.1f s  %s\n".format((now - t0) / 1000.0, event)).apply()
      }
    }

    fun timeline(c: Context): String = prefs(c).getString("timeline", "")!!

    fun resetTimeline(c: Context) = prefs(c).edit().remove("t0").remove("timeline").apply()
  }
}
