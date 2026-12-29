package dev.kemanda.ocr

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel.RIL_BLOCK
import com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE
import java.io.File

/**
 * Tesseract with the "fast" or "best" language files (tessdata_fast / tessdata_best).
 * [sauvola] switches binarization from Otsu (one threshold for the page) to Sauvola (local thresholds),
 * which copes better with shadows and uneven light.
 */
class TessEngine(private val ctx: Context, private val variant: String, private val sauvola: Boolean = false) : Engine {
  override val name = "tess-$variant" + if (sauvola) "-sauvola" else ""
  private var api: TessBaseAPI? = null
  private var apiLang = ""

  private fun api(lang: String): TessBaseAPI {
    if (api != null && apiLang == lang) return api!!
    api?.recycle()
    for (l in lang.split("+")) assetFile(ctx, "tess-$variant/tessdata/$l.traineddata")
    val a = TessBaseAPI()
    check(a.init(File(ctx.filesDir, "tess-$variant").path, lang, TessBaseAPI.OEM_LSTM_ONLY)) { "tesseract init failed" }
    a.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
    if (sauvola) a.setVariable("thresholding_method", "2")
    api = a
    apiLang = lang
    return a
  }

  override fun read(bmp: Bitmap, lang: String): PageResult {
    val a = api(lang)
    a.setImage(bmp)
    a.getUTF8Text() // runs recognition
    val lines = ArrayList<Line>()
    val it = a.resultIterator
    var block = -1
    it.begin()
    do {
      if (it.isAtBeginningOf(RIL_BLOCK)) block++
      val text = it.getUTF8Text(RIL_TEXTLINE)?.trimEnd() ?: continue
      if (text.isNotBlank()) lines += Line(text, it.getBoundingRect(RIL_TEXTLINE), block, it.confidence(RIL_TEXTLINE) / 100f)
    } while (it.next(RIL_TEXTLINE))
    it.delete()
    a.clear()
    return PageResult(lines, joinLines(lines))
  }

  override fun close() {
    api?.recycle()
    api = null
  }
}
