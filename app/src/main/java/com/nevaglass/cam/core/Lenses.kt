package com.nevaglass.cam.core

import kotlin.math.hypot
import kotlin.math.roundToInt

/** Satu kamera belakang fisik/logis yang dilihat CameraX, dengan panjang fokus setara 35 mm. */
data class LensCam(val id: String, val equivFocal: Float)

/** Kamera ultrawide terpisah beserta skala zoomnya terhadap kamera utama (mis. 0,5). */
/** [physical] = hanya ada sebagai kamera fisik di dalam kamera logis (dipilih lewat id fisik), bukan kamera belakang tersendiri. */
data class UltraWide(val cam: LensCam, val ratio: Float, val physical: Boolean = false)

/**
 * Pemilihan lensa ultrawide. Banyak HP menyembunyikan ultrawide di balik kamera logis (zoom < 1 langsung jalan),
 * tapi sebagian lain memperlihatkannya sebagai kamera belakang tersendiri; yang kedua ditangani di sini.
 */
object Lenses {
    private const val FULL_FRAME_DIAGONAL = 43.27f

    /** Panjang fokus setara 35 mm dari panjang fokus nyata dan ukuran sensor (mm). */
    fun equivalent(focalMm: Float, sensorW: Float, sensorH: Float): Float =
        focalMm * FULL_FRAME_DIAGONAL / hypot(sensorW, sensorH)

    /** Ultrawide = kamera dengan sudut jauh lebih lebar dari yang utama (≤ 75% panjang fokusnya). */
    fun pickUltra(main: LensCam, others: List<LensCam>): UltraWide? {
        val wide = others.filter { it.id != main.id && it.equivFocal > 0f && it.equivFocal <= main.equivFocal * 0.75f }
            .minByOrNull { it.equivFocal } ?: return null
        val ratio = ((wide.equivFocal / main.equivFocal) * 10f).roundToInt() / 10f
        return UltraWide(wide, ratio.coerceIn(0.3f, 0.9f))
    }

    /** Pindah ke ultrawide di bawah 1×, kembali ke utama di atas 1,03×; di antaranya tetap (tanpa bolak-balik). */
    fun shouldUseUltra(zoom: Float, currentlyUltra: Boolean): Boolean = when {
        zoom < 0.99f -> true
        zoom >= 1.03f -> false
        else -> currentlyUltra
    }

    /** Zoom yang dikirim ke kamera: tampilan 0,5× di ultrawide = zoom bawaan 1×. */
    fun nativeZoom(display: Float, ultra: UltraWide?, onUltra: Boolean): Float =
        if (ultra != null && onUltra) (display / ultra.ratio).coerceAtLeast(1f) else display
}
