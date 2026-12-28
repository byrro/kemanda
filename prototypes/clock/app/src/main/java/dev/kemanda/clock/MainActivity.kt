// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.clock

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The status screen, refreshed every second, with test buttons.
 *
 * adb extras (all optional):
 *   --ez reset true        clear all state and the event log
 *   --ez start true        start the service     --ez stop true   stop it
 *   --ei session N         start an N-minute session
 *   --ez end true          stop the session early
 *   --ez check true        confirm the time now
 * e.g. adb shell am start -n dev.kemanda.clock/.MainActivity --ez start true --ei session 5
 */
class MainActivity : Activity() {
  private val main = Handler(Looper.getMainLooper())
  private lateinit var status: TextView
  private lateinit var events: TextView

  private val refresh = object : Runnable {
    override fun run() {
      ClockService.tickModel()
      status.text = Status.text(this@MainActivity)
      events.text = State.recentEvents(25).reversed().joinToString("\n")
      main.postDelayed(this, 1000)
    }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    State.init(this)
    if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)

    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 48, 24, 24) }
    fun row(vararg b: Pair<String, () -> Unit>) = LinearLayout(this).apply {
      b.forEach { (label, f) ->
        addView(Button(this@MainActivity).apply { text = label; isAllCaps = false; setOnClickListener { f() } },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
      }
    }
    col.addView(row("Start service" to { ClockService.start(this) }, "Stop service" to { ClockService.stop(this) }))
    col.addView(row("5-min session" to { Session.start(5) }, "End session" to { Session.stop() },
        "Check time" to { Sources.confirmAsync("button") }))
    status = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 12f }
    events = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 10f; setPadding(0, 24, 0, 0) }
    col.addView(status)
    col.addView(events)
    setContentView(ScrollView(this).apply { addView(col) })
    handle(intent)
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    handle(intent)
  }

  private fun handle(i: Intent) {
    if (i.getBooleanExtra("reset", false)) {
      ClockService.stop(this)
      State.reset()
      State.log("reset")
    }
    if (i.getBooleanExtra("start", false)) ClockService.start(this)
    if (i.getBooleanExtra("stop", false)) ClockService.stop(this)
    if (i.hasExtra("session")) Session.start(i.getIntExtra("session", 5))
    if (i.getBooleanExtra("end", false)) Session.stop()
    if (i.getBooleanExtra("check", false)) Sources.confirmAsync("adb")
  }

  override fun onResume() {
    super.onResume()
    main.post(refresh)
  }

  override fun onPause() {
    main.removeCallbacks(refresh)
    super.onPause()
  }
}
