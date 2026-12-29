package dev.kemanda.ocr

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

class MlKitEngine : Engine {
  override val name = "mlkit"
  private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

  override fun read(bmp: Bitmap, lang: String): PageResult {
    val result = Tasks.await(recognizer.process(InputImage.fromBitmap(bmp, 0)))
    val lines = ArrayList<Line>()
    result.textBlocks.forEachIndexed { i, b ->
      for (l in b.lines) lines += Line(l.text, l.boundingBox ?: Rect(), i, l.confidence)
    }
    return PageResult(lines, joinLines(lines))
  }

  override fun close() = recognizer.close()
}
