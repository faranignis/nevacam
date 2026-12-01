package com.nevaglass.cam.core

import kotlin.math.roundToInt

/** Rasio foto. [value] = tinggi/lebar pada orientasi potret; null = ikut layar (Full). */
enum class Aspect(val label: String, val value: Float?) {
    R4_3("4:3", 4f / 3f), R16_9("16:9", 16f / 9f), R1_1("1:1", 1f), FULL("Full", null)
}

data class CropRect(val left: Int, val top: Int, val width: Int, val height: Int)

object Geometry {
    /**
     * Potong tengah gambar [w]x[h] ke rasio sisi panjang/sisi pendek yang diminta.
     * Rasio mengikuti orientasi gambar, jadi foto landscape tetap landscape.
     */
    fun centerCrop(w: Int, h: Int, aspect: Aspect, screenRatio: Float): CropRect {
        val v = aspect.value ?: screenRatio
        val target = if (h >= w) v else 1f / v // tinggi / lebar
        val current = h.toFloat() / w
        return if (current > target) {
            val nh = (w * target).roundToInt().coerceIn(1, h)
            CropRect(0, (h - nh) / 2, w, nh)
        } else {
            val nw = (h / target).roundToInt().coerceIn(1, w)
            CropRect((w - nw) / 2, 0, nw, h)
        }
    }
}
