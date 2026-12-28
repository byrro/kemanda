// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.clock

/**
 * The session timer: it ends at a moment on Kemanda's own clock, so the phone's clock can't
 * stretch it. Minutes leave the allowance when a session starts and the unused ones come back
 * when it's stopped early.
 *
 * Across a reboot the session keeps its end time. Kemanda's clock may run behind until the
 * network confirms it, so an offline reboot can give back the minutes the phone was off; the
 * confirmation takes them away again.
 *
 * For comparison it also runs a naive timer on the phone's clock.
 */
object Session {
  var active by BoolPref("s.active")
    private set
  private var endUtc by LongPref("s.endUtc")
  private var naiveEndWall by LongPref("s.naiveEnd")

  @Synchronized
  fun start(minutes: Int): Boolean {
    val ms = minutes * 60_000L
    if (active) stop()
    if (Days.allowanceLeft < ms) {
      State.log("session_refused", "$minutes min asked, ${State.dur(Days.allowanceLeft)} left today")
      return false
    }
    Days.allowanceLeft -= ms
    active = true
    endUtc = KClock.now() + ms
    naiveEndWall = System.currentTimeMillis() + ms
    State.log("session_start", "$minutes min, ends ${State.fmt(endUtc)}")
    return true
  }

  fun remaining(): Long = if (active) endUtc - KClock.now() else 0

  @Synchronized
  fun tick() {
    if (active && remaining() <= 0) {
      active = false
      State.log("session_end", "timer ran out; naive timer says ${State.dur(naiveLeft())} left")
    }
  }

  @Synchronized
  fun stop() {
    if (!active) return
    val r = maxOf(remaining(), 0)
    Days.allowanceLeft += r
    active = false
    State.log("session_stopped", "${State.dur(r)} back to the allowance")
  }

  fun naiveLeft() = naiveEndWall - System.currentTimeMillis()
}
