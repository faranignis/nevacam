package com.nevaglass.cam.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pengurangan noise dari satu frame, dikerjakan di latar belakang sehingga shutter tidak menunggu.
 * Warna diratakan lebih kuat daripada terang-gelap, dan tepi dijaga lewat bobot perbedaan luma.
 */
object Denoise {
    /** Baris tetangga yang dibutuhkan di atas dan bawah. */
    const val MARGIN = 2

    fun strength(mode: NoiseMode, iso: Int, flashFired: Boolean): Float {
        if (mode == NoiseMode.OFF) return 0f
        val auto = if (iso < 200 || flashFired) 0f else min(1f, 0.35f + (iso - 200) / 1400f * 0.65f)
        return if (mode == NoiseMode.MAX) max(0.7f, auto) else auto
    }

    /** Olah baris [first] sampai first+rows dari [src] (lebar [w], tinggi [h]) ke awal [out]. */
    fun rows(src: IntArray, w: Int, h: Int, first: Int, rows: Int, out: IntArray, strength: Float) {
        val n = w * h
        val luma = IntArray(n)
        for (i in 0 until n) {
            val p = src[i]
            luma[i] = (((p shr 16) and 0xff) * 54 + ((p shr 8) and 0xff) * 183 + (p and 0xff) * 19) shr 8
        }
        val lumaRange = 4 + (strength * 14).toInt()
        val chromaRange = 14 + (strength * 30).toInt()
        val mix = (strength * 256).toInt().coerceIn(0, 256)
        for (j in 0 until rows) {
            val y = first + j
            for (x in 0 until w) {
                val c = y * w + x
                val l = luma[c]
                var ls = 0
                var lw = 0
                var rs = 0
                var bs = 0
                var cw = 0
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        val near = (y + dy).coerceIn(0, h - 1) * w + (x + dx).coerceIn(0, w - 1)
                        val k = lumaRange - abs(luma[near] - l)
                        if (k > 0) { ls += luma[near] * k; lw += k }
                        // Warna diambil dari radius dua kali lebih lebar.
                        val far = (y + dy * 2).coerceIn(0, h - 1) * w + (x + dx * 2).coerceIn(0, w - 1)
                        val q = chromaRange - abs(luma[far] - l)
                        if (q > 0) {
                            val p = src[far]
                            rs += (((p shr 16) and 0xff) - luma[far]) * q
                            bs += ((p and 0xff) - luma[far]) * q
                            cw += q
                        }
                    }
                }
                val p = src[c]
                val dr = ((p shr 16) and 0xff) - l
                val db = (p and 0xff) - l
                val ny = l + (((ls / lw) - l) * mix shr 8)
                val ndr = dr + ((rs / cw - dr) * mix shr 8)
                val ndb = db + ((bs / cw - db) * mix shr 8)
                // Selisih hijau dihitung ulang agar luma tetap konsisten.
                val dg = ((p shr 8) and 0xff) - l
                val ndg = dg - (54 * (ndr - dr) + 19 * (ndb - db)) / 183
                out[j * w + x] = (p and 0xff000000.toInt()) or ((ny + ndr).coerceIn(0, 255) shl 16) or
                    ((ny + ndg).coerceIn(0, 255) shl 8) or (ny + ndb).coerceIn(0, 255)
            }
        }
    }
}

/**
 * HDR instan: pemetaan tone lokal dari satu frame. Bayangan diangkat dan area terang diredam
 * berdasarkan kecerahan sekitarnya. Tidak memulihkan detail yang sudah putih total.
 */
class LocalTone(small: Frame) {
    private val w = small.width
    private val h = small.height
    private val gain: FloatArray

    init {
        val blurred = small.pixels.copyOf()
        Bokeh.blur(blurred, w, h, max(1, min(w, h) / 12))
        gain = FloatArray(w * h) {
            val p = blurred[it]
            val l = (((p shr 16) and 0xff) * 54 + ((p shr 8) and 0xff) * 183 + (p and 0xff) * 19) / (256f * 255f)
            when {
                l < 0.45f -> 1f + 0.75f * (1f - l / 0.45f)
                l > 0.6f -> 1f - 0.18f * ((l - 0.6f) / 0.4f)
                else -> 1f
            }
        }
    }

    /** Terapkan pada potongan baris mulai [y0] dari foto berukuran [fullW]x[fullH]. */
    fun apply(px: IntArray, fullW: Int, fullH: Int, y0: Int, rows: Int) {
        for (j in 0 until rows) {
            val gy = ((y0 + j + 0.5f) / fullH * h - 0.5f).coerceIn(0f, h - 1f)
            val a = gy.toInt()
            val b = min(h - 1, a + 1)
            for (x in 0 until fullW) {
                val gx = ((x + 0.5f) / fullW * w - 0.5f).coerceIn(0f, w - 1f)
                val c = gx.toInt()
                val d = min(w - 1, c + 1)
                val top = gain[a * w + c] + (gain[a * w + d] - gain[a * w + c]) * (gx - c)
                val bottom = gain[b * w + c] + (gain[b * w + d] - gain[b * w + c]) * (gx - c)
                val g = top + (bottom - top) * (gy - a)
                val i = j * fullW + x
                val p = px[i]
                fun tone(v: Int): Int {
                    val t = v / 255f
                    // Angkat: hitam dan putih tetap. Redam: kalikan.
                    val o = if (g >= 1f) t * g / (1f + (g - 1f) * t) else t * g
                    return ColorMath.clamp(o * 255f)
                }
                px[i] = (p and 0xff000000.toInt()) or (tone((p shr 16) and 0xff) shl 16) or
                    (tone((p shr 8) and 0xff) shl 8) or tone(p and 0xff)
            }
        }
    }
}
