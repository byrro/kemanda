// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.softlock

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/** Test reports: device, settings, the event log and how each launcher app was classified. */
object Report {
  fun build(ctx: Context, note: String, withApps: Boolean = true): JSONObject {
    val o = JSONObject()
    o.put("timeMs", System.currentTimeMillis())
    o.put("device", Build.MANUFACTURER + " " + Build.MODEL)
    o.put("android", Build.VERSION.RELEASE)
    o.put("sdk", Build.VERSION.SDK_INT)
    o.put("note", note)
    o.put("mode", Store.mode.name)
    o.put("intervalMs", Store.intervalMs)
    o.put("watcherRunning", WatcherService.running)
    o.put("usageAccess", WatcherService.usageAccessOn(ctx))
    o.put("overlay", WatcherService.overlayOn(ctx))
    o.put("batteryUnrestricted",
        ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName))
    o.put("battery", battery(ctx))
    o.put("events", JSONArray(Store.readLog(3000)))
    if (withApps) {
      val apps = JSONArray()
      for (pkg in Classifier.launcherPackages(ctx)) apps.put(Classifier.verdict(ctx, pkg).toJson())
      o.put("apps", apps)
    }
    return o
  }

  private fun battery(ctx: Context): JSONObject {
    val o = JSONObject()
    val bm = ctx.getSystemService(BatteryManager::class.java)
    val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    if (i != null) {
      o.put("levelPct", i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 /
          i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1))
      o.put("plugged", i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
    }
    o.put("chargeCounterUah", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER))
    return o
  }

  /** Writes the report to the app's files (readable with `adb shell run-as`) and returns the path. */
  fun save(ctx: Context, r: JSONObject): String {
    val f = File(ctx.filesDir, "report.json")
    f.writeText(r.toString(2))
    return f.path
  }

  /** Sends the report to serve.py over the tailnet. Blocking; call off the main thread. */
  fun send(url: String, r: JSONObject): String =
      try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 10_000
        c.readTimeout = 20_000
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(r.toString().toByteArray()) }
        "Report sent (HTTP ${c.responseCode})"
      } catch (e: Exception) {
        "Report failed: ${e.message}"
      }
}
