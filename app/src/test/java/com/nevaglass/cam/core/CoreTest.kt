package com.nevaglass.cam.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Random
import kotlin.math.abs

class CoreTest {
    private fun gray(v: Int) = (0xff shl 24) or (v shl 16) or (v shl 8) or v
    private fun red(p: Int) = (p shr 16) and 0xff
    private fun blue(p: Int) = p and 0xff

    /** Tekstur blok acak yang halus, bisa digeser dan diubah eksposurnya. */
    private fun scene(w: Int, h: Int, dx: Int = 0, dy: Int = 0, gain: Float = 1f): Frame {
        val rnd = Random(7)
        val cells = IntArray(64 * 64) { 40 + rnd.nextInt(170) }
        return Frame(w, h, IntArray(w * h) {
            val x = (it % w) - dx
            val y = (it / w) - dy
            gray((cells[(Math.floorMod(y / 9, 64)) * 64 + Math.floorMod(x / 9, 64)] * gain).toInt().coerceIn(0, 255))
        })
    }

    @Test fun filterAsliTidakMengubahWarna() {
        val px = intArrayOf(gray(0), gray(128), gray(255), 0xff3366cc.toInt())
        val copy = px.copyOf()
        ColorMath.apply(px, Filter.ASLI.matrix())
        assertArrayEquals(copy, px)
    }

    @Test fun hangatDanDinginBerlawananArah() {
        val warm = intArrayOf(gray(128)).also { ColorMath.apply(it, Filter.HANGAT.matrix()) }[0]
        val cool = intArrayOf(gray(128)).also { ColorMath.apply(it, Filter.DINGIN.matrix()) }[0]
        assertTrue(red(warm) > blue(warm))
        assertTrue(blue(cool) > red(cool))
    }

    @Test fun dramatisMenaikkanKontras() {
        val px = intArrayOf(gray(64), gray(192))
        ColorMath.apply(px, Filter.DRAMATIS.matrix())
        assertTrue(red(px[1]) - red(px[0]) > 128)
    }

    @Test fun pergeseranTerdeteksi() {
        assertEquals(11 to -7, estimateShift(scene(320, 240), scene(320, 240, 11, -7), 30))
        assertEquals(-5 to 9, estimateShift(scene(320, 240), scene(320, 240, -5, 9, 0.5f), 30))
    }

    @Test fun hdrMemulihkanHighlightDanShadow() {
        val w = 128
        val h = 64
        // Kiri gelap, kanan sangat terang.
        fun shot(gain: Float) = Frame(w, h, IntArray(w * h) {
            gray(((if (it % w < w / 2) 20 else 230) * gain).toInt().coerceIn(0, 255))
        })
        val out = fuseExposures(listOf(shot(1f), shot(0.4f), shot(3f)))
        assertTrue("shadow naik", red(out.pixels[32 * w + 10]) > 30)
        assertTrue("highlight turun", red(out.pixels[32 * w + 118]) < 225)
    }

    @Test fun nightMengurangiNoise() {
        val rnd = Random(3)
        val clean = scene(160, 120)
        fun noisy() = Frame(160, 120, IntArray(160 * 120) {
            gray((red(clean.pixels[it]) + (rnd.nextGaussian() * 8).toInt()).coerceIn(0, 255))
        })
        fun error(f: Frame) = f.pixels.indices.sumOf { abs(red(f.pixels[it]) - red(clean.pixels[it])) }
        val first = noisy()
        val stack = NightStacker(first)
        repeat(5) { stack.add(noisy()) }
        assertTrue(error(stack.result(lift = 0f)) < error(first) * 0.6)
    }

    @Test fun apertureRentangDanKebalikan() {
        assertEquals(1f, Aperture.strength(1.4f), 1e-4f)
        assertEquals(0f, Aperture.strength(16f), 1e-4f)
        assertEquals(2.8f, Aperture.fromSlider(Aperture.toSlider(2.8f)), 1e-3f)
        assertEquals("f/1.8", Aperture.label(1.8f))
    }

    @Test fun bokehMenjagaSubjekDanMemburamkanLatar() {
        val w = 100
        val h = 100
        val sharp = IntArray(w * h) { gray(if ((it % w) % 2 == 0) 0 else 255) }
        val blurred = Frame(w, h, sharp.copyOf().also { Bokeh.blur(it, w, h, 4) })
        val mask = Bokeh.ellipseMask(w, h, 0.5f, 0.5f, 0.2f, 0.2f)
        val out = sharp.copyOf()
        Bokeh.compositeRows(out, w, h, 0, h, blurred, mask, w, h)
        assertEquals(sharp[50 * w + 50], out[50 * w + 50])
        assertTrue(abs(red(out[5 * w + 5]) - 128) < 40)
    }

    @Test fun motionPhotoMenyisipkanXmpDanVideo() {
        val exif = byteArrayOf(-1, -31, 0, 8, 'E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0, 0)
        val body = byteArrayOf(-1, -37, 0, 4, 1, 2, -1, -39)
        val jpeg = byteArrayOf(-1, -40) + exif + body
        val video = byteArrayOf(9, 8, 7, 6, 5)
        val out = ByteArrayOutputStream()
        MotionPhoto.write(out, jpeg, video.size.toLong(), 1_500_000) { it.write(video) }
        val bytes = out.toByteArray()
        assertEquals(12, MotionPhoto.insertionPoint(jpeg))
        assertArrayEquals(video, bytes.copyOfRange(bytes.size - video.size, bytes.size))
        val len = ((bytes[14].toInt() and 0xff) shl 8) or (bytes[15].toInt() and 0xff)
        assertArrayEquals(body, bytes.copyOfRange(14 + len, bytes.size - video.size))
        assertTrue(String(bytes).contains("Item:Length=\"5\""))
    }

    @Test fun cropMengikutiOrientasi() {
        assertEquals(CropRect(0, 500, 3000, 3000), Geometry.centerCrop(3000, 4000, Aspect.R1_1, 2f))
        assertEquals(CropRect(375, 0, 2250, 4000), Geometry.centerCrop(3000, 4000, Aspect.R16_9, 2f))
        assertEquals(CropRect(0, 375, 4000, 2250), Geometry.centerCrop(4000, 3000, Aspect.R16_9, 2f))
        assertEquals(CropRect(0, 0, 3000, 4000), Geometry.centerCrop(3000, 4000, Aspect.R4_3, 2f))
    }

    @Test fun iphoneLensFollowsCameraAndZoom() {
        assertEquals(26, IPhone13.lens(false, 1f).equiv35mm)
        assertEquals(52, IPhone13.lens(false, 2f).equiv35mm)
        assertEquals("2.4", IPhone13.lens(false, 0.6f).fNumber)
        assertEquals(23, IPhone13.lens(true, 1f).equiv35mm)
    }

    @Test fun iphoneLookLiftsShadowsRollsOffHighlightsAndKeepsAlpha() {
        val px = intArrayOf(0xff000000.toInt(), 0xffffffff.toInt())
        IPhoneLook.apply(px)
        assertTrue((px[0] and 0xff) > 0)
        assertTrue((px[1] and 0xff) < 255)
        assertEquals(0xff, px[1] ushr 24)
    }

    @Test fun glMatrixKeepsIdentityAndOffset() {
        val m = floatArrayOf(1f, 0f, 0f, 0f, 51f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
        val g = toGlMatrix(m)
        assertEquals(1f, g[0], 0f)
        assertEquals(0.2f, g[12], 1e-6f)
        assertEquals(1f, g[15], 0f)
    }

    @Test fun stabilizerAutoMemilihSatuDanFotoMemakaiOis() {
        val both = Stabilizers.resolve(Stabilizer.AUTO, true, intArrayOf(0, 1, 2), intArrayOf(0, 1))
        assertEquals(Stabilization(2, false, "EIS"), both)
        assertEquals(Stabilization(null, true, "OIS"), Stabilizers.resolve(Stabilizer.AUTO, true, intArrayOf(0), intArrayOf(0, 1)))
        assertEquals(Stabilization(0, true, "OIS"), Stabilizers.resolve(Stabilizer.OFF, false, intArrayOf(0, 1), intArrayOf(0, 1)))
        assertEquals(Stabilization(0, false, "Mati"), Stabilizers.resolve(Stabilizer.OFF, true, intArrayOf(0, 1), intArrayOf(0, 1)))
        assertTrue(Stabilizers.choices(intArrayOf(0), intArrayOf(0)).isEmpty())
    }

    @Test fun jumlahFrameMengikutiIso() {
        assertEquals(1, NoiseMode.AUTO.frames(100, false))
        assertEquals(4, NoiseMode.AUTO.frames(800, false))
        assertEquals(6, NoiseMode.AUTO.frames(3200, false))
        assertEquals(1, NoiseMode.MAX.frames(3200, true))
        assertEquals(1, NoiseMode.OFF.frames(3200, false))
    }

    @Test fun dockMengikutiLebarLabel() {
        val d = DockLayout(floatArrayOf(100f, 60f, 80f), 20f)
        assertArrayEquals(floatArrayOf(0f, 100f, 190f), d.centers, 1e-4f)
        assertEquals(0, d.nearest(-500f))
        assertEquals(1, d.nearest(120f))
        assertEquals(2, d.nearest(900f))
        assertEquals(80f, d.widthAt(50f), 1e-4f)
        assertEquals(80f, d.widthAt(999f), 1e-4f)
    }

    @Test fun denoiseMeratakanBintikTapiMenjagaTepi() {
        val w = 16
        val h = 8
        fun gray(v: Int) = (0xff shl 24) or (v shl 16) or (v shl 8) or v
        val src = IntArray(w * h) { gray((if (it % w < 8) 60 else 200) + if ((it % w + it / w) % 2 == 0) 4 else -4) }
        val out = IntArray(w * h)
        Denoise.rows(src, w, h, 0, h, out, 1f)
        assertTrue(abs((out[3 * w + 3] and 0xff) - 60) < 3)
        assertTrue((out[3 * w + 7] and 0xff) < 75)
        assertTrue((out[3 * w + 8] and 0xff) > 185)
    }

    @Test fun kekuatanDenoiseMengikutiIso() {
        assertEquals(0f, Denoise.strength(NoiseMode.AUTO, 100, false), 0f)
        assertEquals(1f, Denoise.strength(NoiseMode.AUTO, 3200, false), 1e-4f)
        assertEquals(0f, Denoise.strength(NoiseMode.OFF, 3200, false), 0f)
        assertTrue(Denoise.strength(NoiseMode.MAX, 100, false) >= 0.7f)
    }

    @Test fun hdrInstanMengangkatGelapDanMeredamTerang() {
        fun run(v: Int): Int {
            val p = (0xff shl 24) or (v shl 16) or (v shl 8) or v
            val tone = LocalTone(Frame(8, 8, IntArray(64) { p }))
            val px = IntArray(64) { p }
            tone.apply(px, 8, 8, 0, 8)
            return px[27] and 0xff
        }
        assertTrue(run(40) > 52)
        assertTrue(run(240) < 225)
        assertEquals(0, run(0))
        assertEquals(135, run(135))
    }

    @Test fun lensBlurTidakMerembeskanWarnaSubjek() {
        val w = 40
        val h = 40
        val subject = { i: Int -> i % w in 10..29 && i / w in 10..29 }
        val src = Frame(w, h, IntArray(w * h) { if (subject(it)) 0xffff0000.toInt() else 0xff0000ff.toInt() })
        val mask = FloatArray(w * h) { if (subject(it)) 1f else 0f }
        val out = LensBlur.blur(src, mask, 8f)
        assertEquals(src.pixels[20 * w + 20], out.pixels[20 * w + 20])
        assertTrue(((out.pixels[20 * w + 7] shr 16) and 0xff) < 20)
    }

    @Test fun roda_zoomGeserKananMenurunkanZoom() {
        assertTrue(ZoomMath.scrub(2f, 50f, 150f, 0.5f, 10f) < 2f)
        assertTrue(ZoomMath.scrub(2f, -50f, 150f, 0.5f, 10f) > 2f)
        assertEquals(10f, ZoomMath.scrub(9f, -9999f, 150f, 0.5f, 10f), 1e-4f)
    }

    @Test fun roda_sudutNolDiZoomSaatIni() {
        assertEquals(0f, ZoomMath.angle(2.4f, 2.4f), 1e-6f)
        assertTrue(ZoomMath.angle(5f, 2f) > 0f && ZoomMath.angle(1f, 2f) < 0f)
    }

    @Test fun roda_interpolasiGeometris() {
        assertEquals(1f, ZoomMath.interpolate(1f, 4f, 0f), 1e-5f)
        assertEquals(4f, ZoomMath.interpolate(1f, 4f, 1f), 1e-4f)
        assertEquals(2f, ZoomMath.interpolate(1f, 4f, 0.5f), 1e-4f)
    }

    @Test fun roda_lamaMeluncurTerbatas() {
        assertEquals(260, ZoomMath.glideMillis(1f, 1.001f))
        assertEquals(720, ZoomMath.glideMillis(0.5f, 10f))
    }

    @Test fun roda_garisMemuatTitikLensa() {
        val t = ZoomMath.ticks(0.5f, 5f)
        listOf(0.5f, 1f, 2f, 3f, 5f).forEach { s -> assertTrue("hilang $s", t.any { abs(it.zoom - s) < 1e-3f && it.major }) }
        assertEquals(0.5f, t.first().zoom, 1e-3f)
        assertTrue(t.last().zoom <= 5.001f)
    }

    @Test fun roda_menempelKeLensa() {
        val stops = listOf(0.5f, 1f, 2f)
        assertEquals(2f, ZoomMath.snap(2.05f, stops), 1e-6f)
        assertEquals(1.5f, ZoomMath.snap(1.5f, stops), 1e-6f)
    }

    @Test fun versi_membandingkanBenar() {
        assertTrue(Versions.isNewer("v0.8.1", "0.8.0"))
        assertTrue(Versions.isNewer("1.0", "0.9.9"))
        assertTrue(!Versions.isNewer("v0.8.0", "0.8.0"))
        assertTrue(!Versions.isNewer("v0.2.10", "0.8.0"))
        assertTrue(!Versions.isNewer("abc", "0.8.0"))
        assertTrue(Versions.isNewer("v0.10.0", "0.9.0"))
    }

    @Test fun lensa_ultrawideDipilihDanDihitungRasionya() {
        val main = LensCam("0", Lenses.equivalent(5.6f, 9.6f, 7.2f))
        val uw = LensCam("2", Lenses.equivalent(2.2f, 6.4f, 4.8f))
        val tele = LensCam("3", 70f)
        val u = Lenses.pickUltra(main, listOf(main, tele, uw))!!
        assertEquals("2", u.cam.id)
        assertTrue(u.ratio in 0.4f..0.7f)
        assertEquals(null, Lenses.pickUltra(main, listOf(tele)))
    }

    @Test fun lensa_pindahDenganHisteresis() {
        assertTrue(Lenses.shouldUseUltra(0.7f, false))
        assertTrue(!Lenses.shouldUseUltra(1.1f, true))
        assertTrue(Lenses.shouldUseUltra(1.0f, true))
        assertTrue(!Lenses.shouldUseUltra(1.0f, false))
    }

    @Test fun lensa_zoomBawaanDiUltrawide() {
        val u = UltraWide(LensCam("2", 13f), 0.5f)
        assertEquals(1f, Lenses.nativeZoom(0.5f, u, true), 1e-6f)
        assertEquals(1.6f, Lenses.nativeZoom(0.8f, u, true), 1e-5f)
        assertEquals(2f, Lenses.nativeZoom(2f, u, false), 1e-6f)
    }
}
