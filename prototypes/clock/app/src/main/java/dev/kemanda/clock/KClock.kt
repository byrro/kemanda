// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.clock

import android.os.SystemClock
import android.provider.Settings

/**
 * Kemanda's own clock: a UTC time it trusts (the anchor), plus the time since boot counted
 * since then. The phone's date, time and time zone settings never move it.
 *
 * - The anchor comes from the network (Android's network time, or an HTTPS reply's Date header).
 * - The time since boot (elapsedRealtime) can't be changed by the user and keeps counting in
 *   deep sleep, so within one boot the clock is right without any network.
 * - A reboot resets the time since boot. Kemanda then resumes from the last time it saved,
 *   which is a lower bound: the clock may run behind (by however long the phone was off) until
 *   the network confirms it, but never ahead.
 */
object KClock {
  private const val NONE = Long.MIN_VALUE

  private var anchorUtc by LongPref("clock.anchorUtc", NONE)
  private var anchorElapsed by LongPref("clock.anchorElapsed")
  private var anchorBoot by IntPref("clock.anchorBoot", -2)
  var source by StrPref("clock.source")
    private set
  var confirmed by BoolPref("clock.confirmed")
    private set
  /** Kemanda time of the last confirmation. */
  var confirmedAt by LongPref("clock.confirmedAt", NONE)
    private set
  /** Kemanda time at the last save. Survives a reboot as the lower bound. */
  private var savedUtc by LongPref("clock.savedUtc", NONE)

  fun elapsed() = SystemClock.elapsedRealtime()

  /** Android's boot counter (API 24+). -1 if unreadable; the time-since-boot check still works. */
  fun bootCount(): Int =
      try { Settings.Global.getInt(State.app.contentResolver, Settings.Global.BOOT_COUNT, -1) }
      catch (_: Exception) { -1 }

  private fun sameBoot() = anchorBoot == bootCount() && elapsed() >= anchorElapsed

  @Synchronized
  fun now(): Long {
    if (anchorUtc == NONE) {
      // First run, nothing confirmed yet. The real app installs from a store, so the network
      // confirms this within seconds.
      setAnchor(System.currentTimeMillis(), elapsed(), "phone clock (first run)", false)
      State.log("first_run", "starting from the phone clock until confirmed")
    } else if (!sameBoot()) {
      val lower = if (savedUtc != NONE) savedUtc else anchorUtc
      // The save happened before the reboot, so at least the time since boot has passed since.
      setAnchor(lower, 0, "last save + time since boot", false)
      State.log("reboot", "resumed from the last save (${State.fmt(lower)}), may run behind until confirmed")
    }
    return raw()
  }

  private fun raw() = anchorUtc + (elapsed() - anchorElapsed)

  /** For log lines: no boot check, so logging never changes state. */
  fun peekText(): String = if (anchorUtc == NONE || !sameBoot()) "-" else State.fmt(raw())

  @Synchronized
  fun save() {
    savedUtc = now()
  }

  /** A trusted reading: [utc] was the time when the time since boot was [atElapsed]. */
  @Synchronized
  fun confirm(utc: Long, atElapsed: Long, src: String) {
    val before = now()
    setAnchor(utc, atElapsed, src, true)
    val after = raw()
    confirmedAt = after
    savedUtc = after
    State.log("confirmed", "by $src, correction ${State.dur(after - before)}")
  }

  /** Phone clock minus Kemanda's clock. */
  fun phoneOffset() = System.currentTimeMillis() - now()

  private fun setAnchor(utc: Long, atElapsed: Long, src: String, ok: Boolean) {
    anchorUtc = utc
    anchorElapsed = atElapsed
    anchorBoot = bootCount()
    source = src
    confirmed = ok
  }
}
