package com.nevaglass.cam.core

import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

object Aperture {
    const val MIN = 1.4f
    const val MAX = 16f

    /** 1.0 pada f/1.4 (blur maksimal) turun ke 0.0 pada f/16, mengikuti skala f-stop (logaritmik). */
    fun strength(f: Float): Float =
        (1f - (ln(f.coerceIn(MIN, MAX) / MIN) / ln(MAX / MIN))).coerceIn(0f, 1f)

    /** Posisi slider 0..1 ke f-number dan sebaliknya. */
    fun fromSlider(t: Float): Float = (MIN * Math.pow((MAX / MIN).toDouble(), t.coerceIn(0f, 1f).toDouble())).toFloat()
    fun toSlider(f: Float): Float = 1f - strength(f)
    fun label(f: Float): String = "f/" + ((f * 10).roundToInt() / 10f)
}

object Bokeh {
    /** Box blur separabel (3 lintasan kira-kira Gaussian), in-place. */
    fun blur(px: IntArray, w: Int, h: Int, radius: Int, passes: Int = 3) {
        if (radius < 1) return
        val tmp = IntArray(max(w, h))
        repeat(passes) {
            for (y in 0 until h) line(px, y * w, 1, w, radius, tmp)
            for (x in 0 until w) line(px, x, w, h, radius, tmp)
        }
    }

    private fun line(px: IntArray, start: Int, stride: Int, len: Int, radius: Int, tmp: IntArray) {
        for (i in 0 until len) tmp[i] = px[start + i * stride]
        var r = 0
        var g = 0
        var b = 0
        val div = radius * 2 + 1
        for (i in -radius..radius) {
            val p = tmp[i.coerceIn(0, len - 1)]
            r += (p shr 16) and 0xff; g += (p shr 8) and 0xff; b += p and 0xff
        }
        for (i in 0 until len) {
            px[start + i * stride] = (0xff shl 24) or ((r / div) shl 16) or ((g / div) shl 8) or (b / div)
            val add = tmp[min(len - 1, i + radius + 1)]
            val sub = tmp[max(0, i - radius)]
            r += ((add shr 16) and 0xff) - ((sub shr 16) and 0xff)
            g += ((add shr 8) and 0xff) - ((sub shr 8) and 0xff)
            b += (add and 0xff) - (sub and 0xff)
        }
    }

    /** Mask elips lembut: 1 = tajam, 0 = blur. Dipakai mode Lite atau saat AI tidak menemukan subjek. */
    fun ellipseMask(w: Int, h: Int, cx: Float, cy: Float, rx: Float, ry: Float): FloatArray =
        FloatArray(w * h) {
            val dx = ((it % w) / w.toFloat() - cx) / rx
            val dy = ((it / w) / h.toFloat() - cy) / ry
            1f - smooth(0.75f, 1.35f, sqrt(dx * dx + dy * dy))
        }

    fun smooth(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /**
     * Gabungkan baris-baris foto tajam dengan versi blur beresolusi kecil memakai mask beresolusi kecil.
     * [row] adalah baris y0 sampai y0+rows dari foto penuh (lebar [w], tinggi [h]).
     */
    fun compositeRows(
        row: IntArray, w: Int, h: Int, y0: Int, rows: Int,
        blurred: Frame, mask: FloatArray, maskW: Int, maskH: Int,
    ) {
        for (j in 0 until rows) {
            val v = (y0 + j + 0.5f) / h
            for (x in 0 until w) {
                val u = (x + 0.5f) / w
                val m = bilinear(mask, maskW, maskH, u, v)
                if (m >= 0.996f) continue
                val i = j * w + x
                val s = row[i]
                val q = sample(blurred, u, v)
                val k = 1f - m
                val r = ((s shr 16) and 0xff) * m + ((q shr 16) and 0xff) * k
                val g = ((s shr 8) and 0xff) * m + ((q shr 8) and 0xff) * k
                val b = (s and 0xff) * m + (q and 0xff) * k
                row[i] = (0xff shl 24) or (ColorMath.clamp(r) shl 16) or (ColorMath.clamp(g) shl 8) or ColorMath.clamp(b)
            }
        }
    }

    private fun bilinear(a: FloatArray, w: Int, h: Int, u: Float, v: Float): Float {
        val x = (u * w - 0.5f).coerceIn(0f, w - 1f)
        val y = (v * h - 0.5f).coerceIn(0f, h - 1f)
        val x0 = x.toInt()
        val y0 = y.toInt()
        val x1 = min(w - 1, x0 + 1)
        val y1 = min(h - 1, y0 + 1)
        val fx = x - x0
        val top = a[y0 * w + x0] * (1 - fx) + a[y0 * w + x1] * fx
        val bot = a[y1 * w + x0] * (1 - fx) + a[y1 * w + x1] * fx
        return top + (bot - top) * (y - y0)
    }

    private fun sample(f: Frame, u: Float, v: Float): Int {
        val x = (u * f.width - 0.5f).coerceIn(0f, f.width - 1f)
        val y = (v * f.height - 0.5f).coerceIn(0f, f.height - 1f)
        val x0 = x.toInt()
        val y0 = y.toInt()
        val x1 = min(f.width - 1, x0 + 1)
        val y1 = min(f.height - 1, y0 + 1)
        val fx = x - x0
        val fy = y - y0
        fun ch(shift: Int): Int {
            val top = ((f.pixels[y0 * f.width + x0] shr shift) and 0xff) * (1 - fx) + ((f.pixels[y0 * f.width + x1] shr shift) and 0xff) * fx
            val bot = ((f.pixels[y1 * f.width + x0] shr shift) and 0xff) * (1 - fx) + ((f.pixels[y1 * f.width + x1] shr shift) and 0xff) * fx
            return ColorMath.clamp(top + (bot - top) * fy)
        }
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
