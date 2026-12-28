// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.clock

import android.os.Build
import android.os.SystemClock
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** Where a trusted time can come from. Each reading pairs a UTC time with the time since boot. */
object Sources {
  data class Reading(val utc: Long, val atElapsed: Long)

  // Last result of each source, for the screen.
  @Volatile var netText = "not tried"
  @Volatile var gnssText = "not tried"
  @Volatile var httpsText = "not tried"
  @Volatile var lastTryElapsed = 0L

  private val httpsUrls = listOf(
      "https://www.google.com/generate_204",
      "https://www.cloudflare.com/cdn-cgi/trace",
  )

  /** Android's network time (NTP), API 33+. Unaffected by the user's clock settings. */
  fun network(): Reading? {
    if (Build.VERSION.SDK_INT < 33) {
      netText = "needs Android 13 (API 33)"
      return null
    }
    return try {
      val utc = SystemClock.currentNetworkTimeClock().millis()
      val at = SystemClock.elapsedRealtime()
      netText = "${State.fmt(utc)} (read at up=${at / 1000}s)"
      Reading(utc, at)
    } catch (e: Exception) {
      netText = "unavailable: ${e.javaClass.simpleName}: ${e.message}"
      null
    }
  }

  /** Android's GNSS time, API 31+. Only for the report: phones rarely turn it on. */
  fun gnss() {
    if (Build.VERSION.SDK_INT < 31) {
      gnssText = "needs Android 12 (API 31)"
      return
    }
    gnssText = try {
      State.fmt(SystemClock.currentGnssTimeClock().millis())
    } catch (e: Exception) {
      "unavailable: ${e.javaClass.simpleName}"
    }
  }

  /** The Date header of any HTTPS reply. TLS stops a fake server; 1 s resolution is plenty. */
  fun https(): Reading? {
    for (u in httpsUrls) {
      val t0 = SystemClock.elapsedRealtime()
      try {
        val c = URL(u).openConnection() as HttpsURLConnection
        c.requestMethod = "HEAD"
        c.connectTimeout = 5000
        c.readTimeout = 5000
        c.useCaches = false
        // A fresh TLS handshake each time, so the test shows whether certificates still check
        // out against the phone's clock (a reused connection would skip that).
        c.setRequestProperty("Connection", "close")
        c.responseCode
        val date = c.getHeaderFieldDate("Date", 0)
        c.disconnect()
        val t1 = SystemClock.elapsedRealtime()
        if (date == 0L) continue
        // The header drops the milliseconds, so add half a second; the server stamped it
        // somewhere in the round trip, so take the middle.
        val r = Reading(date + 500, (t0 + t1) / 2)
        httpsText = "${State.fmt(r.utc)} from ${URL(u).host} (${t1 - t0} ms)"
        return r
      } catch (e: Exception) {
        httpsText = "failed: ${URL(u).host}: ${e.javaClass.simpleName}: ${e.message}"
      }
    }
    return null
  }

  /** Network time first (no request needed), then HTTPS. Blocking: call off the main thread. */
  @Synchronized
  fun confirm(reason: String) {
    lastTryElapsed = SystemClock.elapsedRealtime()
    val net = network()
    gnss()
    val web = https()
    val pick = net?.let { it to "network time" } ?: web?.let { it to "HTTPS Date" }
    State.log("check", "($reason) net=[$netText] https=[$httpsText] gnss=[$gnssText]")
    if (pick != null) KClock.confirm(pick.first.utc, pick.first.atElapsed, pick.second)
  }

  fun confirmAsync(reason: String) {
    Thread { confirm(reason) }.start()
  }
}
