// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.lock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Commands from a computer. The manifest requires senders to hold DUMP, which adb's shell has
 * and normal apps can't get, so other apps can't send these.
 *
 *   adb shell am broadcast -n dev.kemanda.lock/.AdbControl --es on safemode,reset
 *   --es on KEYS / --es off KEYS   comma-separated keys: vpn vpnapp safemode reset time dns users debug
 *   --es pause PKGS / --es unpause PKGS
 *   --ei autoundo N                undo everything in N minutes (0 cancels)
 *   --ez undo true                 undo everything now, stay device owner
 *   --ez remove true               undo everything and stop being device owner
 *   --ez backup true               turn Android's backup service back on
 */
class AdbControl : BroadcastReceiver() {
  override fun onReceive(c: Context, i: Intent) {
    fun keys(name: String) = i.getStringExtra(name)?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
    keys("on").forEach { Lock.set(c, it, true) }
    keys("off").forEach { Lock.set(c, it, false) }
    keys("pause").takeIf { it.isNotEmpty() }?.let { Lock.pause(c, it, true) }
    keys("unpause").takeIf { it.isNotEmpty() }?.let { Lock.pause(c, it, false) }
    if (i.hasExtra("autoundo")) i.getIntExtra("autoundo", 0).let { if (it > 0) AutoUndo.schedule(c, it) else AutoUndo.cancel(c) }
    if (i.getBooleanExtra("undo", false)) Lock.undoAll(c, "adb")
    if (i.getBooleanExtra("remove", false)) Lock.removeOwner(c)
    if (i.getBooleanExtra("backup", false)) Lock.enableBackup(c)
  }
}
