// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.lock

import android.app.Activity
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock

/**
 * Test safety net: undo every restriction after N minutes, even if the screen can't be
 * reached (for example with adb blocked). The deadline survives a restart. Best effort:
 * Android may run the alarm a few minutes late.
 */
class AutoUndo : BroadcastReceiver() {
  override fun onReceive(c: Context, i: Intent) {
    val deadline = deadline(c)
    if (deadline == 0L) return
    if (System.currentTimeMillis() >= deadline) Lock.undoAll(c, "auto-undo")
    else arm(c, deadline) // after a restart, alarms are gone
  }

  companion object {
    private fun prefs(c: Context) = c.getSharedPreferences("lock", Context.MODE_PRIVATE)
    fun deadline(c: Context) = prefs(c).getLong("autoUndoAt", 0L)

    fun schedule(c: Context, minutes: Int) {
      val at = System.currentTimeMillis() + minutes * 60_000L
      prefs(c).edit().putLong("autoUndoAt", at).apply()
      arm(c, at)
      Lock.log(c, "auto-undo in $minutes min")
    }

    fun cancel(c: Context) {
      if (deadline(c) == 0L) return
      prefs(c).edit().remove("autoUndoAt").apply()
      c.getSystemService(AlarmManager::class.java).cancel(pending(c))
      Lock.log(c, "auto-undo cancelled")
    }

    private fun arm(c: Context, at: Long) {
      val inMs = (at - System.currentTimeMillis()).coerceAtLeast(1000)
      c.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
          AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + inMs, pending(c))
    }

    private fun pending(c: Context) = PendingIntent.getBroadcast(
        c, 0, Intent(c, AutoUndo::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
  }
}

/** QR setup asks which mode the app wants: a fully managed phone (device owner). */
class ProvisioningModeActivity : Activity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setResult(RESULT_OK, Intent().putExtra(DevicePolicyManager.EXTRA_PROVISIONING_MODE,
        DevicePolicyManager.PROVISIONING_MODE_FULLY_MANAGED_DEVICE))
    finish()
  }
}

/** QR setup's last step: put the app's policies in place, then confirm. */
class PolicyComplianceActivity : Activity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    Lock.log(this, "QR setup: policy compliance")
    // Before the rest of setup, so Google can restore a backup onto the phone.
    Lock.enableBackup(this)
    setResult(RESULT_OK)
    finish()
  }
}
