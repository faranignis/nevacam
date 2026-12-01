package com.nevaglass.cam.core

/**
 * Filter warna ala iPhone. Setiap filter adalah matriks 4x5 (format android.graphics.ColorMatrix),
 * jadi preview kamera dan foto yang disimpan memakai angka yang persis sama.
 */
enum class Filter(val label: String, val saturation: Float, val contrast: Float, val warmth: Float) {
    ASLI("Asli", 1f, 1f, 0f),
    HANGAT("Hangat", 1.05f, 1.02f, 0.6f),
    DINGIN("Dingin", 1.02f, 1.02f, -0.6f),
    DRAMATIS("Dramatis", 0.88f, 1.28f, 0f),
    DRAMATIS_DINGIN("Dramatis Dingin", 0.85f, 1.28f, -0.5f),
    DRAMATIS_HANGAT("Dramatis Hangat", 0.9f, 1.28f, 0.5f);

    fun matrix(): FloatArray = ColorMath.matrix(saturation, contrast, warmth)
}

object ColorMath {
    private const val LR = 0.213f
    private const val LG = 0.715f
    private const val LB = 0.072f

    /** Urutan: saturasi, lalu kontras (pivot 128), lalu white balance hangat/dingin. */
    fun matrix(saturation: Float, contrast: Float, warmth: Float): FloatArray {
        val s = saturation
        val i = 1f - s
        val gain = floatArrayOf(1f + warmth * 0.14f, 1f + warmth * 0.02f, 1f - warmth * 0.14f)
        val offset = (1f - contrast) * 128f
        val sat = arrayOf(
            floatArrayOf(LR * i + s, LG * i, LB * i),
            floatArrayOf(LR * i, LG * i + s, LB * i),
            floatArrayOf(LR * i, LG * i, LB * i + s),
        )
        val m = FloatArray(20)
        for (r in 0..2) {
            for (c in 0..2) m[r * 5 + c] = sat[r][c] * contrast * gain[r]
            m[r * 5 + 4] = offset * gain[r]
        }
        m[18] = 1f
        return m
    }

    /** Terapkan matriks ke piksel ARGB, langsung di array (hemat memori untuk foto resolusi tinggi). */
    fun apply(px: IntArray, m: FloatArray, count: Int = px.size) {
        for (i in 0 until count) {
            val p = px[i]
            val r = (p shr 16) and 0xff
            val g = (p shr 8) and 0xff
            val b = p and 0xff
            val nr = clamp(m[0] * r + m[1] * g + m[2] * b + m[4])
            val ng = clamp(m[5] * r + m[6] * g + m[7] * b + m[9])
            val nb = clamp(m[10] * r + m[11] * g + m[12] * b + m[14])
            px[i] = (p and 0xff000000.toInt()) or (nr shl 16) or (ng shl 8) or nb
        }
    }

    fun clamp(v: Float): Int = if (v <= 0f) 0 else if (v >= 255f) 255 else (v + 0.5f).toInt()
}
