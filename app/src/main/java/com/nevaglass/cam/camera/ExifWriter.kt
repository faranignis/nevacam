package com.nevaglass.cam.camera

import androidx.exifinterface.media.ExifInterface
import com.nevaglass.cam.core.IPhone13
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Kondisi kamera saat memotret. */
data class Shot(val front: Boolean, val zoom: Float)

object ExifWriter {
    /** Nilai asli dari sensor yang ikut disalin dari jepretan kamera. */
    private val CAPTURE_TAGS = listOf(
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
        ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_EXPOSURE_BIAS_VALUE, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE,
        ExifInterface.TAG_METERING_MODE, ExifInterface.TAG_BRIGHTNESS_VALUE,
    )

    /**
     * Tulis EXIF iPhone 13 ke file JPEG [target]. [source] = jepretan asli dari kamera.
     * [reencoded] benar bila piksel sudah diputar tegak dan disimpan ulang.
     * Tag Software tetap "NevaCam" sebagai penanda aplikasi pembuat foto.
     */
    fun write(target: File, source: File?, shot: Shot, reencoded: Boolean, width: Int = 0, height: Int = 0) {
        val e = ExifInterface(target)
        if (source != null && source != target) {
            val from = ExifInterface(source)
            CAPTURE_TAGS.forEach { tag -> from.getAttribute(tag)?.let { e.setAttribute(tag, it) } }
        }
        if (e.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) == null) {
            val now = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date())
            e.setAttribute(ExifInterface.TAG_DATETIME, now)
            e.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, now)
        }
        val lens = IPhone13.lens(shot.front, shot.zoom)
        e.setAttribute(ExifInterface.TAG_MAKE, "Apple")
        e.setAttribute(ExifInterface.TAG_MODEL, "iPhone 13")
        e.setAttribute(ExifInterface.TAG_SOFTWARE, "NevaCam")
        e.setAttribute(ExifInterface.TAG_LENS_MAKE, "Apple")
        e.setAttribute(ExifInterface.TAG_LENS_MODEL, lens.model)
        e.setAttribute(ExifInterface.TAG_F_NUMBER, lens.fNumber)
        e.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, lens.focalLength)
        e.setAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, lens.equiv35mm.toString())
        e.setAttribute(ExifInterface.TAG_DIGITAL_ZOOM_RATIO, "${(lens.digitalZoom * 100).toInt()}/100")
        e.setAttribute(ExifInterface.TAG_COLOR_SPACE, "1")
        if (reencoded) {
            e.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            e.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, width.toString())
            e.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, height.toString())
        }
        e.saveAttributes()
    }
}
