// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.softlock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Starts the watcher again after a reboot or an update, if it was on. */
class BootReceiver : BroadcastReceiver() {
  override fun onReceive(ctx: Context, intent: Intent) {
    Store.init(ctx)
    Store.log("boot_or_update", mapOf("action" to intent.action, "wanted" to Store.watcherWanted))
    if (!Store.watcherWanted) return
    try {
      ctx.startForegroundService(Intent(ctx, WatcherService::class.java))
    } catch (e: Exception) {
      Store.log("fgs_start_error", mapOf("from" to intent.action, "error" to e.toString()))
    }
  }
}
