// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.lock

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.CheckBox
import android.widget.CompoundButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * One screen: the escapes at the top, then a switch per restriction, then apps to pause.
 * Commands from a computer go to [AdbControl], not here: Android replays an activity's
 * starting intent when it recreates it, which once re-ran an old "remove" command.
 */
class MainActivity : Activity() {
  private val main = Handler(Looper.getMainLooper())
  private lateinit var status: TextView
  private lateinit var logView: TextView
  private val switches = mutableMapOf<String, Switch>()
  private val appBoxes = mutableMapOf<String, CheckBox>()

  private val refresh = object : Runnable {
    override fun run() {
      update()
      main.postDelayed(this, 2000)
    }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 48, 24, 24) }
    fun row(vararg b: Pair<String, () -> Unit>) = LinearLayout(this).apply {
      b.forEach { (label, f) ->
        addView(Button(this@MainActivity).apply { text = label; isAllCaps = false; setOnClickListener { f() } },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
      }
    }
    fun header(t: String) = TextView(this).apply { text = t; textSize = 16f; setTypeface(null, Typeface.BOLD); setPadding(0, 32, 0, 8) }

    status = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 12f }
    col.addView(status)

    col.addView(header("Escape (works offline)"))
    col.addView(Button(this).apply {
      text = "Remove device owner"
      isAllCaps = false
      setBackgroundColor(Color.rgb(183, 28, 28))
      setTextColor(Color.WHITE)
      setOnClickListener { toast(Lock.removeOwner(this@MainActivity) ?: "Device owner removed"); update() }
    })
    col.addView(row(
        "Undo all, stay owner" to { Lock.undoAll(this, "button"); update() },
        "Auto-undo in 10 min" to { AutoUndo.schedule(this, 10); update() },
        "Cancel auto-undo" to { AutoUndo.cancel(this); update() }))

    col.addView(header("Restrictions"))
    Lock.items.forEach { item ->
      val s = Switch(this).apply { text = item.label; setPadding(0, 12, 0, 12) }
      switches[item.key] = s
      col.addView(s)
    }

    col.addView(header("Pause apps"))
    launchableApps().forEach { (pkg, label) ->
      val b = CheckBox(this).apply { text = "$label  ($pkg)"; textSize = 13f }
      appBoxes[pkg] = b
      col.addView(b)
    }

    col.addView(header("Log"))
    logView = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 10f }
    col.addView(logView)

    setContentView(ScrollView(this).apply { addView(col) })
  }

  override fun onResume() {
    super.onResume()
    main.post(refresh)
  }

  override fun onPause() {
    super.onPause()
    main.removeCallbacks(refresh)
  }

  private fun launchableApps(): List<Pair<String, String>> {
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return packageManager.queryIntentActivities(launcher, 0)
        .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
        .filter { it.first != packageName && it.first != Lock.VPN_PKG }
        .distinctBy { it.first }
        .sortedBy { it.second.lowercase() }
  }

  private fun update() {
    val owner = Lock.isOwner(this)
    val d = Lock.dpm(this)
    val a = Lock.admin(this)
    val undoAt = AutoUndo.deadline(this)
    status.text = buildString {
      appendLine("Device owner: ${if (owner) "YES" else "no"}")
      appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
      if (owner) {
        appendLine("Always-on VPN: ${d.getAlwaysOnVpnPackage(a) ?: "none"}, lockdown ${d.isAlwaysOnVpnLockdownEnabled(a)}")
        appendLine("Paused apps: ${Lock.paused(this@MainActivity).size}")
      }
      if (undoAt > 0) appendLine("Auto-undo in ${((undoAt - System.currentTimeMillis()) / 1000).coerceAtLeast(0)} s")
    }
    switches.forEach { (key, s) ->
      s.setOnCheckedChangeListener(null)
      s.isEnabled = owner
      s.isChecked = Lock.isOn(this, key)
      s.setOnCheckedChangeListener { _: CompoundButton, on: Boolean ->
        Lock.set(this, key, on)?.let { toast(it) }
        update()
      }
    }
    val paused = Lock.paused(this)
    appBoxes.forEach { (pkg, b) ->
      b.setOnCheckedChangeListener(null)
      b.isEnabled = owner
      b.isChecked = pkg in paused
      b.setOnCheckedChangeListener { _: CompoundButton, on: Boolean ->
        Lock.pause(this, listOf(pkg), on)?.let { toast(it) }
        update()
      }
    }
    logView.text = Lock.recent().reversed().joinToString("\n")
  }

  private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
