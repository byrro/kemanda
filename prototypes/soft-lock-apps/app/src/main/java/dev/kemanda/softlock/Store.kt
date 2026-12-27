// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.softlock

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import org.json.JSONObject

/** How the cover is shown. */
enum class CoverMode(val label: String) {
  /** Open Kemanda's own screen on top. The app goes to the background, so it pauses. */
  SCREEN("Kemanda screen"),
  /** Draw a window over everything. The app keeps running underneath. */
  OVERLAY("Overlay"),
  /** The screen, plus the overlay if the app is still visible (pop-up window, split screen). */
  AUTO("Screen + overlay fallback"),
}

/** Settings, sessions, overrides and the event log. Everything a prototype needs, nothing more. */
object Store {
  private const val PREFS = "softlock"
  private const val LOG_FILE = "events.jsonl"
  private const val LOG_MAX_BYTES = 2_000_000L

  private lateinit var prefs: SharedPreferences
  private lateinit var logFile: File

  fun init(ctx: Context) {
    if (::prefs.isInitialized) return
    prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    logFile = File(ctx.applicationContext.filesDir, LOG_FILE)
  }

  var mode: CoverMode
    get() = runCatching { CoverMode.valueOf(prefs.getString("mode", null)!!) }.getOrDefault(CoverMode.AUTO)
    set(v) = prefs.edit().putString("mode", v.name).apply()

  var intervalMs: Long
    get() = prefs.getLong("intervalMs", 500)
    set(v) = prefs.edit().putLong("intervalMs", v.coerceIn(100, 10_000)).apply()

  /** The user wants the watcher running (survives reboots and updates). */
  var watcherWanted: Boolean
    get() = prefs.getBoolean("watcherWanted", false)
    set(v) = prefs.edit().putBoolean("watcherWanted", v).apply()

  var reportUrl: String
    get() = prefs.getString("reportUrl", "") ?: ""
    set(v) = prefs.edit().putString("reportUrl", v).apply()

  // Sessions: the app is open until this time (wall clock, ms).
  fun sessionUntil(pkg: String): Long = prefs.getLong("session:$pkg", 0)

  fun startSession(pkg: String, minutes: Int) {
    prefs.edit().putLong("session:$pkg", System.currentTimeMillis() + minutes * 60_000L).apply()
  }

  fun endSession(pkg: String) = prefs.edit().remove("session:$pkg").apply()

  fun inSession(pkg: String) = sessionUntil(pkg) > System.currentTimeMillis()

  // Overrides fix wrong matches: true = always block, false = never block, null = automatic.
  fun override(pkg: String): Boolean? =
      if (prefs.contains("override:$pkg")) prefs.getBoolean("override:$pkg", false) else null

  fun setOverride(pkg: String, block: Boolean?) {
    val e = prefs.edit()
    if (block == null) e.remove("override:$pkg") else e.putBoolean("override:$pkg", block)
    e.apply()
  }

  /** Appends one event to the log, a JSON object per line. */
  @Synchronized
  fun log(type: String, fields: Map<String, Any?> = emptyMap()) {
    val o = JSONObject()
    o.put("t", System.currentTimeMillis())
    o.put("type", type)
    for ((k, v) in fields) o.put(k, v ?: JSONObject.NULL)
    android.util.Log.i("KemandaSL", o.toString())
    if (!::logFile.isInitialized) return
    if (logFile.length() > LOG_MAX_BYTES) {
      val old = File(logFile.parentFile, "$LOG_FILE.1")
      old.delete()
      logFile.renameTo(old)
    }
    logFile.appendText(o.toString() + "\n")
  }

  @Synchronized
  fun readLog(maxLines: Int): List<JSONObject> {
    if (!::logFile.isInitialized || !logFile.exists()) return emptyList()
    return logFile.readLines().takeLast(maxLines).mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
  }

  @Synchronized
  fun clearLog() {
    logFile.delete()
    File(logFile.parentFile, "$LOG_FILE.1").delete()
  }
}
