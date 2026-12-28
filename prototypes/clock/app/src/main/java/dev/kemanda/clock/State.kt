// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.clock

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** Saved state (one preferences file) and the event log (a text file and logcat, tag KClock). */
object State {
  lateinit var app: Context
    private set
  lateinit var p: SharedPreferences
    private set
  private lateinit var events: File

  @Synchronized
  fun init(ctx: Context) {
    if (::p.isInitialized) return
    app = ctx.applicationContext
    p = app.getSharedPreferences("state", Context.MODE_PRIVATE)
    events = File(app.filesDir, "events.log")
  }

  @Synchronized
  fun reset() {
    p.edit().clear().commit()
    events.delete()
  }

  /** One line per event, with both clocks, so the log shows what each one said at the time. */
  @Synchronized
  fun log(event: String, details: String = "") {
    val line = "K=${KClock.peekText()} P=${fmt(System.currentTimeMillis())} " +
        "up=${SystemClock.elapsedRealtime() / 1000}s boot=${KClock.bootCount()} $event $details"
    Log.i("KClock", line)
    try {
      events.appendText(line + "\n")
    } catch (_: Exception) {}
  }

  fun recentEvents(n: Int): List<String> =
      try { events.readLines().takeLast(n) } catch (_: Exception) { emptyList() }

  private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss xxx")

  /** A UTC instant shown in the phone's current time zone. */
  fun fmt(utc: Long, zone: ZoneId = ZoneId.systemDefault()): String =
      stamp.format(Instant.ofEpochMilli(utc).atZone(zone))

  fun dur(ms: Long): String {
    val sign = if (ms < 0) "-" else ""
    var s = Math.abs(ms) / 1000
    val h = s / 3600
    s %= 3600
    return if (h > 0) "%s%d:%02d:%02d".format(sign, h, s / 60, s % 60)
    else "%s%d:%02d".format(sign, s / 60, s % 60)
  }
}

class LongPref(private val key: String, private val def: Long = 0L) : ReadWriteProperty<Any?, Long> {
  override fun getValue(thisRef: Any?, property: KProperty<*>) = State.p.getLong(key, def)
  override fun setValue(thisRef: Any?, property: KProperty<*>, value: Long) =
      State.p.edit().putLong(key, value).apply()
}

class IntPref(private val key: String, private val def: Int = 0) : ReadWriteProperty<Any?, Int> {
  override fun getValue(thisRef: Any?, property: KProperty<*>) = State.p.getInt(key, def)
  override fun setValue(thisRef: Any?, property: KProperty<*>, value: Int) =
      State.p.edit().putInt(key, value).apply()
}

class BoolPref(private val key: String) : ReadWriteProperty<Any?, Boolean> {
  override fun getValue(thisRef: Any?, property: KProperty<*>) = State.p.getBoolean(key, false)
  override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) =
      State.p.edit().putBoolean(key, value).apply()
}

class StrPref(private val key: String) : ReadWriteProperty<Any?, String> {
  override fun getValue(thisRef: Any?, property: KProperty<*>) = State.p.getString(key, "") ?: ""
  override fun setValue(thisRef: Any?, property: KProperty<*>, value: String) =
      State.p.edit().putString(key, value).apply()
}
