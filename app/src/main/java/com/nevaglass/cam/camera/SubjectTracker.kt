package com.nevaglass.cam.camera

import android.graphics.Bitmap
import android.graphics.RectF
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.SegmentationMask
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.nevaglass.cam.core.Bokeh
import com.nevaglass.cam.core.Frame
import com.nevaglass.cam.core.LensBlur
import kotlinx.coroutines.suspendCancellableCoroutine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Target fokus untuk shader bokeh. Koordinat 0..1 pada gambar tegak (kiri-atas = 0,0).
 * Ditulis dari UI / pelacak, dibaca thread GL.
 */
class FocusState {
    @Volatile var x = 0.5f
    @Volatile var y = 0.45f
    @Volatile var rx = 0.28f
    @Volatile var ry = 0.24f
    @Volatile var strength = 0.7f
    /** true = fokus dipindah ke latar belakang (rack focus ke luar subjek). */
    @Volatile var background = false
}

/** Pelacakan wajah dan (mesin AI) segmentasi orang dari frame kecil milik efek bokeh. */
class SubjectTracker(
    private val focus: FocusState,
    private val useAi: Boolean,
    @Volatile var faceTrack: Boolean,
) {
    private val faces = FaceDetection.getClient(
        FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST).build()
    )
    private val segmenter = if (!useAi) null else Segmentation.getClient(
        SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.STREAM_MODE).enableRawSizeMask().build()
    )

    /** Titik yang diketuk pengguna; null = ikuti wajah terbesar. */
    @Volatile private var locked: Pair<Float, Float>? = null
    @Volatile private var lastFaces: List<RectF> = emptyList()
    @Volatile private var lastMask: Mask? = null
    @Volatile private var closed = false

    private class Mask(val bytes: ByteArray, val w: Int, val h: Int)

    fun tap(x: Float, y: Float) {
        val face = lastFaces.firstOrNull { it.contains(x, y) }
        if (face != null) {
            locked = face.centerX() to face.centerY()
            focus.background = false
            aim(face)
        } else {
            locked = x to y
            focus.x = x; focus.y = y; focus.rx = 0.22f; focus.ry = 0.18f
            val m = lastMask
            focus.background = m != null && at(m, x, y) < 0.35f
        }
    }

    private fun at(m: Mask, x: Float, y: Float): Float {
        val ix = (x * m.w).toInt().coerceIn(0, m.w - 1)
        val iy = (y * m.h).toInt().coerceIn(0, m.h - 1)
        return (m.bytes[iy * m.w + ix].toInt() and 0xff) / 255f
    }

    private fun aim(f: RectF) {
        focus.x = f.centerX()
        focus.y = (f.centerY() + f.height() * 0.35f).coerceAtMost(1f)
        focus.rx = (f.width() * 0.95f).coerceIn(0.12f, 0.6f)
        focus.ry = (f.height() * 1.1f).coerceIn(0.1f, 0.6f)
    }

    /** Proses satu frame. [onMask] menerima mask orang (baris pertama = atas) bila AI aktif. */
    fun analyze(frame: Bitmap, onMask: (ByteBuffer, Int, Int) -> Unit, done: () -> Unit) {
        if (closed) { done(); return }
        val image = InputImage.fromBitmap(frame, 0)
        var pending = if (segmenter != null) 2 else 1
        // Listener ML Kit berjalan di main thread, jadi hitungan ini aman.
        fun finish() { if (--pending == 0) done() }

        faces.process(image).addOnSuccessListener { found ->
            val w = frame.width.toFloat()
            val h = frame.height.toFloat()
            val boxes = found.map { f ->
                val b = f.boundingBox
                RectF(b.left / w, b.top / h, b.right / w, b.bottom / h)
            }
            lastFaces = boxes
            if (faceTrack) {
                val lock = locked
                val target = if (lock == null) boxes.maxByOrNull { it.width() * it.height() }
                else boxes.firstOrNull { it.contains(lock.first, lock.second) }
                if (target != null) {
                    if (lock != null) locked = target.centerX() to target.centerY()
                    focus.background = false
                    aim(target)
                }
            }
        }.addOnCompleteListener { finish() }

        segmenter?.process(image)?.addOnSuccessListener { m ->
            val bytes = toBytes(m)
            val prev = lastMask
            if (prev != null && prev.w == m.width && prev.h == m.height) {
                // Haluskan antar frame supaya tepi tidak berkedip.
                for (i in bytes.indices) bytes[i] = (((bytes[i].toInt() and 0xff) * 2 + (prev.bytes[i].toInt() and 0xff)) / 3).toByte()
            }
            lastMask = Mask(bytes, m.width, m.height)
            val coverage = bytes.count { (it.toInt() and 0xff) > 128 }
            if (coverage > bytes.size / 100) {
                val buf = ByteBuffer.allocateDirect(bytes.size).apply { put(bytes); rewind() }
                onMask(buf, m.width, m.height)
            } else {
                onMask(ByteBuffer.allocateDirect(0), 0, 0)
            }
        }?.addOnCompleteListener { finish() }
    }

    private fun toBytes(m: SegmentationMask): ByteArray {
        val f = m.buffer.order(ByteOrder.nativeOrder()).apply { rewind() }.asFloatBuffer()
        return ByteArray(m.width * m.height) { (f.get(it) * 255f).toInt().coerceIn(0, 255).toByte() }
    }

    fun close() {
        closed = true
        faces.close()
        segmenter?.close()
    }

    companion object {
        private suspend fun <T> Task<T>.awaitOrNull(): T? = suspendCancellableCoroutine { c ->
            addOnCompleteListener { c.resume(if (it.isSuccessful) it.result else null) }
        }

        /**
         * Bokeh untuk foto Portrait. [focus] dipakai bila tidak ada orang yang terdeteksi
         * atau pengguna memindahkan fokus ke latar. Mengubah [photo] langsung.
         */
        suspend fun portrait(photo: Bitmap, focus: FocusState, strength: Float, useAi: Boolean) {
            if (strength <= 0.01f) return
            val long = max(photo.width, photo.height)
            fun scaled(target: Int): Bitmap {
                val s = target.toFloat() / long
                return Bitmap.createScaledBitmap(photo, (photo.width * s).roundToInt().coerceAtLeast(1),
                    (photo.height * s).roundToInt().coerceAtLeast(1), true)
            }
            val small = scaled(1024)
            var mask: FloatArray? = null
            var mw = small.width
            var mh = small.height
            if (useAi) {
                val client = Segmentation.getClient(
                    SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE).build()
                )
                try {
                    val r = client.process(InputImage.fromBitmap(small, 0)).awaitOrNull()
                    if (r != null) {
                        val f = r.buffer.order(ByteOrder.nativeOrder()).apply { rewind() }.asFloatBuffer()
                        val values = FloatArray(r.width * r.height) { f.get(it) }
                        if (values.count { it > 0.5f } > values.size / 100) {
                            mask = if (focus.background) FloatArray(values.size) { 1f - values[it] } else values
                            mw = r.width
                            mh = r.height
                        }
                    }
                } finally {
                    client.close()
                }
            }
            val frame: Frame = PhotoProcessor.toFrame(small)
            val found = mask
            val finalMask = if (found != null) {
                LensBlur.refine(LensBlur.resize(found, mw, mh, frame.width, frame.height), frame)
            } else {
                Bokeh.ellipseMask(frame.width, frame.height, focus.x, focus.y, focus.rx, focus.ry)
            }
            // Lantai di bawah titik fokus sedikit lebih tajam; tidak berlaku saat fokus di latar.
            val floor = if (focus.background) 1f else (focus.y + focus.ry * 0.5f).coerceIn(0.5f, 1f)
            val radius = strength * max(frame.width, frame.height) * 0.022f
            val soft = LensBlur.blur(frame, finalMask, radius, floor)
            PhotoProcessor.eachStripe(photo) { px, y0, rows ->
                Bokeh.compositeRows(px, photo.width, photo.height, y0, rows, soft, finalMask, soft.width, soft.height)
            }
        }
    }
}
