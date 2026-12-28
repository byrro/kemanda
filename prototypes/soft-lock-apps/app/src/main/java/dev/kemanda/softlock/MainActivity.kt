// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.softlock

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Prototype screen: permissions, watcher switch, cover mode, poll interval, test reports, recent
 * events and how each launcher app is classified (tap an app to fix a wrong match).
 *
 * adb shortcuts (extras): mode=SCREEN|OVERLAY|AUTO, interval=<ms>, start=true, stop=true,
 * clearLog=true, report=true (saves files/report.json), send=true, note=<text>,
 * session=<package> minutes=<n>, endSession=<package>, block|allow|auto=<package> (override),
 * reportUrl=<url>.
 */
class MainActivity : Activity() {
  companion object {
    const val REPORT_URL_HINT = "http://<developer machine's tailnet IP>:8781/report"
  }

  private val handler = Handler(Looper.getMainLooper())
  private lateinit var status: TextView
  private lateinit var events: TextView
  private lateinit var appsBox: LinearLayout
  private lateinit var note: EditText
  private lateinit var url: EditText
  private val time = SimpleDateFormat("HH:mm:ss", Locale.US)

  private val refresh =
      object : Runnable {
        override fun run() {
          updateStatus()
          handler.postDelayed(this, 2000)
        }
      }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    Store.init(this)
    val d = resources.displayMetrics.density
    val pad = (16 * d).toInt()
    val root =
        LinearLayout(this).apply {
          orientation = LinearLayout.VERTICAL
          setPadding(pad, pad, pad, pad)
        }
    fun heading(s: String) =
        root.addView(TextView(this).apply {
          text = s
          textSize = 18f
          setPadding(0, pad, 0, pad / 3)
        })
    fun button(s: String, onClick: () -> Unit) =
        root.addView(Button(this).apply {
          text = s
          setOnClickListener { onClick() }
        })

    root.addView(TextView(this).apply {
      text = "Kemanda soft lock prototype"
      textSize = 22f
    })
    status = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 12f }
    root.addView(status)

    heading("Permissions")
    button("Usage access") {
      open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).setData(Uri.parse("package:$packageName")),
          Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
    }
    button("Display over other apps") {
      open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).setData(Uri.parse("package:$packageName")))
    }
    button("Allow notifications") { requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2) }
    button("App info (battery: set to Unrestricted)") {
      open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:$packageName")))
    }

    heading("Watcher")
    button("Start watcher") { WatcherService.start(this); handler.postDelayed({ updateStatus() }, 500) }
    button("Stop watcher") { WatcherService.stop(this); handler.postDelayed({ updateStatus() }, 500) }

    heading("Cover")
    val modes = RadioGroup(this)
    for (m in CoverMode.values()) {
      modes.addView(RadioButton(this).apply {
        text = m.label
        id = View.generateViewId()
        isChecked = Store.mode == m
        setOnCheckedChangeListener { _, on -> if (on) Store.mode = m }
      })
    }
    root.addView(modes)

    heading("Check every")
    val intervals = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
    for (ms in listOf(250L, 500L, 1000L, 2000L)) {
      intervals.addView(RadioButton(this).apply {
        text = if (ms < 1000) "$ms ms" else "${ms / 1000} s"
        id = View.generateViewId()
        isChecked = Store.intervalMs == ms
        setOnCheckedChangeListener { _, on -> if (on) Store.intervalMs = ms }
      })
    }
    root.addView(intervals)

    heading("Report")
    note = EditText(this).apply { hint = "Note for the report (what you tested)" }
    root.addView(note)
    url = EditText(this).apply {
      hint = REPORT_URL_HINT
      setText(Store.reportUrl)
      textSize = 12f
      inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
    }
    root.addView(url)
    button("Send report") { sendReport() }
    button("Clear event log") { Store.clearLog(); updateStatus() }

    heading("Recent events")
    events = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 10f; setTextIsSelectable(true) }
    root.addView(events)

    heading("Apps with a launcher icon (tap to fix a match)")
    appsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    root.addView(appsBox)

    val scroll = ScrollView(this).apply { addView(root) }
    scroll.setOnApplyWindowInsetsListener { v, insets ->
      val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
      v.setPadding(b.left, b.top, b.right, b.bottom)
      insets
    }
    setContentView(scroll)
    handleExtras(intent)
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    handleExtras(intent)
  }

  private fun handleExtras(i: Intent) {
    i.getStringExtra("mode")?.let { m -> runCatching { Store.mode = CoverMode.valueOf(m) } }
    i.getStringExtra("interval")?.toLongOrNull()?.let { Store.intervalMs = it }
    if (i.hasExtra("interval") && i.getStringExtra("interval") == null) Store.intervalMs = i.getIntExtra("interval", 500).toLong()
    if (i.getBooleanExtra("clearLog", false)) Store.clearLog()
    i.getStringExtra("session")?.let { Store.startSession(it, i.getIntExtra("minutes", 5)) }
    i.getStringExtra("endSession")?.let { Store.endSession(it) }
    i.getStringExtra("block")?.let { Store.setOverride(it, true) }
    i.getStringExtra("allow")?.let { Store.setOverride(it, false) }
    i.getStringExtra("auto")?.let { Store.setOverride(it, null) }
    i.getStringExtra("reportUrl")?.let { Store.reportUrl = it; if (::url.isInitialized) url.setText(it) }
    if (i.getBooleanExtra("stop", false)) WatcherService.stop(this)
    if (i.getBooleanExtra("start", false)) WatcherService.start(this)
    val n = i.getStringExtra("note") ?: ""
    if (i.getBooleanExtra("report", false)) Thread { Report.save(this, Report.build(this, n)) }.start()
    if (i.getBooleanExtra("send", false)) {
      Thread {
        val msg = Report.send(Store.reportUrl, Report.build(this, n))
        Store.log("report_sent", mapOf("result" to msg))
      }.start()
    }
  }

  override fun onResume() {
    super.onResume()
    handler.post(refresh)
    loadApps()
  }

  override fun onPause() {
    super.onPause()
    handler.removeCallbacks(refresh)
  }

  private fun open(vararg intents: Intent) {
    for (i in intents) {
      try {
        startActivity(i)
        return
      } catch (e: ActivityNotFoundException) {}
    }
  }

  private fun updateStatus() {
    fun mark(b: Boolean) = if (b) "on " else "OFF"
    val battery = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
    val notif = checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED
    status.text =
        "usage access     ${mark(WatcherService.usageAccessOn(this))}\n" +
            "over other apps  ${mark(WatcherService.overlayOn(this))}\n" +
            "notifications    ${mark(notif)}\n" +
            "battery unrestr. ${mark(battery)}\n" +
            "watcher          ${if (WatcherService.running) "running" else "stopped"}\n" +
            "mode ${Store.mode.name}, every ${Store.intervalMs} ms\n" +
            WatcherService.lastStatus
    events.text =
        Store.readLog(25).reversed().joinToString("\n") { o ->
          val t = time.format(Date(o.optLong("t")))
          val rest = o.keys().asSequence().filter { it != "t" && it != "type" }
              .joinToString(" ") { k -> "$k=${o.opt(k)}" }
          "$t ${o.optString("type")} $rest"
        }
  }

  private fun loadApps() {
    Thread {
          val verdicts = Classifier.launcherPackages(this).map { Classifier.verdict(this, it) }
              .sortedWith(compareBy({ !it.blocked }, { it.label.lowercase() }))
          runOnUiThread { showApps(verdicts) }
        }
        .start()
  }

  private fun showApps(verdicts: List<Verdict>) {
    appsBox.removeAllViews()
    val blocked = verdicts.count { it.blocked }
    appsBox.addView(TextView(this).apply { text = "${verdicts.size} apps, $blocked blocked" })
    for (v in verdicts) {
      appsBox.addView(TextView(this).apply {
        val session = if (Store.inSession(v.pkg)) " [session]" else ""
        text = (if (v.blocked) "■ " else "□ ") + v.label + session + "\n   " + v.reason + " · " + v.pkg
        textSize = 13f
        setPadding(0, 8, 0, 8)
        setOnClickListener {
          // Cycle: automatic -> opposite of automatic -> automatic.
          Store.setOverride(v.pkg, if (v.override == null) !v.automatic else null)
          Store.log("override", mapOf("pkg" to v.pkg, "block" to Store.override(v.pkg), "from" to "list"))
          loadApps()
        }
      })
    }
  }

  private fun sendReport() {
    val target = url.text.toString()
    Store.reportUrl = target
    val n = note.text.toString()
    Thread {
          val msg = Report.send(target, Report.build(this, n))
          runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
        }
        .start()
  }
}
