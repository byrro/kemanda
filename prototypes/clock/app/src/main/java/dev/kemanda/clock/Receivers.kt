// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.clock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Notices the reboot (the clock falls back to its last save) and starts the service again. */
class BootReceiver : BroadcastReceiver() {
  override fun onReceive(ctx: Context, intent: Intent) {
    State.init(ctx)
    State.log("broadcast", intent.action ?: "")
    ClockService.tickModel()
    if (!ClockService.wanted) return
    try {
      ctx.startForegroundService(Intent(ctx, ClockService::class.java))
    } catch (e: Exception) {
      State.log("service_start_error", e.toString())
    }
  }
}

/**
 * Android's notice that the date, time or time zone changed. Kemanda's clock doesn't need it
 * (it never reads the phone's clock after the first run); this only logs what changed.
 */
class TimeChangeReceiver : BroadcastReceiver() {
  override fun onReceive(ctx: Context, intent: Intent) {
    State.init(ctx)
    val extra = intent.getStringExtra("time-zone")?.let { " zone=$it" } ?: ""
    State.log("broadcast", "${intent.action}$extra phone-Kemanda=${State.dur(KClock.phoneOffset())}")
    ClockService.tickModel()
  }
}
