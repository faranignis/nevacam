@file:androidx.annotation.OptIn(UnstableApi::class)

package com.nevaglass.cam.camera

import android.content.Context
import android.net.Uri
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbMatrix
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.nevaglass.cam.core.Filter
import com.nevaglass.cam.core.IPhoneLook
import com.nevaglass.cam.core.toGlMatrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Olah ulang klip Live Photo agar bingkainya sama persis dengan foto utama. */
object LiveClip {
    /**
     * [ratio] = lebar/tinggi foto utama. Klip dipotong tengah (tidak diregangkan) ke rasio itu,
     * lalu diberi warna yang sama dengan fotonya.
     */
    suspend fun conform(ctx: Context, input: File, output: File, ratio: Float, filter: Filter, look: Boolean) =
        withContext(Dispatchers.Main) {
            val effects = mutableListOf<Effect>(
                Presentation.createForAspectRatio(ratio, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
            )
            fun color(matrix: FloatArray) {
                val gl = toGlMatrix(matrix)
                effects += object : RgbMatrix {
                    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean) = gl
                }
            }
            if (look) color(IPhoneLook.videoMatrix())
            if (filter != Filter.ASLI) color(filter.matrix())
            val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(input)))
                .setEffects(Effects(emptyList(), effects))
                .build()

            suspendCancellableCoroutine<Unit> { c ->
                val transformer = Transformer.Builder(ctx)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            c.resume(Unit)
                        }

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            c.resumeWithException(exportException)
                        }
                    })
                    .build()
                transformer.start(item, output.absolutePath)
                // Pembatalan terjadi di thread utama, sesuai syarat Transformer.
                c.invokeOnCancellation { ctx.mainExecutor.execute { transformer.cancel() } }
            }
        }
}
