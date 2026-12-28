// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.clock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.provider.Settings
import java.io.File

/**
 * Stands in for the real app's VPN service: every few seconds it saves the clock, ticks the
 * day and the session, and confirms the time when it's due. Also writes the status screen's
 * text to files/status.txt for tests over adb.
 */
class ClockService : Service() {
  companion object {
    private const val TICK_MS = 5_000L
    /** Retry while unconfirmed and online. */
    private const val RETRY_MS = 30_000L
    /** Re-check while confirmed, to correct drift. The real app could use a few hours. */
    private const val RECHECK_MS = 30 * 60_000L

    var wanted by BoolPref("service.wanted")

    fun start(ctx: Context) {
      State.init(ctx)
      wanted = true
      ctx.startForegroundService(Intent(ctx, ClockService::class.java))
    }

    fun stop(ctx: Context) {
      State.init(ctx)
      wanted = false
      ctx.stopService(Intent(ctx, ClockService::class.java))
    }

    /** One tick of the model. Also used by the screen, so it works without the service. */
    fun tickModel() {
      KClock.save()
      Days.tick(KClock.now())
      Session.tick()
    }
  }

  private lateinit var worker: HandlerThread
  private lateinit var bg: Handler
  private lateinit var cm: ConnectivityManager
  @Volatile private var online = false

  private val netCb = object : ConnectivityManager.NetworkCallback() {
    override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) {
      val ok = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
      if (ok && !online) {
        online = true
        State.log("network_up")
        if (!KClock.confirmed) bg.post { Sources.confirm("network up") }
      }
    }

    override fun onLost(n: Network) {
      online = false
      State.log("network_lost")
    }
  }

  private val tick = object : Runnable {
    override fun run() {
      try {
        tickModel()
        val since = KClock.elapsed() - Sources.lastTryElapsed
        if ((!KClock.confirmed && online && since > RETRY_MS) || (KClock.confirmed && since > RECHECK_MS)) {
          Sources.confirm(if (KClock.confirmed) "periodic" else "retry")
        }
        val text = Status.text(this@ClockService)
        File(filesDir, "status.txt").writeText(text)
        notify(Status.short())
      } catch (e: Exception) {
        State.log("tick_error", e.toString())
      }
      bg.postDelayed(this, TICK_MS)
    }
  }

  override fun onCreate() {
    super.onCreate()
    State.init(this)
    getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel("status", "Status", NotificationManager.IMPORTANCE_LOW))
    startForeground(1, note("starting"), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    worker = HandlerThread("clock").apply { start() }
    bg = Handler(worker.looper)
    State.log("service_start", "auto time=${setting(Settings.Global.AUTO_TIME)} auto zone=${setting(Settings.Global.AUTO_TIME_ZONE)}")
    bg.post { Sources.confirm("service start") }
    bg.post(tick)
    cm = getSystemService(ConnectivityManager::class.java)
    cm.registerDefaultNetworkCallback(netCb, bg)
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

  override fun onDestroy() {
    cm.unregisterNetworkCallback(netCb)
    bg.removeCallbacksAndMessages(null)
    worker.quitSafely()
    State.log("service_stop")
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun setting(name: String) = Settings.Global.getInt(contentResolver, name, -1)

  private fun note(text: String): Notification =
      Notification.Builder(this, "status")
          .setSmallIcon(R.drawable.ic_launcher)
          .setContentTitle("Kemanda Clock")
          .setContentText(text)
          .setOngoing(true)
          .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
              PendingIntent.FLAG_IMMUTABLE))
          .build()

  private fun notify(text: String) =
      getSystemService(NotificationManager::class.java).notify(1, note(text))
}
