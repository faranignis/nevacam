package com.nevaglass.cam.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Data lensa iPhone 13 yang ditulis ke EXIF. */
data class Lens(val model: String, val fNumber: String, val focalLength: String, val equiv35mm: Int, val digitalZoom: Float)

object IPhone13 {
    /** [zoom] relatif ke lensa utama; di bawah 1 berarti lensa ultrawide. */
    fun lens(front: Boolean, zoom: Float): Lens = when {
        front -> Lens("iPhone 13 front camera 2.71mm f/2.2", "2.2", "271/100", scaled(23, max(zoom, 1f)), max(zoom, 1f))
        zoom < 0.99f -> (zoom / 0.5f).coerceAtLeast(1f).let {
            Lens("iPhone 13 back dual wide camera 1.54mm f/2.4", "2.4", "154/100", scaled(13, it), it)
        }
        else -> max(zoom, 1f).let {
            Lens("iPhone 13 back dual wide camera 5.1mm f/1.6", "1.6", "51/10", scaled(26, it), it)
        }
    }

    private fun scaled(mm: Int, zoom: Float) = (mm * zoom).roundToInt()
}

/**
 * Pendekatan "look" iPhone 13: netral-hangat, shadow sedikit terangkat, highlight di-roll-off lembut,
 * saturasi sedang dengan vibrance. Hanya aproksimasi warna dan tone, bukan pengolahan Apple.
 */
object IPhoneLook {
    private const val WARM = 0.022f
    private const val SAT_BASE = 1.03f
    private const val SAT_VIBRANCE = 0.08f
    private const val CONTRAST = 1.06f
    private const val LIFT = 0.018f
    private const val ROLL_START = 0.82f
    private const val ROLL_SLOPE = 0.82f

    private val lut = IntArray(256) {
        var y = (0.5f + (it / 255f - 0.5f) * CONTRAST).coerceIn(0f, 1f)
        if (y > ROLL_START) y = ROLL_START + (y - ROLL_START) * ROLL_SLOPE
        ColorMath.clamp((LIFT + (1f - LIFT) * y) * 255f)
    }

    fun apply(px: IntArray, count: Int = px.size) {
        for (i in 0 until count) {
            val p = px[i]
            var r = ((p shr 16) and 0xff) * (1f + WARM)
            var g = ((p shr 8) and 0xff).toFloat()
            var b = (p and 0xff) * (1f - WARM)
            val mx = max(r, max(g, b))
            val chroma = if (mx > 0f) (mx - min(r, min(g, b))) / mx else 0f
            val s = SAT_BASE + SAT_VIBRANCE * (1f - chroma)
            val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
            r = l + (r - l) * s
            g = l + (g - l) * s
            b = l + (b - l) * s
            px[i] = (p and 0xff000000.toInt()) or (lut[ColorMath.clamp(r)] shl 16) or
                (lut[ColorMath.clamp(g)] shl 8) or lut[ColorMath.clamp(b)]
        }
    }

    /** Versi matriks (format 4x5, offset 0..255) untuk klip video. */
    fun videoMatrix(): FloatArray {
        val m = ColorMath.matrix(1.08f, 1.05f, 0f)
        for (c in 0..4) {
            m[c] *= 1f + WARM
            m[10 + c] *= 1f - WARM
        }
        return m
    }
}

/** Ubah matriks warna 4x5 (android) menjadi 4x4 column-major untuk OpenGL; offset ada di kolom alpha. */
fun toGlMatrix(m: FloatArray): FloatArray {
    val out = FloatArray(16)
    for (r in 0..2) {
        for (c in 0..2) out[c * 4 + r] = m[r * 5 + c]
        out[12 + r] = m[r * 5 + 4] / 255f
    }
    out[15] = 1f
    return out
}
