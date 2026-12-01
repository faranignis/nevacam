package com.nevaglass.cam.core

import kotlin.math.abs

/** Posisi label dock dalam satu garis mendatar. [widths] = lebar teks tiap label, [gap] = jarak antar label. */
class DockLayout(private val widths: FloatArray, gap: Float) {
    init { require(widths.isNotEmpty()) }

    /** Titik tengah tiap label; label pertama berada di 0. */
    val centers = FloatArray(widths.size).also {
        for (i in 1 until widths.size) it[i] = it[i - 1] + (widths[i - 1] + widths[i]) / 2f + gap
    }

    val first get() = centers.first()
    val last get() = centers.last()

    fun nearest(x: Float): Int = centers.indices.minByOrNull { abs(centers[it] - x) } ?: 0

    /** Lebar teks yang berubah mulus mengikuti posisi geser, dipakai untuk ukuran lensa. */
    fun widthAt(x: Float): Float {
        if (x <= first) return widths.first()
        if (x >= last) return widths.last()
        val i = centers.indexOfLast { it <= x }
        val t = (x - centers[i]) / (centers[i + 1] - centers[i])
        return widths[i] + (widths[i + 1] - widths[i]) * t
    }
}
