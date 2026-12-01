package com.nevaglass.cam.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** Gambar ARGB sederhana, tanpa ketergantungan Android supaya bisa diuji di JVM. */
class Frame(val width: Int, val height: Int, val pixels: IntArray) {
    init { require(pixels.size == width * height) { "ukuran piksel tidak cocok" } }
}

private fun luma(p: Int) = (((p shr 16) and 0xff) * 54 + ((p shr 8) and 0xff) * 183 + (p and 0xff) * 19) shr 8

/**
 * Cari pergeseran global (dx, dy) sehingga other(x+dx, y+dy) paling cocok dengan base(x, y).
 * Pencarian bertahap kasar ke halus; cukup untuk getaran tangan antar jepretan.
 */
fun estimateShift(base: Frame, other: Frame, radius: Int = 48): Pair<Int, Int> {
    var bx = 0
    var by = 0
    var step = max(1, radius / 4)
    var span = radius
    val sample = max(1, min(base.width, base.height) / 160)
    fun cost(dx: Int, dy: Int): Double {
        var sum = 0L
        var diffMean = 0L
        var n = 0
        // Bandingkan setelah mengoreksi beda kecerahan rata-rata (frame HDR beda eksposur).
        var y = radius
        while (y < base.height - radius) {
            var x = radius
            while (x < base.width - radius) {
                diffMean += luma(other.pixels[(y + dy) * base.width + x + dx]) - luma(base.pixels[y * base.width + x])
                n++
                x += sample
            }
            y += sample
        }
        if (n == 0) return Double.MAX_VALUE
        val mean = diffMean / n
        y = radius
        while (y < base.height - radius) {
            var x = radius
            while (x < base.width - radius) {
                sum += abs(luma(other.pixels[(y + dy) * base.width + x + dx]) - luma(base.pixels[y * base.width + x]) - mean)
                x += sample
            }
            y += sample
        }
        return sum.toDouble() / n
    }
    while (true) {
        var best = cost(bx, by)
        var nx = bx
        var ny = by
        var dy = -span
        while (dy <= span) {
            var dx = -span
            while (dx <= span) {
                val cx = bx + dx
                val cy = by + dy
                if (abs(cx) <= radius && abs(cy) <= radius) {
                    val c = cost(cx, cy)
                    if (c < best) { best = c; nx = cx; ny = cy }
                }
                dx += step
            }
            dy += step
        }
        bx = nx
        by = ny
        if (step == 1) break
        span = step
        step = max(1, step / 3)
    }
    return bx to by
}

/**
 * Exposure fusion untuk HDR 3-shot: tiap piksel dibobot oleh seberapa "pas" eksposurnya.
 * Bobot dihitung dari versi blok 16x16 yang diinterpolasi, supaya transisi halus tanpa halo kasar.
 * Hasil ditulis ke frames[base].
 */
fun fuseExposures(frames: List<Frame>, base: Int = 0): Frame {
    require(frames.isNotEmpty())
    val w = frames[0].width
    val h = frames[0].height
    require(frames.all { it.width == w && it.height == h })
    val shifts = frames.mapIndexed { i, f -> if (i == base) 0 to 0 else estimateShift(frames[base], f, min(48, min(w, h) / 8)) }
    val block = 16
    val gw = (w + block - 1) / block + 1
    val gh = (h + block - 1) / block + 1
    val grids = frames.mapIndexed { i, f ->
        val (dx, dy) = shifts[i]
        FloatArray(gw * gh) { g ->
            val cx = (g % gw) * block
            val cy = (g / gw) * block
            var sum = 0
            var n = 0
            var y = cy - block / 2
            while (y < cy + block / 2) {
                var x = cx - block / 2
                while (x < cx + block / 2) {
                    val sx = (x + dx).coerceIn(0, w - 1)
                    val sy = (y + dy).coerceIn(0, h - 1)
                    sum += luma(f.pixels[sy * w + sx])
                    n++
                    x += 4
                }
                y += 4
            }
            val l = sum / (n * 255f)
            (exp(-((l - 0.5f) * (l - 0.5f)) / 0.08f) + 0.001f)
        }
    }
    val out = IntArray(w * h)
    val weight = FloatArray(frames.size)
    for (y in 0 until h) {
        val gy = y / block
        val fy = (y % block) / block.toFloat()
        for (x in 0 until w) {
            val gx = x / block
            val fx = (x % block) / block.toFloat()
            val a = gy * gw + gx
            var total = 0f
            for (i in frames.indices) {
                val g = grids[i]
                val top = g[a] + (g[a + 1] - g[a]) * fx
                val bot = g[a + gw] + (g[a + gw + 1] - g[a + gw]) * fx
                val (dx, dy) = shifts[i]
                val p = frames[i].pixels[(y + dy).coerceIn(0, h - 1) * w + (x + dx).coerceIn(0, w - 1)]
                // Faktor per-piksel ringan agar area terbakar/gelap total tidak ikut menyumbang.
                val l = luma(p) / 255f
                val local = 1f - (2f * l - 1f) * (2f * l - 1f) * 0.8f
                weight[i] = (top + (bot - top) * fy) * local
                total += weight[i]
            }
            var r = 0f
            var gr = 0f
            var b = 0f
            for (i in frames.indices) {
                val (dx, dy) = shifts[i]
                val p = frames[i].pixels[(y + dy).coerceIn(0, h - 1) * w + (x + dx).coerceIn(0, w - 1)]
                val k = weight[i] / total
                r += ((p shr 16) and 0xff) * k
                gr += ((p shr 8) and 0xff) * k
                b += (p and 0xff) * k
            }
            out[y * w + x] = (0xff shl 24) or (ColorMath.clamp(r) shl 16) or (ColorMath.clamp(gr) shl 8) or ColorMath.clamp(b)
        }
    }
    return Frame(w, h, out)
}

/**
 * Penumpukan frame untuk mode malam: rata-rata beberapa frame yang sudah disejajarkan.
 * Piksel yang berbeda jauh dari frame acuan (objek bergerak) diabaikan agar tidak berbayang.
 */
class NightStacker(private val base: Frame, private val ghostThreshold: Int = 40) {
    private val n = base.width * base.height
    private val r = ShortArray(n) { ((base.pixels[it] shr 16) and 0xff).toShort() }
    private val g = ShortArray(n) { ((base.pixels[it] shr 8) and 0xff).toShort() }
    private val b = ShortArray(n) { (base.pixels[it] and 0xff).toShort() }
    private val count = ByteArray(n) { 1 }

    fun add(f: Frame) {
        val w = base.width
        val h = base.height
        require(f.width == w && f.height == h)
        val (dx, dy) = estimateShift(base, f, min(48, min(w, h) / 8))
        for (y in 0 until h) {
            val sy = y + dy
            if (sy < 0 || sy >= h) continue
            for (x in 0 until w) {
                val sx = x + dx
                if (sx < 0 || sx >= w) continue
                val i = y * w + x
                val p = f.pixels[sy * w + sx]
                if (abs(luma(p) - luma(base.pixels[i])) > ghostThreshold) continue
                r[i] = (r[i] + ((p shr 16) and 0xff)).toShort()
                g[i] = (g[i] + ((p shr 8) and 0xff)).toShort()
                b[i] = (b[i] + (p and 0xff)).toShort()
                count[i]++
            }
        }
    }

    /** [lift] > 0 menaikkan bayangan (kurva halus, hitam dan putih tetap). */
    fun result(lift: Float = 0.25f): Frame {
        val curve = IntArray(256) {
            val v = it / 255f
            ColorMath.clamp((v + lift * v * (1f - v) * (1f - v) * 2f) * 255f)
        }
        val out = IntArray(n) {
            val c = count[it].toInt()
            (0xff shl 24) or (curve[(r[it] + c / 2) / c] shl 16) or (curve[(g[it] + c / 2) / c] shl 8) or curve[(b[it] + c / 2) / c]
        }
        return Frame(base.width, base.height, out)
    }
}
