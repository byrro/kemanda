// Copyright (c) Kemanda contributors
// SPDX-License-Identifier: Apache-2.0
package dev.kemanda.softlock

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** What the cover is showing, for the latency log. */
data class CoverRequest(val pkg: String, val label: String, val reason: String, val eventTs: Long, val detectedTs: Long)

/** Shared state between the watcher, the cover screen and the overlay. */
object CoverState {
  /** Package the cover screen is showing while it's in front, else null. */
  @Volatile var screenResumedFor: String? = null
  @Volatile var screenLaunchedAt = 0L
  /** The cover screen was launched and hasn't come to the front yet. */
  @Volatile var screenPending = false
  /** Package to wall-clock time: don't cover until then (the user is closing a pop-up or mini window). */
  val graceUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()
}

/**
 * Grabs audio focus while a cover is up, so well-behaved media apps and games pause their sound.
 * If another app takes focus back while the cover is up (media controls in the notification
 * shade), grab it again.
 */
object AudioGrab {
  private var request: AudioFocusRequest? = null
  private var pkg: String? = null
  private val main = android.os.Handler(android.os.Looper.getMainLooper())

  /** Set by the overlay and the cover screen: is a cover showing right now? */
  @Volatile var coverUp: () -> Boolean = { false }

  @Synchronized
  fun grab(ctx: Context, pkg: String, why: String = "cover") {
    if (request != null) return
    val app = ctx.applicationContext
    val am = app.getSystemService(AudioManager::class.java)
    val r =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build())
            .setOnAudioFocusChangeListener({ change ->
              if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                synchronized(this) { request = null }
                if (coverUp()) {
                  Store.log("audio_focus_lost", mapOf("pkg" to this.pkg, "change" to change))
                  main.postDelayed({ grab(app, this.pkg ?: "", "regrab") }, 300)
                }
              }
            }, main)
            .build()
    val res = am.requestAudioFocus(r)
    request = if (res == AudioManager.AUDIOFOCUS_REQUEST_FAILED) null else r
    this.pkg = pkg
    Store.log("audio_focus", mapOf("pkg" to pkg, "why" to why, "result" to
        when (res) {
          AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> "granted"
          AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> "delayed"
          else -> "failed"
        }))
  }

  /** Takes focus for a moment, so a blocked app playing in the background pauses. */
  fun pulse(ctx: Context, pkg: String) {
    main.post {
      if (request != null) return@post
      grab(ctx, pkg, "background_playback")
      main.postDelayed({ if (!coverUp()) release(ctx) }, 2_000)
    }
  }

  @Synchronized
  fun release(ctx: Context) {
    val r = request ?: return
    ctx.applicationContext.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(r)
    request = null
  }
}

/** The cover's content, used by both the cover screen and the overlay. */
object CoverView {
  interface Actions {
    fun session(minutes: Int)
    fun home()
    fun notDistraction()
    /** Only on the overlay: opens the app's info page to force-stop a mini or pop-up window. */
    fun closeApp() {}
  }

  fun build(ctx: Context, req: CoverRequest, automatic: Boolean, actions: Actions, showClose: Boolean = false): View {
    val d = ctx.resources.displayMetrics.density
    val pad = (24 * d).toInt()
    val root =
        LinearLayout(ctx).apply {
          orientation = LinearLayout.VERTICAL
          gravity = Gravity.CENTER
          setPadding(pad, pad, pad, pad)
          setBackgroundColor(Color.rgb(0, 77, 64))
        }
    fun text(s: String, size: Float) =
        TextView(ctx).apply {
          text = s
          textSize = size
          setTextColor(Color.WHITE)
          gravity = Gravity.CENTER
          setPadding(0, pad / 3, 0, pad / 3)
        }
    root.addView(text("${req.label} is blocked", 28f))
    root.addView(text(req.reason, 15f))
    root.addView(text("Kemanda knows which app is open, never what's on the screen.", 13f))
    fun button(s: String, onClick: () -> Unit) =
        Button(ctx).apply {
          text = s
          setOnClickListener { onClick() }
        }
    root.addView(button("Start a 5-minute session") { actions.session(5) })
    root.addView(button("Go home") { actions.home() })
    if (showClose) root.addView(button("Close ${req.label} (force stop)") { actions.closeApp() })
    if (automatic) root.addView(button("Not a distraction (wrong match)") { actions.notDistraction() })
    return root
  }

  /** Logs when the cover first draws, with the time since the app came to the front. */
  fun logFirstDraw(v: View, kind: String, req: CoverRequest) {
    v.viewTreeObserver.addOnPreDrawListener(
        object : ViewTreeObserver.OnPreDrawListener {
          override fun onPreDraw(): Boolean {
            v.viewTreeObserver.removeOnPreDrawListener(this)
            val now = System.currentTimeMillis()
            Store.log("cover_shown", mapOf(
                "kind" to kind,
                "pkg" to req.pkg,
                "eventToShownMs" to (now - req.eventTs),
                "eventToDetectedMs" to (req.detectedTs - req.eventTs),
                "detectedToShownMs" to (now - req.detectedTs)))
            return true
          }
        })
  }

  fun goHome(ctx: Context) {
    ctx.startActivity(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  }

  fun openApp(ctx: Context, pkg: String) {
    ctx.packageManager.getLaunchIntentForPackage(pkg)?.let {
      ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
  }
}

/** Kemanda's own screen, opened on top of the distraction. */
class CoverActivity : Activity() {
  companion object {
    fun intent(ctx: Context, req: CoverRequest): Intent =
        Intent(ctx, CoverActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            .putExtra("pkg", req.pkg)
            .putExtra("label", req.label)
            .putExtra("reason", req.reason)
            .putExtra("eventTs", req.eventTs)
            .putExtra("detectedTs", req.detectedTs)
  }

  private lateinit var req: CoverRequest

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    Store.init(this)
    show(intent)
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    show(intent)
  }

  private fun show(i: Intent) {
    req =
        CoverRequest(
            i.getStringExtra("pkg") ?: "",
            i.getStringExtra("label") ?: "",
            i.getStringExtra("reason") ?: "",
            i.getLongExtra("eventTs", 0),
            i.getLongExtra("detectedTs", 0))
    val automatic = Classifier.verdict(this, req.pkg).automatic
    val v =
        CoverView.build(this, req, automatic,
            object : CoverView.Actions {
              override fun session(minutes: Int) {
                Store.startSession(req.pkg, minutes)
                Store.log("session_start", mapOf("pkg" to req.pkg, "minutes" to minutes, "from" to "screen"))
                finish()
                CoverView.openApp(this@CoverActivity, req.pkg)
              }

              override fun home() {
                Store.log("cover_home", mapOf("pkg" to req.pkg, "from" to "screen"))
                CoverView.goHome(this@CoverActivity)
                finish()
              }

              override fun notDistraction() {
                Store.setOverride(req.pkg, false)
                Store.log("override", mapOf("pkg" to req.pkg, "block" to false, "from" to "screen"))
                finish()
                CoverView.openApp(this@CoverActivity, req.pkg)
              }
            })
    v.fitsSystemWindows = true
    setContentView(v)
    CoverView.logFirstDraw(v, "screen", req)
  }

  override fun onResume() {
    super.onResume()
    CoverState.screenResumedFor = req.pkg
    CoverState.screenPending = false
    AudioGrab.grab(this, req.pkg)
  }

  override fun onPause() {
    super.onPause()
    CoverState.screenResumedFor = null
    AudioGrab.release(this)
  }

  @Deprecated("Simple back handling is enough for the prototype")
  override fun onBackPressed() {
    // Back goes home, never back to the distraction.
    CoverView.goHome(this)
    finish()
  }
}

/** A window drawn over everything, from the watcher service. */
class OverlayCover(private val ctx: Context) {
  private val wm = ctx.getSystemService(WindowManager::class.java)
  private var view: View? = null
  var shownFor: String? = null
    private set

  fun show(req: CoverRequest) {
    if (shownFor == req.pkg) return
    hide()
    val automatic = Classifier.verdict(ctx, req.pkg).automatic
    val content =
        CoverView.build(ctx, req, automatic,
            object : CoverView.Actions {
              override fun session(minutes: Int) {
                Store.startSession(req.pkg, minutes)
                Store.log("session_start", mapOf("pkg" to req.pkg, "minutes" to minutes, "from" to "overlay"))
                hide()
              }

              override fun home() {
                Store.log("cover_home", mapOf("pkg" to req.pkg, "from" to "overlay"))
                CoverView.goHome(ctx)
                hide()
              }

              override fun notDistraction() {
                Store.setOverride(req.pkg, false)
                Store.log("override", mapOf("pkg" to req.pkg, "block" to false, "from" to "overlay"))
                hide()
              }

              override fun closeApp() {
                CoverState.graceUntil[req.pkg] = System.currentTimeMillis() + 30_000
                Store.log("cover_close_app", mapOf("pkg" to req.pkg))
                ctx.startActivity(
                    Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(android.net.Uri.parse("package:${req.pkg}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                hide()
              }
            },
            showClose = true)
    // Back on the overlay goes home too.
    val v =
        object : LinearLayout(ctx) {
          override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
              CoverView.goHome(ctx)
              hide()
              return true
            }
            return super.dispatchKeyEvent(event)
          }
        }
    v.addView(content, LinearLayout.LayoutParams(-1, -1))
    val lp =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.OPAQUE)
    lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    lp.title = "Kemanda cover"
    try {
      wm.addView(v, lp)
    } catch (e: Exception) {
      Store.log("overlay_error", mapOf("pkg" to req.pkg, "error" to e.toString()))
      return
    }
    view = v
    shownFor = req.pkg
    CoverView.logFirstDraw(v, "overlay", req)
    AudioGrab.grab(ctx, req.pkg)
  }

  fun hide() {
    val v = view ?: return
    runCatching { wm.removeView(v) }
    view = null
    shownFor = null
    if (CoverState.screenResumedFor == null) AudioGrab.release(ctx)
  }
}
