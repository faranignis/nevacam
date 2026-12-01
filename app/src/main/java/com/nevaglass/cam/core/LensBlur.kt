package com.nevaglass.cam.core

import java.util.stream.IntStream
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Bokeh bergaya lensa: blur berbentuk cakram, sorot cahaya menjadi bulatan, tepi subjek bersih. */
object LensBlur {
    private const val SAMPLES = 128

    fun resize(mask: FloatArray, w: Int, h: Int, newW: Int, newH: Int): FloatArray = FloatArray(newW * newH) {
        val x = (((it % newW) + 0.5f) / newW * w - 0.5f).coerceIn(0f, w - 1f)
        val y = (((it / newW) + 0.5f) / newH * h - 0.5f).coerceIn(0f, h - 1f)
        val x0 = x.toInt()
        val y0 = y.toInt()
        val x1 = min(w - 1, x0 + 1)
        val y1 = min(h - 1, y0 + 1)
        val top = mask[y0 * w + x0] + (mask[y0 * w + x1] - mask[y0 * w + x0]) * (x - x0)
        val bottom = mask[y1 * w + x0] + (mask[y1 * w + x1] - mask[y1 * w + x0]) * (x - x0)
        top + (bottom - top) * (y - y0)
    }

    private fun boxMean(a: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val sum = DoubleArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var row = 0.0
            for (x in 0 until w) {
                row += a[y * w + x]
                sum[(y + 1) * (w + 1) + x + 1] = sum[y * (w + 1) + x + 1] + row
            }
        }
        return FloatArray(w * h) {
            val x = it % w
            val y = it / w
            val l = max(0, x - r)
            val t = max(0, y - r)
            val rr = min(w, x + r + 1)
            val b = min(h, y + r + 1)
            ((sum[b * (w + 1) + rr] - sum[t * (w + 1) + rr] - sum[b * (w + 1) + l] + sum[t * (w + 1) + l]) /
                ((rr - l) * (b - t))).toFloat()
        }
    }

    private fun dilate(mask: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val across = FloatArray(w * h) {
            val x = it % w
            var m = 0f
            for (i in max(0, x - r)..min(w - 1, x + r)) m = max(m, mask[it - x + i])
            m
        }
        return FloatArray(w * h) {
            val y = it / w
            var m = 0f
            for (i in max(0, y - r)..min(h - 1, y + r)) m = max(m, across[i * w + it % w])
            m
        }
    }

    /** Guided filter: tepi mask mengikuti tepi gambar (rambut, bahu). [mask] seukuran [guide]. */
    fun refine(mask: FloatArray, guide: Frame, radius: Int = max(2, max(guide.width, guide.height) / 80)): FloatArray {
        val w = guide.width
        val h = guide.height
        require(mask.size == w * h)
        val i = FloatArray(w * h) {
            val p = guide.pixels[it]
            (((p shr 16) and 0xff) * 54 + ((p shr 8) and 0xff) * 183 + (p and 0xff) * 19) / (256f * 255f)
        }
        val meanI = boxMean(i, w, h, radius)
        val meanP = boxMean(mask, w, h, radius)
        val corrIP = boxMean(FloatArray(w * h) { i[it] * mask[it] }, w, h, radius)
        val corrII = boxMean(FloatArray(w * h) { i[it] * i[it] }, w, h, radius)
        val a = FloatArray(w * h) { (corrIP[it] - meanI[it] * meanP[it]) / (corrII[it] - meanI[it] * meanI[it] + 0.002f) }
        val b = FloatArray(w * h) { meanP[it] - a[it] * meanI[it] }
        val meanA = boxMean(a, w, h, radius)
        val meanB = boxMean(b, w, h, radius)
        return FloatArray(w * h) { Bokeh.smooth(0.12f, 0.88f, meanA[it] * i[it] + meanB[it]) }
    }

    /**
     * [mask] 1 = subjek. Sampel dari subjek hampir tidak dihitung sehingga warnanya tidak
     * membentuk halo di latar. [floorFrom] (0..1): di bawah garis ini blur melemah bertahap,
     * meniru lantai yang sejajar dengan subjek; 1 = tidak dipakai.
     */
    fun blur(src: Frame, mask: FloatArray, radius: Float, floorFrom: Float = 1f): Frame {
        val w = src.width
        val h = src.height
        require(mask.size == w * h)
        val soft = src.pixels.copyOf()
        // Haluskan dulu sebesar jarak antar sampel supaya bulatan cahaya tidak berbintik.
        val pre = max(1, (radius / 12f).roundToInt())
        Bokeh.blur(soft, w, h, pre, 1)
        // Subjek dilebarkan sejauh itu pula agar warnanya yang merembes tidak ikut disampel.
        val keepOut = dilate(mask, w, h, pre)
        // Spiral Vogel: titik tersebar merata di dalam cakram.
        val ox = FloatArray(SAMPLES) { (sqrt((it + 0.5f) / SAMPLES) * cos(it * 2.39996f)) }
        val oy = FloatArray(SAMPLES) { (sqrt((it + 0.5f) / SAMPLES) * sin(it * 2.39996f)) }
        val out = IntArray(w * h)
        IntStream.range(0, h).parallel().forEach { y ->
            val v = (y + 0.5f) / h
            val depth = if (v <= floorFrom || floorFrom >= 1f) 1f else 1f - 0.5f * (v - floorFrom) / (1f - floorFrom)
            val rad = radius * depth
            for (x in 0 until w) {
                val c = y * w + x
                if (mask[c] >= 0.996f) { out[c] = src.pixels[c]; continue }
                var r = 0f
                var g = 0f
                var b = 0f
                var total = 0f
                for (s in 0 until SAMPLES) {
                    val sx = (x + (ox[s] * rad).toInt()).coerceIn(0, w - 1)
                    val sy = (y + (oy[s] * rad).toInt()).coerceIn(0, h - 1)
                    val at = sy * w + sx
                    val p = soft[at]
                    val pr = ((p shr 16) and 0xff) / 255f
                    val pg = ((p shr 8) and 0xff) / 255f
                    val pb = (p and 0xff) / 255f
                    val peak = max(pr, max(pg, pb))
                    val p2 = peak * peak
                    // Titik terang diberi bobot besar agar tetap berbentuk bulatan cahaya.
                    val k = (1f - keepOut[at] + 0.002f) * (1f + 9f * p2 * p2 * p2)
                    // Rata-rata di ruang mendekati linear (kuadrat).
                    r += pr * pr * k
                    g += pg * pg * k
                    b += pb * pb * k
                    total += k
                }
                out[c] = (0xff shl 24) or (ColorMath.clamp(sqrt(r / total) * 255f) shl 16) or
                    (ColorMath.clamp(sqrt(g / total) * 255f) shl 8) or ColorMath.clamp(sqrt(b / total) * 255f)
            }
        }
        return Frame(w, h, out)
    }
}
