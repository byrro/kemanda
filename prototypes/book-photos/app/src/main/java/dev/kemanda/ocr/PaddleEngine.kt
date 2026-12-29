package dev.kemanda.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * PaddleOCR PP-OCRv5 mobile (detector + Latin recognizer) on ONNX Runtime.
 * A small Kotlin port of the PaddleOCR / RapidOCR pipeline: DB text detection, rotated-box crops,
 * CTC decoding. No layout analysis: lines are sorted top to bottom, then left to right.
 *
 * [detMax] caps the long side of the image the detector sees; crops for recognition come from the
 * full image.
 */
class PaddleEngine(ctx: Context, private val detMax: Int) : Engine {
  override val name = "paddle"
  private val env = OrtEnvironment.getEnvironment()
  private val det: OrtSession
  private val rec: OrtSession
  private val dict: List<String>

  init {
    val opts = OrtSession.SessionOptions().apply {
      setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
    }
    det = env.createSession(ctx.assets.open("paddle/det.onnx").readBytes(), opts)
    rec = env.createSession(ctx.assets.open("paddle/rec-latin.onnx").readBytes(), opts)
    // Index 0 is the CTC blank; the space comes after the dictionary.
    dict = ctx.assets.open("paddle/latin_dict.txt").bufferedReader().readLines() + " "
  }

  private class Pt(val x: Float, val y: Float)
  private class Quad(val tl: Pt, val tr: Pt, val br: Pt, val bl: Pt)

  /** Rotated rectangle: center, unit axis u (the more horizontal one), width along u, height along v. */
  private class RRect(val cx: Float, val cy: Float, val ux: Float, val uy: Float, val w: Float, val h: Float) {
    val vx get() = -uy
    val vy get() = ux
    fun grow(d: Float) = RRect(cx, cy, ux, uy, w + 2 * d, h + 2 * d)
    fun corner(su: Float, sv: Float) =
        Pt(cx + ux * w / 2 * su + vx * h / 2 * sv, cy + uy * w / 2 * su + vy * h / 2 * sv)
  }

  override fun read(bmp: Bitmap, lang: String): PageResult {
    val W = bmp.width
    val H = bmp.height
    val px = IntArray(W * H)
    bmp.getPixels(px, 0, W, 0, 0, W, H)
    val lines = ArrayList<Line>()
    for (q in detect(bmp)) {
      val (text, conf) = recognize(px, W, H, q) ?: continue
      val xs = listOf(q.tl.x, q.tr.x, q.br.x, q.bl.x)
      val ys = listOf(q.tl.y, q.tr.y, q.br.y, q.bl.y)
      val box = Rect(xs.min().toInt(), ys.min().toInt(), xs.max().toInt(), ys.max().toInt())
      lines += Line(text, box, 0, conf)
    }
    return PageResult(lines, lines.joinToString("\n") { it.text })
  }

  // ---- detection ----

  private fun detect(bmp: Bitmap): List<Quad> {
    val W = bmp.width
    val H = bmp.height
    val s = min(1f, detMax.toFloat() / max(W, H))
    val w = max(32, (W * s / 32).roundToInt() * 32)
    val h = max(32, (H * s / 32).roundToInt() * 32)
    val small = Bitmap.createScaledBitmap(bmp, w, h, true)
    val px = IntArray(w * h)
    small.getPixels(px, 0, w, 0, 0, w, h)
    if (small !== bmp) small.recycle()
    val n = w * h
    val fb = floatBuffer(3 * n)
    // PaddleOCR feeds BGR with ImageNet mean/std in that order.
    for (i in 0 until n) {
      val p = px[i]
      fb.put(i, ((p and 255) / 255f - 0.485f) / 0.229f)
      fb.put(n + i, ((p shr 8 and 255) / 255f - 0.456f) / 0.224f)
      fb.put(2 * n + i, ((p shr 16 and 255) / 255f - 0.406f) / 0.225f)
    }
    val prob = run(det, fb, longArrayOf(1, 3, h.toLong(), w.toLong()))
    check(prob.size == n) { "unexpected det output ${prob.size}" }
    val sx = W.toFloat() / w
    val sy = H.toFloat() / h
    val quads = boxes(prob, w, h).map { r ->
      fun sc(p: Pt) = Pt((p.x * sx).coerceIn(0f, W - 1f), (p.y * sy).coerceIn(0f, H - 1f))
      Quad(sc(r.corner(-1f, -1f)), sc(r.corner(1f, -1f)), sc(r.corner(1f, 1f)), sc(r.corner(-1f, 1f)))
    }
    return sortBoxes(quads, 10 * sy)
  }

  /** DB post-processing: threshold 0.3, box score 0.6, unclip 1.5 (PaddleOCR defaults). */
  private fun boxes(prob: FloatArray, w: Int, h: Int): List<RRect> {
    val seen = BooleanArray(w * h)
    val stack = IntArray(w * h)
    val rowMin = IntArray(h) { Int.MAX_VALUE }
    val rowMax = IntArray(h) { -1 }
    val out = ArrayList<RRect>()
    for (start in 0 until w * h) {
      if (seen[start] || prob[start] <= 0.3f) continue
      var sp = 0
      stack[sp++] = start
      seen[start] = true
      var y0 = h
      var y1 = -1
      var count = 0
      while (sp > 0) {
        val i = stack[--sp]
        val x = i % w
        val y = i / w
        count++
        if (x < rowMin[y]) rowMin[y] = x
        if (x > rowMax[y]) rowMax[y] = x
        if (y < y0) y0 = y
        if (y > y1) y1 = y
        for (dy in -1..1) for (dx in -1..1) {
          val nx = x + dx
          val ny = y + dy
          if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
          val j = ny * w + nx
          if (!seen[j] && prob[j] > 0.3f) {
            seen[j] = true
            stack[sp++] = j
          }
        }
      }
      val pts = ArrayList<Pt>()
      for (y in y0..y1) {
        if (rowMax[y] >= 0) {
          pts += Pt(rowMin[y].toFloat(), y.toFloat())
          if (rowMax[y] != rowMin[y]) pts += Pt(rowMax[y].toFloat(), y.toFloat())
        }
        rowMin[y] = Int.MAX_VALUE
        rowMax[y] = -1
      }
      if (count < 4 || out.size >= 1000) continue
      val r = minAreaRect(pts) ?: continue
      if (min(r.w, r.h) < 3) continue
      if (boxScore(prob, w, h, r) < 0.6f) continue
      val g = r.grow(r.w * r.h * 1.5f / (2 * (r.w + r.h)))
      if (min(g.w, g.h) < 5) continue
      out += g
    }
    return out
  }

  private fun minAreaRect(pts: List<Pt>): RRect? {
    val hull = convexHull(pts)
    if (hull.size < 3) return null
    var best = Float.MAX_VALUE
    var r: RRect? = null
    for (i in hull.indices) {
      val a = hull[i]
      val b = hull[(i + 1) % hull.size]
      val ex = b.x - a.x
      val ey = b.y - a.y
      val len = sqrt(ex * ex + ey * ey)
      if (len == 0f) continue
      val ux = ex / len
      val uy = ey / len
      var minU = Float.MAX_VALUE; var maxU = -Float.MAX_VALUE
      var minV = Float.MAX_VALUE; var maxV = -Float.MAX_VALUE
      for (p in hull) {
        val pu = p.x * ux + p.y * uy
        val pv = -p.x * uy + p.y * ux
        minU = min(minU, pu); maxU = max(maxU, pu)
        minV = min(minV, pv); maxV = max(maxV, pv)
      }
      val area = (maxU - minU) * (maxV - minV)
      if (area < best) {
        best = area
        val cu = (minU + maxU) / 2
        val cv = (minV + maxV) / 2
        // v = (-uy, ux)
        r = RRect(cu * ux - cv * uy, cu * uy + cv * ux, ux, uy, maxU - minU, maxV - minV)
      }
    }
    val q = r ?: return null
    // Make u the more horizontal axis, pointing right; v then points down.
    var ux = q.ux; var uy = q.uy; var w = q.w; var hh = q.h
    if (abs(uy) > abs(ux)) {
      val t = ux; ux = -uy; uy = t // rotate 90°
      val tw = w; w = hh; hh = tw
    }
    if (ux < 0) { ux = -ux; uy = -uy }
    return RRect(q.cx, q.cy, ux, uy, w, hh)
  }

  private fun convexHull(pts: List<Pt>): List<Pt> {
    val p = pts.sortedWith(compareBy({ it.x }, { it.y }))
    if (p.size < 3) return p
    fun cross(o: Pt, a: Pt, b: Pt) = (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
    val lower = ArrayList<Pt>()
    for (q in p) {
      while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), q) <= 0) lower.removeAt(lower.size - 1)
      lower += q
    }
    val upper = ArrayList<Pt>()
    for (q in p.asReversed()) {
      while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), q) <= 0) upper.removeAt(upper.size - 1)
      upper += q
    }
    lower.removeAt(lower.size - 1)
    upper.removeAt(upper.size - 1)
    return lower + upper
  }

  private fun boxScore(prob: FloatArray, w: Int, h: Int, r: RRect): Float {
    val ext = (abs(r.ux) * r.w + abs(r.vx) * r.h) / 2
    val eyt = (abs(r.uy) * r.w + abs(r.vy) * r.h) / 2
    val x0 = max(0, floor(r.cx - ext).toInt()); val x1 = min(w - 1, ceil(r.cx + ext).toInt())
    val y0 = max(0, floor(r.cy - eyt).toInt()); val y1 = min(h - 1, ceil(r.cy + eyt).toInt())
    var sum = 0.0
    var n = 0
    for (y in y0..y1) for (x in x0..x1) {
      val dx = x - r.cx
      val dy = y - r.cy
      if (abs(dx * r.ux + dy * r.uy) <= r.w / 2 + 0.5f && abs(dx * r.vx + dy * r.vy) <= r.h / 2 + 0.5f) {
        sum += prob[y * w + x]
        n++
      }
    }
    return if (n == 0) 0f else (sum / n).toFloat()
  }

  /** PaddleOCR's sorted_boxes: top to bottom, and left to right within about one line. */
  private fun sortBoxes(q: List<Quad>, tol: Float): List<Quad> {
    val b = q.sortedWith(compareBy({ it.tl.y }, { it.tl.x })).toMutableList()
    for (i in 0 until b.size - 1) {
      for (j in i downTo 0) {
        if (abs(b[j + 1].tl.y - b[j].tl.y) < tol && b[j + 1].tl.x < b[j].tl.x) {
          val t = b[j]; b[j] = b[j + 1]; b[j + 1] = t
        } else break
      }
    }
    return b
  }

  // ---- recognition ----

  private fun recognize(px: IntArray, W: Int, H: Int, q: Quad): Pair<String, Float>? {
    fun dist(a: Pt, b: Pt) = sqrt((a.x - b.x) * (a.x - b.x) + (a.y - b.y) * (a.y - b.y))
    var cw = max(dist(q.tl, q.tr), dist(q.bl, q.br))
    var ch = max(dist(q.tl, q.bl), dist(q.tr, q.br))
    if (cw < 1 || ch < 1) return null
    // Origin and axes of the crop; tall crops are turned 90° like PaddleOCR does.
    var o = q.tl; var ax = q.tr; var ay = q.bl
    if (ch / cw >= 1.5f) {
      o = q.tr; ax = q.br; ay = q.tl
      val t = cw; cw = ch; ch = t
    }
    val dxx = ax.x - o.x; val dxy = ax.y - o.y
    val dyx = ay.x - o.x; val dyy = ay.y - o.y
    val hh = 48
    val rw = max(1, min(4000, ceil(hh * cw / ch).toInt()))
    val imgW = max(320, rw)
    val n = hh * imgW
    val fb = floatBuffer(3 * n) // zeros = padding
    for (y in 0 until hh) {
      val fy = (y + 0.5f) / hh
      for (x in 0 until rw) {
        val fx = (x + 0.5f) / rw
        val sxp = o.x + fx * dxx + fy * dyx - 0.5f
        val syp = o.y + fx * dxy + fy * dyy - 0.5f
        val p = bilinear(px, W, H, sxp, syp)
        val i = y * imgW + x
        // BGR, like PaddleOCR.
        fb.put(i, ((p and 255) / 255f - 0.5f) / 0.5f)
        fb.put(n + i, ((p shr 8 and 255) / 255f - 0.5f) / 0.5f)
        fb.put(2 * n + i, ((p shr 16 and 255) / 255f - 0.5f) / 0.5f)
      }
    }
    val out = run(rec, fb, longArrayOf(1, 3, hh.toLong(), imgW.toLong()))
    val classes = dict.size + 1
    val steps = out.size / classes
    check(steps * classes == out.size) { "unexpected rec output ${out.size} for $classes classes" }
    val sb = StringBuilder()
    var prev = 0
    var conf = 0.0
    var nConf = 0
    for (t in 0 until steps) {
      var best = 0
      var bestP = -1f
      for (c in 0 until classes) {
        val v = out[t * classes + c]
        if (v > bestP) { bestP = v; best = c }
      }
      if (best != 0 && best != prev) {
        sb.append(dict[best - 1])
        conf += bestP
        nConf++
      }
      prev = best
    }
    val text = sb.toString().trim()
    val mean = (conf / max(1, nConf)).toFloat()
    if (text.isEmpty() || mean < 0.5f) return null
    return text to mean
  }

  /** Bilinear sample, same layout as the input (0x00RRGGBB). Pixels outside the image repeat the border. */
  private fun bilinear(px: IntArray, W: Int, H: Int, x: Float, y: Float): Int {
    val xc = x.coerceIn(0f, W - 1f)
    val yc = y.coerceIn(0f, H - 1f)
    val x0 = xc.toInt(); val y0 = yc.toInt()
    val x1 = min(x0 + 1, W - 1); val y1 = min(y0 + 1, H - 1)
    val fx = xc - x0; val fy = yc - y0
    val a = px[y0 * W + x0]; val b = px[y0 * W + x1]; val c = px[y1 * W + x0]; val d = px[y1 * W + x1]
    var res = 0
    for (sh in intArrayOf(0, 8, 16)) {
      val top = (a shr sh and 255) * (1 - fx) + (b shr sh and 255) * fx
      val bot = (c shr sh and 255) * (1 - fx) + (d shr sh and 255) * fx
      val v = (top * (1 - fy) + bot * fy).roundToInt().coerceIn(0, 255)
      res = res or (v shl sh)
    }
    return res
  }

  private fun floatBuffer(n: Int): FloatBuffer =
      ByteBuffer.allocateDirect(4 * n).order(ByteOrder.nativeOrder()).asFloatBuffer()

  private fun run(s: OrtSession, fb: FloatBuffer, shape: LongArray): FloatArray =
      OnnxTensor.createTensor(env, fb, shape).use { t ->
        s.run(mapOf(s.inputNames.first() to t)).use { r ->
          val o = (r[0] as OnnxTensor).floatBuffer
          FloatArray(o.remaining()).also { o.get(it) }
        }
      }

  override fun close() {
    det.close()
    rec.close()
  }
}
