// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package com.tailscale.ipn

import android.app.Activity
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Typeface
import android.net.VpnService
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.net.HttpURLConnection
import java.net.URL
import libtailscale.Libtailscale
import org.json.JSONObject

/**
 * Prototype screen for Kemanda's filter: the YouTube session switch, live counters, and a button
 * that sends a report to the developer's machine over the tailnet.
 */
class KemandaActivity : Activity() {
  companion object {
    // The developer machine's tailnet address, where serve.py runs. Typed once and remembered.
    const val REPORT_URL_HINT = "http://<developer machine's tailnet IP>:8780/report"
    const val PREFS = "kemanda_filter"
  }

  private val handler = Handler(Looper.getMainLooper())
  private lateinit var status: TextView
  private lateinit var watchdog: TextView
  private lateinit var session: Switch
  private lateinit var url: EditText
  private lateinit var note: EditText

  private val refresh =
      object : Runnable {
        override fun run() {
          status.text = Libtailscale.filterStatus()
          watchdog.text = watchdogText()
          handler.postDelayed(this, 1000)
        }
      }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    App.get() // starts the Go backend if it isn't running yet

    val pad = (16 * resources.displayMetrics.density).toInt()
    val root =
        LinearLayout(this).apply {
          orientation = LinearLayout.VERTICAL
          setPadding(pad, pad, pad, pad)
        }
    root.addView(
        TextView(this).apply {
          text = "Kemanda filter prototype"
          textSize = 22f
        })
    root.addView(
        TextView(this).apply {
          text =
              "YouTube and Facebook are blocked in every app and browser unless a session is on. " +
                  "Connect in the Tailscale screen first; the filter runs while the VPN is on."
        })
    session =
        Switch(this).apply {
          text = "Session (YouTube and Facebook)"
          textSize = 18f
          setPadding(0, pad, 0, pad)
          setOnCheckedChangeListener { _, on -> KemandaSession.set(this@KemandaActivity, on) }
        }
    root.addView(session)
    watchdog = TextView(this)
    root.addView(watchdog)
    root.addView(
        Button(this).apply {
          text = "Open Tailscale screen"
          setOnClickListener {
            startActivity(Intent(this@KemandaActivity, MainActivity::class.java))
          }
        })
    root.addView(
        Button(this).apply {
          text = "Start VPN (filter only, if Tailscale is off)"
          setOnClickListener {
            val consent = VpnService.prepare(this@KemandaActivity)
            if (consent != null) startActivityForResult(consent, 1) else App.get().startVPN()
          }
        })
    root.addView(
        Button(this).apply {
          text = "Stop VPN"
          setOnClickListener { App.get().stopVPN() }
        })
    note = EditText(this).apply { hint = "Note for the report (what you tested)" }
    root.addView(note)
    url =
        EditText(this).apply {
          hint = REPORT_URL_HINT
          setText(getSharedPreferences(PREFS, MODE_PRIVATE).getString("reportUrl", ""))
          textSize = 12f
          inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
    root.addView(url)
    root.addView(
        Button(this).apply {
          text = "Send report"
          setOnClickListener { sendReport() }
        })
    status =
        TextView(this).apply {
          typeface = Typeface.MONOSPACE
          textSize = 11f
          setTextIsSelectable(true)
        }
    root.addView(status)

    val scroll = ScrollView(this).apply { addView(root) }
    ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
      val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
      v.setPadding(b.left, b.top, b.right, b.bottom)
      insets
    }
    setContentView(scroll)
  }

  @Deprecated("Activity result API kept simple for the prototype")
  override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
    super.onActivityResult(requestCode, resultCode, data)
    if (requestCode == 1 && resultCode == RESULT_OK) App.get().startVPN()
  }

  override fun onResume() {
    super.onResume()
    session.isChecked = Libtailscale.filterSession()
    handler.post(refresh)
  }

  override fun onPause() {
    super.onPause()
    handler.removeCallbacks(refresh)
  }

  private fun watchdogText(): String {
    val (n, last) = KemandaWatchdog.restarts(this)
    if (n == 0) return "Auto-restarts after Android killed the VPN: none yet"
    val at = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(last))
    return "Auto-restarts after Android killed the VPN: $n, last $at"
  }

  private fun battery(): JSONObject {
    val o = JSONObject()
    val bm = getSystemService(BatteryManager::class.java)
    val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    if (i != null) {
      o.put("levelPct", i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 /
          i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1))
      o.put("plugged", i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
    }
    o.put("chargeCounterUah", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER))
    o.put("currentNowUa", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW))
    return o
  }

  private fun sendReport() {
    val target = url.text.toString()
    getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("reportUrl", target).apply()
    val body =
        JSONObject().apply {
          put("timeMs", System.currentTimeMillis())
          put("device", Build.MANUFACTURER + " " + Build.MODEL)
          put("android", Build.VERSION.RELEASE)
          put("note", note.text.toString())
          put("battery", battery())
          put("filter", JSONObject(Libtailscale.filterStatus()))
          put(
              "watchdog",
              KemandaWatchdog.restarts(this@KemandaActivity).let { (n, last) ->
                JSONObject().put("restarts", n).put("lastRestartMs", last)
              })
        }
    Thread {
          val msg =
              try {
                val c = URL(target).openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.connectTimeout = 10000
                c.readTimeout = 10000
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString(2).toByteArray()) }
                "Report sent (HTTP ${c.responseCode})"
              } catch (e: Exception) {
                "Report failed: ${e.message}"
              }
          runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
        }
        .start()
  }
}
