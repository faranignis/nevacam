package com.nevaglass.cam.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/** Satu garis pada roda zoom. */
data class ZoomTick(val zoom: Float, val major: Boolean)

/**
 * Matematika roda zoom. Zoom dihitung di ranah logaritma supaya 1×→2× terasa sama panjang dengan 2×→4×,
 * seperti roda lensa di kamera iPhone.
 */
object ZoomMath {
    /** Radian putar roda untuk setiap satu satuan ln(zoom). */
    const val RAD_PER_LN = 0.5f

    /** Titik lensa yang dikenali; yang melebihi batas perangkat dibuang. */
    fun stops(min: Float, max: Float): List<Float> = buildList {
        if (min < 0.95f) add(min)
        listOf(1f, 2f, 3f, 5f, 10f).forEach { if (it == 1f || it <= max + 0.01f) add(it) }
    }

    /** Sudut garis [target] terhadap posisi tengah roda saat zoom = [current]. */
    fun angle(target: Float, current: Float): Float = ln(target / current) * RAD_PER_LN

    /** Geser roda sebanyak [dxPx] piksel; geser ke kanan menurunkan zoom (nilai kecil masuk ke tengah). */
    fun scrub(zoom: Float, dxPx: Float, pxPerLn: Float, min: Float, max: Float): Float =
        (zoom * exp(-dxPx / pxPerLn)).coerceIn(min, max)

    /** Interpolasi geometris: kecepatan perbesaran terasa rata sepanjang peralihan. */
    fun interpolate(from: Float, to: Float, f: Float): Float = from * exp(ln(to / from) * f)

    /** Lama peralihan: jauh = lebih lama, tapi tetap terbatas. */
    fun glideMillis(from: Float, to: Float): Int =
        (260 + 300 * abs(ln(to / from)) / ln(2f)).roundToInt().coerceIn(260, 720)

    /** Menempel ke titik lensa terdekat bila sudah sangat dekat. */
    fun snap(zoom: Float, stops: List<Float>, tolerance: Float = 0.06f): Float =
        stops.minByOrNull { abs(ln(it / zoom)) }?.takeIf { abs(ln(it / zoom)) < tolerance } ?: zoom

    /** Garis roda: tiap 0,1× di bawah 1×, 0,5× sampai 5×, lalu tiap 1×. */
    fun ticks(min: Float, max: Float): List<ZoomTick> {
        val majors = setOf(0.5f, 1f, 2f, 3f, 5f, 10f)
        val out = ArrayList<ZoomTick>()
        var v = (min * 10).roundToInt() / 10f
        if (v < min - 0.001f) v += 0.1f
        while (v <= max + 0.001f) {
            val r = (v * 100).roundToInt() / 100f
            out += ZoomTick(r, majors.any { abs(it - r) < 0.001f })
            v += if (r < 1f - 0.001f) 0.1f else if (r < 5f - 0.001f) 0.5f else 1f
        }
        return out
    }
}
