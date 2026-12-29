package dev.kemanda.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import java.io.File

/**
 * One line of text found on the page, in the engine's own order. [block] groups lines the engine put together.
 * [conf] is the engine's own confidence, 0 to 1, or -1 if it has none.
 */
data class Line(val text: String, val box: Rect, val block: Int, val conf: Float = -1f)

data class PageResult(val lines: List<Line>, val text: String, val note: String = "")

/** A page reader. [lang] is a Tesseract code: "por" or "eng". */
interface Engine {
  val name: String
  fun read(bmp: Bitmap, lang: String): PageResult
  fun close() {}
}

/** Copies an asset to app storage once, for libraries that need a file path. */
fun assetFile(ctx: Context, path: String): File {
  val out = File(ctx.filesDir, path)
  if (!out.exists()) {
    out.parentFile!!.mkdirs()
    ctx.assets.open(path).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
  }
  return out
}

/** Joins lines into text: blank line between blocks. */
fun joinLines(lines: List<Line>): String {
  val sb = StringBuilder()
  var last = -1
  for (l in lines) {
    if (sb.isNotEmpty()) sb.append(if (l.block != last) "\n\n" else "\n")
    sb.append(l.text)
    last = l.block
  }
  return sb.toString()
}
