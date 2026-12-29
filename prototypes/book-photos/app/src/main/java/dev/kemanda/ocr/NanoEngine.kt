package dev.kemanda.ocr

import android.app.Activity
import android.graphics.Bitmap
import android.util.Log
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.ImagePart
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.runBlocking
import kotlin.math.max

/**
 * Gemini Nano through ML Kit GenAI (AICore). Setup fails with the feature status if Nano isn't ready.
 * The model is only downloaded when the run is started with `--ez nanodownload true`.
 */
class NanoEngine(activity: Activity) : Engine {
  override val name = "nano"
  private val model = Generation.getClient()
  val info: String

  init {
    val download = activity.intent.getBooleanExtra("nanodownload", false)
    info = runBlocking {
      var status = model.checkStatus()
      Log.i("KOCR", "nano status ${statusName(status)}")
      if (status == FeatureStatus.DOWNLOADABLE && download) {
        model.download().collect { s ->
          when (s) {
            is DownloadStatus.DownloadProgress -> Log.i("KOCR", "nano download ${s.totalBytesDownloaded / 1_000_000} MB")
            is DownloadStatus.DownloadFailed -> throw s.e
            else -> Log.i("KOCR", "nano download $s")
          }
        }
        status = model.checkStatus()
      }
      check(status == FeatureStatus.AVAILABLE) { "Gemini Nano status ${statusName(status)}" }
      "model=${model.getBaseModelName()} tokens=${model.getTokenLimit()}"
    }
    Log.i("KOCR", "nano $info")
  }

  override fun read(bmp: Bitmap, lang: String): PageResult {
    val s = minOf(1f, 1536f / max(bmp.width, bmp.height))
    val img = if (s < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt(), (bmp.height * s).toInt(), true) else bmp
    val prompt = "This is a photo of a book page. Transcribe the main text exactly as printed, in reading order. " +
        "Leave out running headers and page numbers. Keep footnotes at the end. Separate paragraphs with a blank line. " +
        "Output only the transcribed text."
    val r = runBlocking {
      model.generateContent(generateContentRequest(ImagePart(img), TextPart(prompt)) {
        temperature = 0f
        topK = 1
        maxOutputTokens = 2000
      })
    }
    if (img !== bmp) img.recycle()
    val c = r.candidates.firstOrNull()
    return PageResult(emptyList(), c?.text?.trim() ?: "", "finish=${c?.finishReason} $info")
  }

  override fun close() = model.close()

  private fun statusName(s: Int) = when (s) {
    FeatureStatus.UNAVAILABLE -> "UNAVAILABLE"
    FeatureStatus.DOWNLOADABLE -> "DOWNLOADABLE"
    FeatureStatus.DOWNLOADING -> "DOWNLOADING"
    FeatureStatus.AVAILABLE -> "AVAILABLE"
    else -> "unknown $s"
  }
}
