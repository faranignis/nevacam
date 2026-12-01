package com.nevaglass.cam.camera

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Jepretan yang sudah diambil dari kamera tetapi belum diolah dan disimpan. */
class PendingPhoto(private val files: List<File>, private val work: () -> Uri) {
    fun process(): Uri = try { work() } finally { files.forEach { it.delete() } }
}

/**
 * Antrean pengolahan foto di latar belakang, supaya shutter bisa langsung dipakai lagi.
 * Diproses satu per satu agar memori tidak membengkak, dan tetap jalan walau layar dibuat ulang.
 */
object PhotoQueue {
    const val LIMIT = 12

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val turn = Mutex()

    /** Jumlah foto yang belum selesai disimpan. */
    var pending by mutableIntStateOf(0); private set

    /** Panggil dari thread utama; [onDone] juga dipanggil di thread utama. */
    fun submit(photo: PendingPhoto, onDone: (Result<Uri>) -> Unit) {
        pending++
        scope.launch {
            val result = turn.withLock { withContext(Dispatchers.Default) { runCatching { photo.process() } } }
            pending--
            onDone(result)
        }
    }
}
