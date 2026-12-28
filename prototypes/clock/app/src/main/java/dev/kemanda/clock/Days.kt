// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.clock

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The day counter and its free daily allowance, on Kemanda's own clock.
 *
 * A new day starts at midnight in the phone's current time zone, if both:
 * - the date there is later than the current day's date (each date gets one allowance), and
 * - at least 20 hours have passed since the current day started.
 * Travelling works as expected. Switching time zones by hand can pull the next day forward by
 * at most 4 hours a day, and never more than about a day in total.
 *
 * For comparison it also counts the days a naive app would see (the phone's date, any change),
 * and shows the date in the home time zone (the zone at first run).
 */
object Days {
  const val ALLOWANCE = 30 * 60_000L
  const val MIN_GAP = 20 * 3_600_000L

  var number by IntPref("day.number")
    private set
  var date by StrPref("day.date")
    private set
  /** When the current day started (Kemanda time). */
  var startUtc by LongPref("day.start")
    private set
  var allowanceLeft by LongPref("day.left")
  var homeZone by StrPref("day.homeZone")
    private set

  var naiveNumber by IntPref("naive.number")
    private set
  var naiveDate by StrPref("naive.date")
    private set

  @Synchronized
  fun tick(now: Long) {
    val zone = ZoneId.systemDefault()
    if (homeZone.isEmpty()) homeZone = zone.id
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val midnight = today.atStartOfDay(zone).toInstant().toEpochMilli()
    if (date.isEmpty()) {
      begin(today, midnight, zone)
    } else if (today > LocalDate.parse(date) && now >= startUtc + MIN_GAP) {
      begin(today, maxOf(midnight, startUtc + MIN_GAP), zone)
    }

    val phoneToday = LocalDate.now().toString()
    if (phoneToday != naiveDate) {
      naiveNumber += 1
      naiveDate = phoneToday
      State.log("naive_new_day", "#$naiveNumber $phoneToday (a naive app would reset the allowance)")
    }
  }

  private fun begin(today: LocalDate, start: Long, zone: ZoneId) {
    number += 1
    date = today.toString()
    startUtc = start
    allowanceLeft = ALLOWANCE
    State.log("new_day", "#$number $today in ${zone.id}, started ${State.fmt(start)}")
  }

  fun homeDate(now: Long): String =
      if (homeZone.isEmpty()) "-" else Instant.ofEpochMilli(now).atZone(ZoneId.of(homeZone)).toLocalDate().toString()

  /** The earliest moment the next day can start, in the phone's current zone. */
  fun nextStart(): Long {
    if (date.isEmpty()) return 0
    val zone = ZoneId.systemDefault()
    var d = LocalDate.parse(date).plusDays(1)
    // The next date's midnight, or later if the 20 hours aren't up by then.
    return maxOf(d.atStartOfDay(zone).toInstant().toEpochMilli(), startUtc + MIN_GAP)
  }
}
