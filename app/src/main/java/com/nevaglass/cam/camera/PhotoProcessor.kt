package com.nevaglass.cam.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import com.nevaglass.cam.core.Aspect
import com.nevaglass.cam.core.ColorMath
import com.nevaglass.cam.core.Filter
import com.nevaglass.cam.core.Frame
import com.nevaglass.cam.core.IPhoneLook
import java.io.File
import kotlin.math.sqrt

object PhotoProcessor {
    /**
     * Decode JPEG hasil kamera, putar sesuai EXIF, lalu potong ke rasio.
     * [maxPixels] membatasi memori; bila tetap kehabisan memori, ukuran diperkecil bertahap.
     */
    fun load(file: File, aspect: Aspect, screenRatio: Float, maxPixels: Long = Long.MAX_VALUE): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        // Perkecil dengan kelipatan 2 dulu, sisanya diskalakan saat decode agar mendekati batas.
        val pixels = bounds.outWidth.toLong() * bounds.outHeight
        var sample = 1
        while (pixels / (4L * sample * sample) >= maxPixels) sample *= 2
        while (true) {
            try {
                return decode(file, aspect, screenRatio, sample, sqrt(minOf(1.0, maxPixels.toDouble() * sample * sample / pixels)))
            } catch (e: OutOfMemoryError) {
                if (sample >= 8) throw e
                sample *= 2
            }
        }
    }

    private fun decode(file: File, aspect: Aspect, screenRatio: Float, sample: Int, scale: Double): Bitmap {
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inMutable = true
            if (scale < 0.999) {
                inScaled = true
                inDensity = 10_000
                inTargetDensity = (scale * 10_000).toInt()
            }
        }
        val src = BitmapFactory.decodeFile(file.absolutePath, opts) ?: error("gagal membaca foto")
        val exif = ExifInterface(file)
        val m = Matrix()
        if (exif.isFlipped) m.postScale(-1f, 1f)
        m.postRotate(exif.rotationDegrees.toFloat())
        val c = com.nevaglass.cam.core.Geometry.centerCrop(src.width, src.height, aspect, screenRatio)
        if (m.isIdentity && c.width == src.width && c.height == src.height) return src
        val out = Bitmap.createBitmap(src, c.left, c.top, c.width, c.height, m, true)
        if (out !== src) src.recycle()
        if (out.isMutable) return out
        val copy = out.copy(Bitmap.Config.ARGB_8888, true)
        out.recycle()
        return copy
    }

    /** Terapkan filter per potongan baris supaya foto 50MP pun tidak butuh salinan penuh. */
    fun applyFilter(bmp: Bitmap, filter: Filter) {
        if (filter == Filter.ASLI) return
        val m = filter.matrix()
        eachStripe(bmp) { px, _, rows -> ColorMath.apply(px, m, rows * bmp.width) }
    }

    fun applyLook(bmp: Bitmap) = eachStripe(bmp) { px, _, rows -> IPhoneLook.apply(px, rows * bmp.width) }

    inline fun eachStripe(bmp: Bitmap, block: (px: IntArray, y0: Int, rows: Int) -> Unit) {
        val stripe = 256
        val px = IntArray(bmp.width * stripe)
        var y = 0
        while (y < bmp.height) {
            val rows = minOf(stripe, bmp.height - y)
            bmp.getPixels(px, 0, bmp.width, 0, y, bmp.width, rows)
            block(px, y, rows)
            bmp.setPixels(px, 0, bmp.width, 0, y, bmp.width, rows)
            y += rows
        }
    }

    fun toFrame(bmp: Bitmap): Frame {
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        return Frame(bmp.width, bmp.height, px)
    }

    fun toBitmap(f: Frame): Bitmap =
        Bitmap.createBitmap(f.width, f.height, Bitmap.Config.ARGB_8888)
            .apply { setPixels(f.pixels, 0, f.width, 0, 0, f.width, f.height) }
}
