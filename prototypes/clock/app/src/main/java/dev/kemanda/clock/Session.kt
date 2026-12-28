// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.clock

/**
 * The session timer, on the time since boot, so the phone's clock can't stretch it.
 *
 * Minutes leave the allowance when a session starts and the unused ones come back when it's
 * stopped early. The minutes left are saved on every tick; after a reboot the session resumes
 * with those (the reboot itself is free, the phone was off).
 *
 * For comparison it also runs a naive timer on the phone's clock.
 */
object Session {
  var active by BoolPref("s.active")
    private set
  private var endElapsed by LongPref("s.end")
  private var boot by IntPref("s.boot")
  private var leftAtSave by LongPref("s.left")
  private var savedElapsed by LongPref("s.savedElapsed")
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
    endElapsed = KClock.elapsed() + ms
    boot = KClock.bootCount()
    leftAtSave = ms
    savedElapsed = KClock.elapsed()
    naiveEndWall = System.currentTimeMillis() + ms
    State.log("session_start", "$minutes min")
    return true
  }

  @Synchronized
  fun remaining(): Long {
    if (!active) return 0
    if (boot != KClock.bootCount() || KClock.elapsed() < savedElapsed) {
      endElapsed = KClock.elapsed() + leftAtSave
      boot = KClock.bootCount()
      savedElapsed = KClock.elapsed()
      State.log("session_resumed", "after a reboot, ${State.dur(leftAtSave)} left")
    }
    return endElapsed - KClock.elapsed()
  }

  @Synchronized
  fun tick() {
    if (!active) return
    val r = remaining()
    leftAtSave = maxOf(r, 0)
    savedElapsed = KClock.elapsed()
    if (r <= 0) {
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
