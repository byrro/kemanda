// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.lock

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.UserManager
import android.util.Log

/** The device owner's receiver. All the work happens in [Lock]. */
class LockAdmin : DeviceAdminReceiver() {
  override fun onEnabled(context: Context, intent: Intent) {
    Lock.log(context, "admin enabled")
    Lock.enableBackup(context) // may run a moment before Android records the device owner
  }

  override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
    Lock.log(context, "QR setup complete")
    Lock.enableBackup(context)
  }
}

/**
 * Every hard-lock restriction, each one switchable on its own, plus the escapes:
 * [undoAll] lifts everything and keeps the device owner, [removeOwner] lifts everything and
 * then stops being the device owner. Neither needs a network.
 */
object Lock {
  /** The Tailscale filter prototype, locked as the always-on VPN. */
  const val VPN_PKG = "dev.kemanda.tsfilter"

  const val SUPPORT_SHORT = "Paused by Kemanda. Open Kemanda to start a session."
  const val SUPPORT_LONG = "This app is paused outside a session. Open Kemanda to start one."

  class Item(val key: String, val label: String, val restrictions: List<String>)

  // Android 14 added a hidden restriction for app clones (Samsung's Dual Messenger may or may
  // not use it). Device owners may not be allowed to set it; failures are logged, not fatal.
  private const val NO_CLONE_PROFILE = "no_add_clone_profile"

  val items = listOf(
      Item("vpn", "VPN always on (Kemanda TS) and locked", listOf(UserManager.DISALLOW_CONFIG_VPN)),
      Item("vpnapp", "Kemanda TS can't be uninstalled, stopped or cleared", emptyList()),
      Item("safemode", "No safe mode", listOf(UserManager.DISALLOW_SAFE_BOOT)),
      Item("reset", "No reset from Settings", listOf(UserManager.DISALLOW_FACTORY_RESET)),
      Item("time", "Automatic date, time and zone, locked", listOf(UserManager.DISALLOW_CONFIG_DATE_TIME)),
      Item("dns", "Private DNS on Automatic, locked", listOf(UserManager.DISALLOW_CONFIG_PRIVATE_DNS)),
      Item("users", "No extra users or profiles (Secure Folder, Dual Messenger, private space)",
          buildList {
            add(UserManager.DISALLOW_ADD_USER)
            add(UserManager.DISALLOW_ADD_MANAGED_PROFILE)
            if (Build.VERSION.SDK_INT >= 34) add(NO_CLONE_PROFILE)
            if (Build.VERSION.SDK_INT >= 35) add(UserManager.DISALLOW_ADD_PRIVATE_PROFILE)
          }),
      Item("debug", "No developer options or adb (test last)", listOf(UserManager.DISALLOW_DEBUGGING_FEATURES)),
  )

  fun dpm(c: Context) = c.getSystemService(DevicePolicyManager::class.java)!!
  fun admin(c: Context) = ComponentName(c, LockAdmin::class.java)
  fun isOwner(c: Context) = dpm(c).isDeviceOwnerApp(c.packageName)

  fun isOn(c: Context, key: String): Boolean {
    if (!isOwner(c)) return false
    val d = dpm(c)
    val a = admin(c)
    val item = items.first { it.key == key }
    val set = d.getUserRestrictions(a)
    // A restriction the system refused (see NO_CLONE_PROFILE) doesn't count against "on".
    val restrictionsOn = item.restrictions.filter { it != NO_CLONE_PROFILE }.all { set.getBoolean(it) }
    return when (key) {
      "vpn" -> restrictionsOn && d.getAlwaysOnVpnPackage(a) == VPN_PKG && d.isAlwaysOnVpnLockdownEnabled(a)
      "vpnapp" -> d.isUninstallBlocked(a, VPN_PKG)
      else -> restrictionsOn
    }
  }

  /** Turns one restriction on or off. Returns an error message, or null when it worked. */
  fun set(c: Context, key: String, on: Boolean): String? {
    if (!isOwner(c)) return "not the device owner"
    val d = dpm(c)
    val a = admin(c)
    val item = items.firstOrNull { it.key == key } ?: return "unknown: $key"
    val errors = mutableListOf<String>()
    fun attempt(what: String, f: () -> Unit) =
        try { f() } catch (e: Exception) { errors += "$what: ${e.javaClass.simpleName} ${e.message}" }

    if (on) {
      when (key) {
        "vpn" -> attempt("always-on VPN") { d.setAlwaysOnVpnPackage(a, VPN_PKG, true, emptySet()) }
        "vpnapp" -> {
          attempt("block uninstall") { d.setUninstallBlocked(a, VPN_PKG, true) }
          attempt("block stop/clear") { d.setUserControlDisabledPackages(a, listOf(VPN_PKG)) }
        }
        "time" -> attempt("automatic time") {
          if (Build.VERSION.SDK_INT >= 36) {
            d.setAutoTimePolicy(DevicePolicyManager.AUTO_TIME_ENABLED)
            d.setAutoTimeZonePolicy(DevicePolicyManager.AUTO_TIME_ZONE_ENABLED)
          } else {
            @Suppress("DEPRECATION") d.setAutoTimeEnabled(a, true)
            @Suppress("DEPRECATION") d.setAutoTimeZoneEnabled(a, true)
          }
        }
        "dns" -> attempt("Private DNS automatic") {
          val r = d.setGlobalPrivateDnsModeOpportunistic(a)
          if (r != DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR) error("result $r")
        }
      }
      item.restrictions.forEach { r -> attempt(r) { d.addUserRestriction(a, r) } }
    } else {
      item.restrictions.forEach { r -> attempt(r) { d.clearUserRestriction(a, r) } }
      when (key) {
        "vpn" -> attempt("always-on VPN off") { d.setAlwaysOnVpnPackage(a, null, false) }
        "vpnapp" -> {
          attempt("allow uninstall") { d.setUninstallBlocked(a, VPN_PKG, false) }
          attempt("allow stop/clear") { d.setUserControlDisabledPackages(a, emptyList()) }
        }
        // Blocking debugging turns adb off, and lifting the block doesn't turn it back on.
        // Turn it back on, so a computer can reach a test phone again. Only when it's off:
        // writing the setting restarts adb, which drops wireless debugging connections.
        "debug" -> attempt("adb back on") {
          val adb = android.provider.Settings.Global.ADB_ENABLED
          if (android.provider.Settings.Global.getInt(c.contentResolver, adb, 0) == 0) {
            d.setGlobalSetting(a, adb, "1")
            log(c, "adb turned back on")
          }
        }
        "time" -> if (Build.VERSION.SDK_INT >= 36) attempt("time policy off") {
          // Leave automatic time on, just stop forcing it.
          d.setAutoTimePolicy(DevicePolicyManager.AUTO_TIME_NOT_CONTROLLED_BY_POLICY)
          d.setAutoTimeZonePolicy(DevicePolicyManager.AUTO_TIME_ZONE_NOT_CONTROLLED_BY_POLICY)
        }
      }
    }
    val msg = errors.joinToString("; ").ifEmpty { null }
    log(c, "${if (on) "on" else "off"} $key${msg?.let { " -> $it" } ?: ""}")
    return msg
  }

  /**
   * Android turns its backup service off when a device owner is set, so the phone would stop
   * backing up to Google. Turn it back on. Called on setup and from adb; harmless to repeat.
   */
  fun enableBackup(c: Context) {
    try {
      dpm(c).setBackupServiceEnabled(admin(c), true)
      log(c, "backup service on: ${dpm(c).isBackupServiceEnabled(admin(c))}")
    } catch (e: Exception) {
      log(c, "backup service: $e")
    }
  }

  // Pausing apps.

  private fun prefs(c: Context) = c.getSharedPreferences("lock", Context.MODE_PRIVATE)

  fun paused(c: Context): Set<String> = prefs(c).getStringSet("paused", emptySet())!!

  fun pause(c: Context, pkgs: Collection<String>, on: Boolean): String? {
    if (!isOwner(c)) return "not the device owner"
    val d = dpm(c)
    val a = admin(c)
    return try {
      if (on) {
        d.setShortSupportMessage(a, SUPPORT_SHORT)
        d.setLongSupportMessage(a, SUPPORT_LONG)
      }
      val failed = d.setPackagesSuspended(a, pkgs.toTypedArray(), on).toSet()
      val done = pkgs.toSet() - failed
      val now = if (on) paused(c) + done else paused(c) - done
      prefs(c).edit().putStringSet("paused", now).apply()
      log(c, "${if (on) "pause" else "unpause"} ${pkgs.joinToString()}${if (failed.isEmpty()) "" else " -> failed ${failed.joinToString()}"}")
      if (failed.isEmpty()) null else "failed: ${failed.joinToString()}"
    } catch (e: Exception) {
      log(c, "pause error: $e")
      e.toString()
    }
  }

  // Escapes. Each step runs even if an earlier one fails.

  fun undoAll(c: Context, why: String) {
    log(c, "undo all ($why)")
    if (!isOwner(c)) return
    items.forEach { set(c, it.key, false) }
    val p = paused(c)
    if (p.isNotEmpty()) pause(c, p, false)
    AutoUndo.cancel(c)
  }

  fun removeOwner(c: Context): String? {
    undoAll(c, "remove device owner")
    return try {
      @Suppress("DEPRECATION") dpm(c).clearDeviceOwnerApp(c.packageName)
      log(c, "device owner removed")
      null
    } catch (e: Exception) {
      log(c, "remove device owner failed: $e")
      e.toString()
    }
  }

  // A short log, shown on screen and in logcat (tag KemandaLock).

  private val lines = ArrayDeque<String>()

  fun log(c: Context, msg: String) {
    Log.i("KemandaLock", msg)
    val t = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date())
    synchronized(lines) {
      lines.addLast("$t $msg")
      while (lines.size > 40) lines.removeFirst()
    }
  }

  fun recent(): List<String> = synchronized(lines) { lines.toList() }
}
