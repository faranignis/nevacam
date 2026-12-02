@file:OptIn(ExperimentalCamera2Interop::class)

package com.nevaglass.cam.camera

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.*
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.*
import androidx.camera.view.PreviewView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.LifecycleOwner
import com.nevaglass.cam.config.*
import com.nevaglass.cam.core.Aperture
import com.nevaglass.cam.core.Aspect
import com.nevaglass.cam.core.Denoise
import com.nevaglass.cam.core.Filter
import com.nevaglass.cam.core.Geometry
import com.nevaglass.cam.core.LensCam
import com.nevaglass.cam.core.Lenses
import com.nevaglass.cam.core.UltraWide
import com.nevaglass.cam.core.MotionPhoto
import com.nevaglass.cam.core.NightStacker
import com.nevaglass.cam.core.NoiseMode
import com.nevaglass.cam.core.Stabilizer
import com.nevaglass.cam.core.Stabilizers
import com.nevaglass.cam.core.fuseExposures
import kotlinx.coroutines.*
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.roundToInt

/** Hal-hal yang mengharuskan kamera diikat ulang bila berubah. */
data class BindSpec(
    val mode: CamMode,
    val front: Boolean,
    val resolution: String?,
    val live: Boolean,
    val videoRes: VideoRes,
    val fps: Int,
    val engine: BokehEngine,
    val denoise: Boolean,
    val fast: Boolean,
    val videoBokeh: Boolean = true,
)

fun bindSpec(mode: CamMode, front: Boolean, s: Settings) = BindSpec(
    mode, front, s.resolution,
    live = mode == CamMode.LIVE || (mode == CamMode.PHOTO && s.live),
    videoRes = s.videoRes,
    fps = if (mode == CamMode.CINEMATIC) s.cineFps else s.fps,
    engine = s.engine,
    // Pengurangan noise kualitas tinggi dari HP memperlambat jepretan, jadi dilewati di mode cepat.
    denoise = !s.fast && s.noise != NoiseMode.OFF,
    fast = s.fast,
    videoBokeh = s.videoBokeh,
)

class NevaCameraController(private val ctx: Context) {
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var processor: BokehProcessor? = null
    private var tracker: SubjectTracker? = null
    private val main get() = ContextCompat.getMainExecutor(ctx)
    private var flash = FlashMode.OFF
    private var ev = 0f
    private var rotation = Surface.ROTATION_0
    private var frontCamera = false

    private var eisModes = IntArray(0)
    private var oisModes = IntArray(0)
    private var stabilizer = Stabilizer.AUTO
    private var videoMode = false

    /** Pilihan stabilizer yang didukung kamera aktif; kosong bila tidak ada. */
    var stabilizerChoices by mutableStateOf<List<Stabilizer>>(emptyList()); private set
    /** Stabilizer yang sedang diminta ke kamera: EIS, OIS, Mati, atau Tak didukung. */
    var stabilizerActive by mutableStateOf("Tak didukung"); private set

    val focus = FocusState()
    var ready by mutableStateOf(false); private set
    var problem by mutableStateOf<String?>(null); private set
    /** Ultrawide terpisah (bila HP menampilkannya sebagai kamera sendiri); null bila tidak ada / sudah di zoom < 1. */
    private var ultra: UltraWide? = null
    private var onUltra = false
    private var switching = false
    private var pendingZoom = 1f
    private var switchJob: Job? = null
    private var last: LastBind? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private class LastBind(val owner: LifecycleOwner, val view: PreviewView, val spec: BindSpec, val face: Boolean)
    /** Nama lensa aktif untuk ditampilkan: "Ultrawide" atau "Utama". */
    var lensName by mutableStateOf("Utama"); private set
    var minZoom by mutableFloatStateOf(1f); private set
    var maxZoom by mutableFloatStateOf(1f); private set
    var evMin by mutableFloatStateOf(0f); private set
    var evMax by mutableFloatStateOf(0f); private set
    /** Ukuran foto yang dilaporkan HP, dari terbesar. */
    var resolutions by mutableStateOf<List<Size>>(emptyList()); private set

    private suspend fun provider(): ProcessCameraProvider = provider ?: suspendCancellableCoroutine { c ->
        val f = ProcessCameraProvider.getInstance(ctx)
        f.addListener({ runCatching { f.get() }.fold({ provider = it; c.resume(it) }, { c.resumeWithException(it) }) }, main)
    }

    private fun parse(s: String?): Size? = s?.let { runCatching { Size.parseSize(it) }.getOrNull() }

    private fun <T> characteristic(p: ProcessCameraProvider, selector: CameraSelector, key: CameraCharacteristics.Key<T>): T? =
        selector.filter(p.availableCameraInfos).firstOrNull()
            ?.let { Camera2CameraInfo.from(it).getCameraCharacteristic(key) }

    private fun querySizes(p: ProcessCameraProvider, selector: CameraSelector): List<Size> {
        val map = characteristic(p, selector, CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return emptyList()
        val all = (map.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty() +
            map.getHighResolutionOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()).distinct()
        return all.filter { abs(it.width * 3 - it.height * 4) <= it.width / 20 && it.width >= 1600 }
            .sortedByDescending { it.width.toLong() * it.height }
    }

    private fun photoCapture(spec: BindSpec, highQualityNoise: Boolean): ImageCapture {
        // Live memakai foto sekitar 12 MP agar bisa jalan bersamaan dengan perekaman klip.
        val wanted = if (spec.live) Size(4000, 3000) else parse(spec.resolution)
        val selector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
                if (wanted == null) ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY
                else ResolutionStrategy(wanted, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
            )
        // Membuka mode sensor resolusi tinggi yang normalnya disembunyikan demi kecepatan.
        // Di mode cepat hanya dipakai bila resolusinya dipilih sendiri.
        if (!spec.live && (!spec.fast || spec.resolution != null)) {
            selector.setAllowedResolutionMode(ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE)
        }
        val captureMode = when {
            !spec.fast -> ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
            // Zero shutter lag mengambil frame saat tombol ditekan; CameraX mundur sendiri bila tidak didukung.
            spec.mode == CamMode.PHOTO && !spec.live && spec.resolution == null -> ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG
            else -> ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
        }
        val builder = ImageCapture.Builder()
        Camera2Interop.Extender(builder).physical()
        // Minta pengurangan noise kualitas tertinggi dari prosesor gambar HP.
        if (highQualityNoise) Camera2Interop.Extender(builder).setCaptureRequestOption(
            CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY
        )
        return builder
            .setCaptureMode(captureMode)
            .setResolutionSelector(selector.build())
            .setJpegQuality(if (spec.fast) 95 else 97)
            .setTargetRotation(rotation)
            .build()
    }

    private fun video(spec: BindSpec): VideoCapture<Recorder> {
        val q = when {
            spec.live -> Quality.HD
            spec.videoRes == VideoRes.HD -> Quality.HD
            spec.videoRes == VideoRes.UHD -> Quality.UHD
            else -> Quality.FHD
        }
        val recorder = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(q, FallbackStrategy.lowerQualityOrHigherThan(q)))
            .build()
        val b = VideoCapture.Builder(recorder).setTargetRotation(rotation)
        Camera2Interop.Extender(b).physical()
        // Cinematic 24 fps: rentang 24-30 agar AE tidak terkunci pada eksposur pendek dan hasilnya tidak gelap.
        if (!spec.live) b.setTargetFrameRate(Range(spec.fps, if (spec.mode == CamMode.CINEMATIC) 30 else spec.fps))
        return b.build()
    }

    private fun byId(id: String) = CameraSelector.Builder()
        .requireLensFacing(CameraSelector.LENS_FACING_BACK)
        .addCameraFilter { infos -> infos.filter { Camera2CameraInfo.from(it).cameraId == id } }
        .build()

    private fun equivOf(c: CameraCharacteristics): Float? {
        val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return null
        val size = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
        return Lenses.equivalent(focal, size.width, size.height)
    }

    /** Laporan semua kamera yang dilihat HP, untuk layar Pengaturan (membantu mencari kenapa ultrawide tidak muncul). */
    var lensReport by mutableStateOf("Belum ada data"); private set

    /**
     * Cari ultrawide. Dua kemungkinan: kamera belakang tersendiri yang terlihat CameraX, atau kamera fisik
     * di dalam kamera logis yang disembunyikan HP (dipilih lewat id fisik). Bila kamera utama sudah bisa
     * zoom di bawah 1× sendiri, tidak perlu apa-apa.
     */
    private fun detectUltra(p: ProcessCameraProvider): UltraWide? {
        val report = StringBuilder()
        try {
            val mgr = ctx.getSystemService(CameraManager::class.java)
            val seen = p.availableCameraInfos.mapNotNull { runCatching { Camera2CameraInfo.from(it).cameraId }.getOrNull() }.toSet()
            report.append("Terlihat CameraX: ").append(seen.sorted().joinToString(", ").ifEmpty { "-" }).append('\n')
            val backs = mgr.cameraIdList.filter { mgr.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
            for (id in backs) {
                val c = mgr.getCameraCharacteristics(id)
                val zr = if (Build.VERSION.SDK_INT >= 30) c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) else null
                report.append("Kamera $id: setara ${equivOf(c)?.let { "%.0f mm".format(it) } ?: "?"}, zoom ${zr ?: "?"}, fisik ${c.physicalCameraIds.sorted().ifEmpty { listOf("-") }.joinToString("/")}\n")
            }
            val mainInfo = CameraSelector.DEFAULT_BACK_CAMERA.filter(p.availableCameraInfos).firstOrNull() ?: return null
            val mainId = Camera2CameraInfo.from(mainInfo).cameraId
            val mainChars = mgr.getCameraCharacteristics(mainId)
            val nativeMin = if (Build.VERSION.SDK_INT >= 30) mainChars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.lower else null
            if (nativeMin != null && nativeMin < 0.95f) { report.append("Hasil: kamera utama sudah bisa zoom ${nativeMin}×"); return null }
            val mainEquiv = equivOf(mainChars) ?: return null
            val physicalIds = mainChars.physicalCameraIds
            val candidates = buildList {
                physicalIds.forEach { id -> runCatching { equivOf(mgr.getCameraCharacteristics(id)) }.getOrNull()?.let { add(LensCam(id, it)) } }
                backs.filter { it != mainId }.forEach { id -> equivOf(mgr.getCameraCharacteristics(id))?.let { add(LensCam(id, it)) } }
            }.distinctBy { it.id }
            val found = Lenses.pickUltra(LensCam(mainId, mainEquiv), candidates)
            if (found == null) { report.append("Hasil: ultrawide tidak ditemukan (utama ${"%.0f".format(mainEquiv)} mm)"); return null }
            val physical = found.cam.id in physicalIds
            if (!physical && found.cam.id !in seen) { report.append("Hasil: ultrawide ${found.cam.id} ada tapi disembunyikan HP"); return null }
            report.append("Hasil: ultrawide ${found.cam.id} (${if (physical) "fisik" else "terpisah"}), ${found.ratio}×")
            return found.copy(physical = physical)
        } catch (e: Exception) {
            report.append("Gagal membaca kamera: ${e.message?.take(80)}")
            return null
        } finally { lensReport = report.toString().trim() }
    }

    /** Id kamera fisik yang harus dipakai semua use case saat ultrawide fisik aktif. */
    private var physicalId: String? = null
    private fun <T> Camera2Interop.Extender<T>.physical(): Camera2Interop.Extender<T> =
        also { id -> physicalId?.let { id.setPhysicalCameraId(it) } }

    suspend fun bind(owner: LifecycleOwner, view: PreviewView, spec: BindSpec, faceTrack: Boolean) {
        switchJob?.cancel()
        switching = false
        bindLens(owner, view, spec, faceTrack, false)
    }

    private suspend fun bindLens(owner: LifecycleOwner, view: PreviewView, spec: BindSpec, faceTrack: Boolean, useUltra: Boolean) {
        ready = false
        problem = null
        try {
            val p = provider()
            last = LastBind(owner, view, spec, faceTrack)
            if (!useUltra) { ultra = if (spec.front) null else detectUltra(p); onUltra = false }
            val ultraCam = ultra?.takeIf { useUltra }
            onUltra = ultraCam != null
            lensName = if (onUltra) "Ultrawide" else "Utama"
            physicalId = ultraCam?.takeIf { it.physical }?.cam?.id
            val selector = when {
                spec.front -> CameraSelector.DEFAULT_FRONT_CAMERA
                ultraCam != null && !ultraCam.physical -> byId(ultraCam.cam.id)
                else -> CameraSelector.DEFAULT_BACK_CAMERA
            }
            // Daftar resolusi tetap milik kamera utama agar pilihan tidak berubah saat pindah lensa.
            if (!useUltra) resolutions = querySizes(p, selector)
            eisModes = characteristic(p, selector, CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES) ?: IntArray(0)
            oisModes = characteristic(p, selector, CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION) ?: IntArray(0)
            stabilizerChoices = Stabilizers.choices(eisModes, oisModes)
            videoMode = spec.mode.isVideo
            val highQualityNoise = spec.denoise && characteristic(
                p, selector, CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES
            )?.contains(CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY) == true
            frontCamera = spec.front
            p.unbindAll()
            releaseEffect()
            imageCapture = null
            videoCapture = null

            val ratio = if (spec.mode.isVideo) AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
            else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
            val previewBuilder = Preview.Builder()
                .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio).build())
            Camera2Interop.Extender(previewBuilder).physical()
            val preview = previewBuilder.build().also { it.setSurfaceProvider(view.surfaceProvider) }

            val cases = mutableListOf<UseCase>(preview)
            if (!spec.mode.isVideo) imageCapture = photoCapture(spec, highQualityNoise).also { cases += it }
            if (spec.mode.isVideo || spec.live) videoCapture = video(spec).also { cases += it }

            val effectTargets = when (spec.mode) {
                CamMode.CINEMATIC -> if (spec.videoBokeh) CameraEffect.PREVIEW or CameraEffect.VIDEO_CAPTURE else 0
                CamMode.PORTRAIT -> CameraEffect.PREVIEW
                else -> 0
            }
            fun group(list: List<UseCase>): UseCaseGroup {
                val g = UseCaseGroup.Builder()
                list.forEach { g.addUseCase(it) }
                if (effectTargets != 0) {
                    focus.background = false
                    val t = SubjectTracker(focus, spec.engine == BokehEngine.AI, faceTrack)
                    val proc = BokehProcessor(focus, t)
                    tracker = t
                    processor = proc
                    g.addEffect(BokehEffect(effectTargets, proc))
                }
                return g.build()
            }
            camera = try {
                p.bindToLifecycle(owner, selector, group(cases))
            } catch (e: IllegalArgumentException) {
                // Sebagian HP tidak sanggup foto + video sekaligus: Live memakai frame dari video.
                if (!(spec.live && imageCapture != null)) throw e
                p.unbindAll()
                releaseEffect()
                cases.remove(imageCapture!!)
                imageCapture = null
                p.bindToLifecycle(owner, selector, group(cases))
            }
            camera?.cameraInfo?.zoomState?.value?.let {
                val u = ultra
                if (u != null) {
                    // Rentang tampilan gabungan: ultrawide (mis. 0,5×) sampai zoom maksimum kamera utama.
                    minZoom = u.ratio
                    if (!onUltra) maxZoom = it.maxZoomRatio
                } else { minZoom = it.minZoomRatio; maxZoom = it.maxZoomRatio }
            }
            camera?.cameraInfo?.exposureState?.let { s ->
                val step = s.exposureCompensationStep.toFloat()
                evMin = s.exposureCompensationRange.lower * step
                evMax = s.exposureCompensationRange.upper * step
            }
            ready = true
            setFlash(flash)
            setEv(ev)
            applyStabilizer()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = "Kamera/mode ini tidak didukung: ${e.message?.take(120)}"
        }
    }

    private fun releaseEffect() {
        processor?.release()
        tracker?.close()
        processor = null
        tracker = null
    }

    fun release() {
        switchJob?.cancel()
        recording?.stop()
        provider?.unbindAll()
        releaseEffect()
    }

    fun setRotation(r: Int) {
        rotation = r
        if (recording == null) {
            imageCapture?.targetRotation = r
            videoCapture?.targetRotation = r
        }
    }

    fun setStabilizer(choice: Stabilizer) {
        stabilizer = choice
        applyStabilizer()
    }

    private fun applyStabilizer() {
        val control = camera?.cameraControl ?: return
        val result = Stabilizers.resolve(stabilizer, videoMode, eisModes, oisModes)
        stabilizerActive = result.active
        val options = CaptureRequestOptions.Builder()
        result.videoMode?.let { options.setCaptureRequestOption(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, it) }
        result.ois?.let {
            options.setCaptureRequestOption(
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                if (it) CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON else CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF
            )
        }
        Camera2CameraControl.from(control).setCaptureRequestOptions(options.build())
    }

    fun setZoom(ratio: Float) {
        var z = ratio.coerceIn(minZoom, maxZoom)
        val u = ultra
        if (u == null) { camera?.cameraControl?.setZoomRatio(z); return }
        // Sedang merekam: pindah lensa akan memutus rekaman, jadi tetap di lensa yang sedang dipakai.
        if (recording != null) z = if (onUltra) minOf(z, 0.99f) else maxOf(z, 1f)
        pendingZoom = z
        if (switching) return
        val want = Lenses.shouldUseUltra(z, onUltra)
        if (want == onUltra) { camera?.cameraControl?.setZoomRatio(Lenses.nativeZoom(z, u, onUltra)); return }
        val l = last ?: return
        switching = true
        switchJob?.cancel()
        switchJob = scope.launch {
            try {
                bindLens(l.owner, l.view, l.spec, l.face, want)
                if (want && problem != null) {
                    // HP menolak lensa ini: kembali ke kamera utama dan matikan zoom di bawah 1×.
                    ultra = null
                    bindLens(l.owner, l.view, l.spec, l.face, false)
                    minZoom = 1f
                    problem = "Lensa ultrawide tidak bisa dipakai di HP ini"
                } else camera?.cameraControl?.setZoomRatio(Lenses.nativeZoom(pendingZoom, u, onUltra))
            } finally { switching = false }
        }
    }

    private fun evIndex(stops: Float): Int? {
        val s = camera?.cameraInfo?.exposureState ?: return null
        if (!s.isExposureCompensationSupported) return null
        val step = s.exposureCompensationStep.toFloat()
        return (stops / step).roundToInt().coerceIn(s.exposureCompensationRange.lower, s.exposureCompensationRange.upper)
    }

    fun setEv(stops: Float) {
        ev = stops
        evIndex(stops)?.let { camera?.cameraControl?.setExposureCompensationIndex(it) }
    }

    fun setFlash(mode: FlashMode) {
        flash = mode
        imageCapture?.flashMode = when (mode) {
            FlashMode.OFF -> ImageCapture.FLASH_MODE_OFF
            FlashMode.AUTO -> ImageCapture.FLASH_MODE_AUTO
            FlashMode.ON -> ImageCapture.FLASH_MODE_ON
        }
        // Mode video memakai lampu terus menyala.
        camera?.cameraControl?.enableTorch(imageCapture == null && mode == FlashMode.ON)
    }

    fun setBokeh(aperture: Float, faceTrack: Boolean) {
        focus.strength = Aperture.strength(aperture)
        tracker?.faceTrack = faceTrack
    }

    /** [x],[y] dalam piksel PreviewView; [u],[v] koordinat 0..1 pada gambar penuh. */
    fun focusAt(factory: MeteringPointFactory, x: Float, y: Float, u: Float, v: Float) {
        camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(factory.createPoint(x, y)).build())
        tracker?.tap(u, v)
    }

    // ---------------- foto ----------------

    private suspend fun capture(ic: ImageCapture): File {
        val file = File.createTempFile("shot", ".jpg", ctx.cacheDir)
        return try {
            suspendCancellableCoroutine { c ->
                ic.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), main,
                    object : ImageCapture.OnImageSavedCallback {
                        override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) { c.resume(file) }
                        override fun onError(exception: ImageCaptureException) { c.resumeWithException(exception) }
                    })
            }
        } catch (t: Throwable) {
            file.delete()
            throw t
        }
    }

    /**
     * Ambil foto dari kamera. Pengolahan dan penyimpanan dikembalikan sebagai [PendingPhoto]
     * supaya bisa dikerjakan di latar belakang.
     */
    suspend fun takePhoto(mode: CamMode, s: Settings, screenRatio: Float, progress: (String) -> Unit): PendingPhoto {
        val ic = imageCapture ?: error("kamera belum siap")
        val files = mutableListOf<File>()
        val shotInfo = currentShot()
        var handedOver = false
        fun pending(work: () -> Uri) = PendingPhoto(files, work).also { handedOver = true }
        try {
            val aspect = if (mode == CamMode.PORTRAIT) Aspect.R4_3 else s.aspect
            val portrait = mode == CamMode.PORTRAIT
            if (!portrait && s.night) {
                repeat(6) { progress("Mode malam ${it + 1}/6, tahan diam"); files += capture(ic) }
                return pending { finish(merge(files, aspect, screenRatio, lift = 0.25f), s, files[0], shotInfo) }
            }
            // Mode cepat tidak memotret tiga kali: HDR-nya diolah dari satu frame di latar belakang.
            if (!portrait && s.hdr && !s.fast && evMax > evMin) {
                try {
                    listOf(0f, -1.7f, 1.7f).forEachIndexed { i, offset ->
                        progress("HDR ${i + 1}/3, tahan diam")
                        evIndex(s.ev + offset)?.let { idx -> camera?.cameraControl?.setExposureCompensationIndex(idx)?.await() }
                        delay(350) // beri waktu auto-exposure menyesuaikan
                        files += capture(ic)
                    }
                } finally {
                    setEv(s.ev)
                }
                return pending {
                    val frames = files.map { f ->
                        val b = PhotoProcessor.load(f, aspect, screenRatio, MERGE_PIXELS)
                        PhotoProcessor.toFrame(b).also { b.recycle() }
                    }
                    finish(PhotoProcessor.toBitmap(fuseExposures(frames)), s, files[0], shotInfo)
                }
            }
            val shot = capture(ic).also { files += it }
            // Cahaya redup (ISO tinggi): ambil jepretan tambahan lalu rata-ratakan untuk menekan noise.
            // Mode cepat tidak menunggu jepretan tambahan: noise ditekan dari satu frame di latar belakang.
            val exif = ExifInterface(shot)
            val iso = exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0)
            val flashFired = exif.getAttributeInt(ExifInterface.TAG_FLASH, 0) and 1 == 1
            val count = if (s.fast) 1 else s.noise.frames(iso, flashFired)
            val smoothing = if (s.fast) Denoise.strength(s.noise, iso, flashFired) else 0f
            val toneHdr = s.fast && s.hdr && !portrait
            for (i in 2..count) {
                progress("Mengurangi noise $i/$count, tahan diam")
                files += capture(ic)
            }
            // Fokus bokeh dicatat sekarang, sebelum subjek atau pengaturan berubah.
            val uprightFocus = if (portrait) stillFocus(true) else null
            val sideFocus = if (portrait) stillFocus(false) else null
            val strength = focus.strength
            return pending {
                val untouched = count == 1 && smoothing == 0f && !toneHdr && !portrait && !s.iphoneLook && s.filter == Filter.ASLI && s.format == PhotoFormat.JPG && aspect == Aspect.R4_3
                if (untouched) {
                    // Simpan byte asli: resolusi penuh dan EXIF utuh.
                    MediaSaver.saveJpeg(ctx, { out -> shot.inputStream().use { it.copyTo(out) } }) { f ->
                        if (s.iphoneExif) ExifWriter.write(f, shot, shotInfo, reencoded = false)
                    }
                } else {
                    val merged = if (count == 1) null else try {
                        merge(files, aspect, screenRatio, lift = 0f)
                    } catch (e: OutOfMemoryError) {
                        null // memori tidak cukup: pakai satu jepretan saja
                    }
                    val bmp = merged ?: PhotoProcessor.load(shot, aspect, screenRatio)
                    PhotoProcessor.denoise(bmp, smoothing)
                    if (toneHdr) PhotoProcessor.toneHdr(bmp)
                    if (uprightFocus != null && sideFocus != null) {
                        // Foto bisa landscape sementara fokus diukur pada preview potret.
                        val target = if (bmp.height >= bmp.width) uprightFocus else sideFocus
                        runBlocking { SubjectTracker.portrait(bmp, target, strength, s.engine == BokehEngine.AI) }
                    }
                    finish(bmp, s, shot, shotInfo)
                }
            }
        } finally {
            if (!handedOver) files.forEach { it.delete() }
        }
    }

    private fun merge(files: List<File>, aspect: Aspect, screenRatio: Float, lift: Float): Bitmap {
        fun frame(f: File) = PhotoProcessor.load(f, aspect, screenRatio, MERGE_PIXELS).let { b ->
            PhotoProcessor.toFrame(b).also { b.recycle() }
        }
        val stack = NightStacker(frame(files[0]))
        for (i in 1 until files.size) stack.add(frame(files[i]))
        return PhotoProcessor.toBitmap(stack.result(lift))
    }

    /** Preview kamera depan tercermin, sedangkan foto tersimpan tidak. */
    private fun stillFocus(upright: Boolean) = FocusState().also {
        it.background = focus.background
        if (upright) {
            it.x = if (frontCamera) 1f - focus.x else focus.x
            it.y = focus.y
            it.rx = focus.rx
            it.ry = focus.ry
        }
    }

    private fun currentShot() = Shot(frontCamera, camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f)

    private fun grade(bmp: Bitmap, s: Settings) {
        if (s.iphoneLook) PhotoProcessor.applyLook(bmp)
        PhotoProcessor.applyFilter(bmp, s.filter)
    }

    private fun finish(bmp: Bitmap, s: Settings, source: File, shot: Shot): Uri {
        grade(bmp, s)
        val width = bmp.width
        val height = bmp.height
        return MediaSaver.saveBitmap(ctx, bmp, s.format) { f ->
            if (s.iphoneExif) ExifWriter.write(f, source, shot, reencoded = true, width, height)
        }.also { bmp.recycle() }
    }

    private suspend fun com.google.common.util.concurrent.ListenableFuture<*>.await() {
        suspendCancellableCoroutine<Unit> { c -> addListener({ c.resume(Unit) }, main) }
    }

    // ---------------- video ----------------

    val isRecording get() = recording != null

    @SuppressLint("MissingPermission")
    private fun record(pending: PendingRecording, onDone: (Boolean, Uri) -> Unit): Recording {
        val hasMic = ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val p = if (hasMic) pending.withAudioEnabled() else pending
        return p.start(main) { ev ->
            if (ev is VideoRecordEvent.Finalize) {
                recording = null
                // Berhenti karena aplikasi ke latar tetap menghasilkan file yang sah.
                val ok = !ev.hasError() || ev.error == VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE
                onDone(ok, ev.outputResults.outputUri)
            }
        }
    }

    fun startVideo(cinematic: Boolean, onSaved: (Uri?) -> Unit): Boolean {
        val vc = videoCapture ?: return false
        if (recording != null) return false
        val cv = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, MediaSaver.newName(if (cinematic) "NEVA_CINE" else "NEVA_VID"))
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, MediaSaver.VIDEO_DIR)
        }
        val opts = MediaStoreOutputOptions.Builder(ctx.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(cv).build()
        recording = record(vc.output.prepareRecording(ctx, opts)) { ok, uri -> onSaved(if (ok) uri else null) }
        return true
    }

    fun stopVideo() { recording?.stop() }

    /**
     * Live / Motion Photo: klip sekitar 3 detik, foto utama diambil di tengah klip,
     * keduanya digabung jadi satu file yang dikenali Google Foto.
     */
    suspend fun takeLive(s: Settings, screenRatio: Float): Uri = coroutineScope {
        val vc = videoCapture ?: error("kamera belum siap")
        check(recording == null) { "masih merekam" }
        val shotInfo = currentShot()
        val clip = File.createTempFile("live", ".mp4", ctx.cacheDir)
        val framed = File(ctx.cacheDir, clip.nameWithoutExtension + "_framed.mp4")
        val photo = File.createTempFile("livephoto", ".jpg", ctx.cacheDir)
        var still: File? = null
        val done = CompletableDeferred<Boolean>()
        try {
            recording = record(vc.output.prepareRecording(ctx, FileOutputOptions.Builder(clip).build())) { ok, _ ->
                done.complete(ok)
            }
            delay(1500)
            still = imageCapture?.let { runCatching { capture(it) }.getOrNull() }
            delay(1500)
            recording?.stop()
            check(done.await()) { "klip gagal direkam" }

            // 1) Foto utama, sudah tegak dan dipotong sesuai rasio pilihan.
            val ratio = withContext(Dispatchers.Default) {
                val bmp = still?.let { PhotoProcessor.load(it, s.aspect, screenRatio, MERGE_PIXELS) }
                    ?: frameFromClip(clip, s.aspect, screenRatio)
                grade(bmp, s)
                photo.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                // EXIF ditulis sebelum video ditempel, karena menyimpan EXIF akan membuang data di ekor file.
                if (s.iphoneExif) ExifWriter.write(photo, still, shotInfo, reencoded = true, bmp.width, bmp.height)
                (bmp.width.toFloat() / bmp.height).also { bmp.recycle() }
            }

            // 2) Klip dibuat serasio dengan foto agar galeri tidak meregangkannya.
            try {
                withTimeout(30_000) { LiveClip.conform(ctx, clip, framed, ratio, s.filter, s.iphoneLook) }
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                withContext(Dispatchers.IO) {
                    MediaSaver.saveImage(ctx, MediaSaver.newName() + ".jpg", "image/jpeg") { out ->
                        photo.inputStream().use { it.copyTo(out) }
                    }
                }
                error("klip tidak bisa diproses, foto disimpan tanpa gerak")
            }

            // 3) Motion Photo selalu JPEG, dan namanya harus berakhiran MP.jpg.
            withContext(Dispatchers.IO) {
                val jpeg = photo.readBytes()
                MediaSaver.saveImage(ctx, MediaSaver.newName() + ".MP.jpg", "image/jpeg") { out ->
                    MotionPhoto.write(out, jpeg, framed.length(), 1_500_000) { o -> framed.inputStream().use { it.copyTo(o) } }
                }
            }
        } finally {
            if (!done.isCompleted) recording?.stop()
            clip.delete()
            framed.delete()
            photo.delete()
            still?.delete()
        }
    }

    /** Cadangan untuk HP yang tidak bisa memotret sambil merekam. */
    private fun frameFromClip(clip: File, aspect: Aspect, screenRatio: Float): Bitmap {
        val mmr = MediaMetadataRetriever()
        val frame = try {
            mmr.setDataSource(clip.absolutePath)
            mmr.getFrameAtTime(1_500_000, MediaMetadataRetriever.OPTION_CLOSEST) ?: error("tidak ada frame")
        } finally {
            mmr.release()
        }
        val r = Geometry.centerCrop(frame.width, frame.height, aspect, screenRatio)
        val cut = Bitmap.createBitmap(frame, r.left, r.top, r.width, r.height)
        val out = cut.copy(Bitmap.Config.ARGB_8888, true)
        if (cut !== frame) cut.recycle()
        frame.recycle()
        return out
    }

    private companion object {
        /** Batas piksel untuk proses multi-frame agar muat di memori. */
        const val MERGE_PIXELS = 13_000_000L
    }
}
