// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.lock

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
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
  private lateinit var setupView: TextView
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

    col.addView(header("Set up without a computer"))
    col.addView(TextView(this).apply { text = SETUP_STEPS; textSize = 14f })
    col.addView(row("Start" to { startSetup() },
        "Stop" to { startService(Intent(this, SetupService::class.java).setAction(SetupService.ACTION_STOP)) }))
    col.addView(row("About phone" to { startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)) },
        "Developer options" to { startActivity(SetupService.devOptionsIntent()) }))
    col.addView(CheckBox(this).apply {
      text = "Turn developer options and Wireless debugging off when done"
      isChecked = SetupService.prefs(this@MainActivity).getBoolean("cleanup", true)
      setOnCheckedChangeListener { _, on -> SetupService.prefs(this@MainActivity).edit().putBoolean("cleanup", on).apply() }
    })
    col.addView(row("Test VPN on (drops all)" to {
      val ask = VpnService.prepare(this)
      if (ask != null) startActivityForResult(ask, 2) else startService(Intent(this, TestVpn::class.java))
    }, "Test VPN off" to { startService(Intent(this, TestVpn::class.java).setAction(TestVpn.ACTION_STOP)) }))
    col.addView(row("Test: Wireless debugging back on" to {
      // Lets a computer reconnect after the cleanup step. Device owners may set this one.
      runCatching { Lock.dpm(this).setGlobalSetting(Lock.admin(this), SetupService.ADB_WIFI, "1") }
          .onSuccess { toast("Wireless debugging on") }.onFailure { toast("Failed: $it") }
    }))
    setupView = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 11f }
    col.addView(setupView)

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

  private fun startSetup() {
    SetupService.resetTimeline(this)
    SetupService.mark(this, "start tapped")
    val need = buildList {
      if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
      if (Build.VERSION.SDK_INT >= 37) add(Manifest.permission.ACCESS_LOCAL_NETWORK)
    }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
    if (need.isEmpty()) continueSetup() else requestPermissions(need.toTypedArray(), 1)
  }

  override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
    permissions.zip(grantResults.toList()).forEach { (p, r) ->
      SetupService.mark(this, "${p.substringAfterLast('.')} ${if (r == PackageManager.PERMISSION_GRANTED) "granted" else "denied"}")
    }
    if (requestCode == 1) continueSetup()
  }

  @Deprecated("Activity result API isn't worth it for a prototype")
  override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
    if (requestCode == 2 && resultCode == RESULT_OK) startService(Intent(this, TestVpn::class.java))
  }

  /** Starts the service that waits for the pairing code, then opens the next Settings screen. */
  private fun continueSetup() {
    startForegroundService(Intent(this, SetupService::class.java).setAction(SetupService.ACTION_START))
    if (Settings.Global.getInt(contentResolver, SetupService.DEV_OPTIONS, 0) == 1) startActivity(SetupService.devOptionsIntent())
    else startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))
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
    setupView.text = buildString {
      if (SetupService.running) appendLine("Setup running: ${SetupService.status}")
      append(SetupService.timeline(this@MainActivity))
    }
    logView.text = Lock.recent().reversed().joinToString("\n")
  }

  companion object {
    private val SETUP_STEPS = """
      |1. Remove every account from the phone for a moment (Settings > Accounts and backup > Manage accounts). Add them back when you're done.
      |2. Tap Start. Allow notifications and nearby devices.
      |3. Kemanda opens About phone. Tap Software information, then tap Build number 7 times.
      |4. Tap Kemanda's notification to open Developer options. Turn on Wireless debugging and allow it on this network.
      |5. Tap the words "Wireless debugging", then "Pair device with pairing code".
      |6. A Kemanda notification pops up. Tap Enter code, type the 6 digits and send.
      |Kemanda does the rest, then turns developer options back off.
    """.trimMargin()
  }

  private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
