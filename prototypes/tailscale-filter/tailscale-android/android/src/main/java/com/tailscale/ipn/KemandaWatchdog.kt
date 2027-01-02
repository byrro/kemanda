// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package com.tailscale.ipn

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit

/**
 * Brings the VPN back after Android kills the app to free memory. On the S24 FE (2026-12-30),
 * Android didn't restart the killed VPN, so it stayed off until the user opened the app again.
 *
 * While the user wants the VPN on, a repeating alarm fires about once a minute. If Android killed
 * the app, the alarm starts it again and this receiver starts the VPN. The alarm doesn't wake the
 * phone: while the phone sleeps, it waits until the phone wakes up.
 */
class KemandaWatchdog : BroadcastReceiver() {
  companion object {
    private const val TAG = "KemandaWatchdog"
    private const val PREFS = "kemanda_watchdog"
    private const val KEEP = "keep"
    private const val RESTARTS = "restarts"
    private const val LAST_RESTART_MS = "lastRestartMs"

    // Android's shortest interval for a repeating alarm.
    private const val INTERVAL_MS = 60_000L

    /** True while IPNService exists in this process. A killed process starts with false. */
    @Volatile var serviceRunning = false

    /** The VPN was turned on: bring it back if Android kills it. */
    fun arm(context: Context) {
      val prefs = prefs(context)
      if (!prefs.getBoolean(KEEP, false)) prefs.edit { putBoolean(KEEP, true) }
      context
          .getSystemService(AlarmManager::class.java)
          .setRepeating(
              AlarmManager.ELAPSED_REALTIME,
              SystemClock.elapsedRealtime() + INTERVAL_MS,
              INTERVAL_MS,
              alarm(context),
          )
    }

    /** The user turned the VPN off, or another VPN took over: leave it off. */
    fun disarm(context: Context) {
      prefs(context).edit { putBoolean(KEEP, false) }
      context.getSystemService(AlarmManager::class.java).cancel(alarm(context))
    }

    /** How many times the watchdog restarted the VPN, and when it last did, for the screen. */
    fun restarts(context: Context): Pair<Int, Long> {
      val prefs = prefs(context)
      return prefs.getInt(RESTARTS, 0) to prefs.getLong(LAST_RESTART_MS, 0)
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun alarm(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, KemandaWatchdog::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
  }

  override fun onReceive(context: Context, intent: Intent) {
    val prefs = prefs(context)
    if (!prefs.getBoolean(KEEP, false)) {
      disarm(context)
      return
    }
    if (serviceRunning) return
    if (VpnService.prepare(context) != null) {
      // The VPN permission went to another app. Don't fight it.
      Log.i(TAG, "another VPN holds the permission, giving up")
      disarm(context)
      return
    }
    val n = prefs.getInt(RESTARTS, 0) + 1
    prefs.edit {
      putInt(RESTARTS, n)
      putLong(LAST_RESTART_MS, System.currentTimeMillis())
    }
    Log.i(TAG, "VPN wasn't running, starting it (restart $n)")
    UninitializedApp.get().startVPN()
  }
}
