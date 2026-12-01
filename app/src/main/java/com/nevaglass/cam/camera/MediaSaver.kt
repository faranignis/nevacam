package com.nevaglass.cam.camera

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.heifwriter.HeifWriter
import com.nevaglass.cam.config.PhotoFormat
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object MediaSaver {
    const val PHOTO_DIR = "Pictures/NevaCam"
    const val VIDEO_DIR = "Movies/NevaCam"

    fun newName(prefix: String = "NEVA"): String =
        "${prefix}_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    /** Simpan gambar ke galeri. Entri dihapus lagi bila penulisan gagal. */
    fun saveImage(ctx: Context, name: String, mime: String, write: (OutputStream) -> Unit): Uri {
        val cv = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, PHOTO_DIR)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val r = ctx.contentResolver
        val uri = r.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) ?: error("MediaStore menolak file")
        try {
            (r.openOutputStream(uri) ?: error("tidak bisa menulis")).use(write)
        } catch (t: Throwable) {
            r.delete(uri, null, null)
            throw t
        }
        r.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        return uri
    }

    /** Simpan file JPEG; [tag] boleh mengubah salinan sementaranya (misalnya EXIF) sebelum masuk galeri. */
    fun saveJpeg(ctx: Context, write: (OutputStream) -> Unit, tag: (File) -> Unit): Uri {
        val tmp = File.createTempFile("neva", ".jpg", ctx.cacheDir)
        try {
            tmp.outputStream().use(write)
            tag(tmp)
            return saveImage(ctx, newName() + ".jpg", "image/jpeg") { out -> tmp.inputStream().use { it.copyTo(out) } }
        } finally {
            tmp.delete()
        }
    }

    fun saveBitmap(ctx: Context, bmp: Bitmap, format: PhotoFormat, quality: Int = 96, tag: (File) -> Unit = {}): Uri {
        if (format == PhotoFormat.HEIF) {
            val tmp = File.createTempFile("neva", ".heic", ctx.cacheDir)
            try {
                val ok = runCatching {
                    HeifWriter.Builder(tmp.absolutePath, bmp.width, bmp.height, HeifWriter.INPUT_MODE_BITMAP)
                        .setQuality(quality).setMaxImages(1).build().use { w ->
                            w.start()
                            w.addBitmap(bmp)
                            w.stop(15_000)
                        }
                }.isSuccess
                if (ok) return saveImage(ctx, newName() + ".heic", "image/heic") { out ->
                    tmp.inputStream().use { it.copyTo(out) }
                }
            } finally {
                tmp.delete()
            }
            // HP tanpa encoder HEIF: jatuh ke JPEG.
        }
        return saveJpeg(ctx, { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it) }, tag)
    }
}
