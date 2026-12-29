package dev.kemanda.ocr

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Reads every photo in files/pages with each engine and writes files/results/<run>/<engine>/<page>.json.
 *
 *   adb shell am start -n dev.kemanda.ocr/.MainActivity --es engines mlkit,tess-fast,tess-best,paddle,nano \
 *       --es run r1 [--ei maxside 0] [--ei detmax 1600] [--es only pt-01]
 *
 * Pages named pt-* are read as Portuguese, the rest as English. The run ends with a "done" file.
 */
class MainActivity : Activity() {
  private lateinit var log: TextView
  private var started = false

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    log = TextView(this).apply { setPadding(32, 96, 32, 32); textSize = 12f }
    setContentView(ScrollView(this).apply { addView(log) })
    start()
  }

  override fun onNewIntent(intent: android.content.Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    if (!started) start() else say("busy; ignoring new intent")
  }

  private fun start() {
    val engines = (intent.getStringExtra("engines") ?: "").split(",").filter { it.isNotBlank() }
    if (engines.isEmpty()) {
      say("No engines given. Pages: ${pages().map { it.name }}")
      return
    }
    started = true
    val run = intent.getStringExtra("run") ?: "run"
    val maxSide = intent.getIntExtra("maxside", 0)
    val detMax = intent.getIntExtra("detmax", 1600)
    val only = intent.getStringExtra("only")
    thread(name = "ocr") {
      try {
        runAll(run, engines, maxSide, detMax, only)
      } catch (t: Throwable) {
        say("FAILED: ${Log.getStackTraceString(t)}")
      } finally {
        started = false
      }
    }
  }

  private fun pages(): List<File> =
      (getExternalFilesDir("pages")!!.listFiles() ?: emptyArray())
          .filter { it.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp") }
          .sortedBy { it.name }

  private fun runAll(run: String, engines: List<String>, maxSide: Int, detMax: Int, only: String?) {
    val out = File(getExternalFilesDir("results"), run)
    out.mkdirs()
    File(out, "done").delete()
    val logFile = File(out, "log.txt")
    val pages = pages().filter { only == null || it.name.contains(only) }
    say("run=$run pages=${pages.size} engines=$engines maxside=$maxSide detmax=$detMax", logFile)
    for (e in engines) {
      val t0 = SystemClock.elapsedRealtime()
      val engine: Engine = try {
        when (e) {
          "mlkit" -> MlKitEngine()
          "tess-fast" -> TessEngine(this, "fast")
          "tess-best" -> TessEngine(this, "best")
          "tess-fast-sauvola" -> TessEngine(this, "fast", sauvola = true)
          "tess-best-sauvola" -> TessEngine(this, "best", sauvola = true)
          "paddle" -> PaddleEngine(this, detMax)
          "nano" -> NanoEngine(this)
          else -> error("unknown engine $e")
        }
      } catch (t: Throwable) {
        say("$e: setup failed: $t", logFile)
        continue
      }
      say("$e: setup ${SystemClock.elapsedRealtime() - t0} ms ${(engine as? NanoEngine)?.info ?: ""}", logFile)
      val dir = File(out, e).apply { mkdirs() }
      for (p in pages) {
        val lang = if (p.name.startsWith("pt")) "por" else "eng"
        val bmp = load(p, maxSide)
        val t1 = SystemClock.elapsedRealtime()
        val r = try {
          engine.read(bmp, lang)
        } catch (t: Throwable) {
          PageResult(emptyList(), "", "error: $t")
        }
        val ms = SystemClock.elapsedRealtime() - t1
        val json = JSONObject()
            .put("engine", e).put("page", p.name).put("lang", lang).put("ms", ms)
            .put("w", bmp.width).put("h", bmp.height).put("note", r.note).put("text", r.text)
            .put("lines", JSONArray().apply {
              for (l in r.lines) put(JSONObject().put("t", l.text).put("k", l.block).put("c", l.conf.toDouble())
                  .put("b", JSONArray(listOf(l.box.left, l.box.top, l.box.right, l.box.bottom))))
            })
        File(dir, p.nameWithoutExtension + ".json").writeText(json.toString(1))
        bmp.recycle()
        say("$e ${p.name}: $ms ms, ${r.text.length} chars ${r.note}", logFile)
      }
      engine.close()
    }
    File(out, "done").writeText("ok\n")
    say("done", logFile)
  }

  /** Decodes a photo upright (EXIF rotation applied), optionally scaled so the long side is at most [maxSide]. */
  private fun load(f: File, maxSide: Int): Bitmap {
    var bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply {
      inPreferredConfig = Bitmap.Config.ARGB_8888
    })
    val deg = when (ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
      ExifInterface.ORIENTATION_ROTATE_90 -> 90f
      ExifInterface.ORIENTATION_ROTATE_180 -> 180f
      ExifInterface.ORIENTATION_ROTATE_270 -> 270f
      else -> 0f
    }
    val s = if (maxSide > 0) minOf(1f, maxSide.toFloat() / max(bmp.width, bmp.height)) else 1f
    if (deg != 0f || s < 1f) {
      val m = Matrix().apply { postRotate(deg); postScale(s, s) }
      val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
      if (r !== bmp) bmp.recycle()
      bmp = r
    }
    return bmp
  }

  private fun say(msg: String, file: File? = null) {
    Log.i("KOCR", msg)
    file?.appendText(msg + "\n")
    runOnUiThread { log.append(msg + "\n") }
  }
}
