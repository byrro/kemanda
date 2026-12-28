// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.clock

import android.content.Context
import android.os.Build
import android.provider.Settings
import java.time.ZoneId

/** The status screen's text: what the phone says, what Kemanda thinks, and the day and session. */
object Status {
  fun text(ctx: Context): String {
    val now = KClock.now()
    val wall = System.currentTimeMillis()
    val zone = ZoneId.systemDefault()
    val cr = ctx.contentResolver
    fun onOff(name: String) = when (Settings.Global.getInt(cr, name, -1)) { 1 -> "on"; 0 -> "off"; else -> "?" }
    val up = KClock.elapsed()
    val conf = if (KClock.confirmed) "confirmed ${State.dur(now - KClock.confirmedAt)} ago"
    else "NOT CONFIRMED (may run behind, never ahead)"
    return buildString {
      appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
      appendLine()
      appendLine("PHONE")
      appendLine("  clock   ${State.fmt(wall)}")
      appendLine("  zone    ${zone.id}")
      appendLine("  auto    time ${onOff(Settings.Global.AUTO_TIME)}, zone ${onOff(Settings.Global.AUTO_TIME_ZONE)}")
      appendLine()
      appendLine("KEMANDA")
      appendLine("  clock   ${State.fmt(now)}")
      appendLine("  phone-K ${State.dur(wall - now)}")
      appendLine("  source  ${KClock.source}")
      appendLine("          $conf")
      appendLine("  boot #${KClock.bootCount()}, up ${State.dur(up)}")
      appendLine()
      appendLine("SOURCES")
      appendLine("  network ${Sources.netText}")
      appendLine("  https   ${Sources.httpsText}")
      appendLine("  gnss    ${Sources.gnssText}")
      appendLine()
      appendLine("DAY (phone's zone, 20 h minimum)")
      appendLine("  day #${Days.number}  ${Days.date}")
      appendLine("  started ${State.fmt(Days.startUtc)}")
      appendLine("  next    ${State.fmt(Days.nextStart())} or later")
      appendLine("  left    ${State.dur(Days.allowanceLeft)} of ${State.dur(Days.ALLOWANCE)}")
      appendLine("  home-zone date (${Days.homeZone}): ${Days.homeDate(now)}")
      appendLine("  naive app (phone date): day #${Days.naiveNumber} ${Days.naiveDate}")
      appendLine()
      appendLine("SESSION")
      if (Session.active) {
        appendLine("  ${State.dur(Session.remaining())} left")
        appendLine("  naive timer (phone clock): ${State.dur(Session.naiveLeft())} left")
      } else appendLine("  none")
    }
  }

  fun short(): String {
    val s = if (Session.active) " · session ${State.dur(Session.remaining())}" else ""
    val c = if (KClock.confirmed) "" else " (unconfirmed)"
    return "K ${State.fmt(KClock.now())}$c · day #${Days.number} · ${State.dur(Days.allowanceLeft)} left$s"
  }
}
