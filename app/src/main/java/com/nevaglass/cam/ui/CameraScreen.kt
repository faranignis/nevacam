package com.nevaglass.cam.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import android.view.TextureView
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import com.nevaglass.cam.camera.PendingPhoto
import com.nevaglass.cam.camera.PhotoQueue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.nevaglass.cam.camera.NevaCameraController
import com.nevaglass.cam.camera.bindSpec
import com.nevaglass.cam.config.*
import com.nevaglass.cam.core.Aperture
import com.nevaglass.cam.core.Aspect
import com.nevaglass.cam.core.Filter
import com.nevaglass.cam.core.NoiseMode
import com.nevaglass.cam.core.Stabilizer
import com.nevaglass.cam.core.ZoomMath
import androidx.compose.animation.core.FastOutSlowInEasing
import kotlin.math.abs
import kotlin.math.ln
import kotlinx.coroutines.*
import androidx.compose.foundation.Canvas as DrawCanvas

private enum class Panel { NONE, OPTIONS, EXPOSURE, FILTER, ASPECT, TIMER, RESOLUTION }

private inline fun <reified T : Enum<T>> T.next(): T = enumValues<T>().let { it[(ordinal + 1) % it.size] }

private fun megapixels(s: Size) = "${Math.round(s.width * s.height / 1_000_000f)} MP"

@Composable
fun CameraScreen() {
    val ctx = LocalContext.current
    val owner = ctx as LifecycleOwner
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val controller = remember { NevaCameraController(ctx) }
    val store = remember { SettingsStore(ctx) }

    var s by remember { mutableStateOf(store.load(ctx)) }
    fun update(n: Settings) { s = n; store.save(n) }

    fun has(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(has(Manifest.permission.CAMERA)) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = has(Manifest.permission.CAMERA)
    }
    val wanted = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
    LaunchedEffect(Unit) { if (wanted.any { !has(it) }) permissions.launch(wanted) }

    var mode by remember { mutableStateOf(CamMode.PHOTO) }
    var front by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf(false) }
    /** Jepretan cepat yang masih diambil dari kamera. */
    var inFlight by remember { mutableIntStateOf(0) }
    val blink = remember { Animatable(0f) }
    var countdown by remember { mutableIntStateOf(0) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var panel by remember { mutableStateOf(Panel.NONE) }
    var message by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<String?>(null) }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var seconds by remember { mutableIntStateOf(0) }
    /** Kemiringan HP dari posisi lurus, -45..45 derajat. */
    var roll by remember { mutableFloatStateOf(0f) }
    var screenRatio by remember { mutableFloatStateOf(2f) }
    var thumbnail by remember { mutableStateOf<Bitmap?>(null) }
    var previewPos by remember { mutableStateOf(Offset.Zero) }
    val backdrop = remember { mutableStateOf<Backdrop?>(null) }

    val previewView = remember {
        PreviewView(ctx).apply {
            // TextureView: bisa diberi filter warna dan disalin untuk kaca mode Pro.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    val spec = bindSpec(mode, front, s)
    LaunchedEffect(granted, spec) {
        if (granted) {
            zoom = 1f
            controller.bind(owner, previewView, spec, s.faceTrack)
        }
    }
    DisposableEffect(Unit) { onDispose { controller.release() } }

    // Orientasi foto/video mengikuti cara HP dipegang walau UI dikunci potret.
    DisposableEffect(Unit) {
        val listener = object : OrientationEventListener(ctx) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return
                roll = ((o + 45) % 90 - 45).toFloat()
                controller.setRotation(
                    when (o) {
                        in 45..134 -> Surface.ROTATION_270
                        in 135..224 -> Surface.ROTATION_180
                        in 225..314 -> Surface.ROTATION_90
                        else -> Surface.ROTATION_0
                    }
                )
            }
        }
        listener.enable()
        onDispose { listener.disable() }
    }

    LaunchedEffect(s.flash, controller.ready) { controller.setFlash(s.flash) }
    LaunchedEffect(s.ev, controller.ready) { controller.setEv(s.ev) }
    LaunchedEffect(s.stabilizer, controller.ready) { controller.setStabilizer(s.stabilizer) }
    LaunchedEffect(s.aperture, s.depth, s.faceTrack, controller.ready) {
        controller.setBokeh(if (s.depth) s.aperture else Aperture.MAX, s.faceTrack)
    }

    // Preview diberi matriks warna yang sama dengan hasil foto.
    val filter = if (mode.isVideo) Filter.ASLI else s.filter
    LaunchedEffect(filter) {
        if (filter == Filter.ASLI) previewView.setLayerType(View.LAYER_TYPE_NONE, null)
        else previewView.setLayerType(
            View.LAYER_TYPE_HARDWARE, Paint().apply { colorFilter = ColorMatrixColorFilter(filter.matrix()) }
        )
    }

    LaunchedEffect(s.tier, granted, filter) {
        backdrop.value = null
        if (s.tier == UiTier.PRO && granted) {
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { captureBackdrop(previewView, filter, { previewPos }, backdrop) }
        }
    }

    LaunchedEffect(s.lastUri) {
        thumbnail = s.lastUri?.let { u ->
            withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.loadThumbnail(Uri.parse(u), Size(240, 240), null) }.getOrNull()
            }
        }
    }
    LaunchedEffect(message) { if (message != null) { delay(2200); message = null } }
    LaunchedEffect(focusPoint) { if (focusPoint != null) { delay(1000); focusPoint = null } }
    LaunchedEffect(recording) { seconds = 0; while (recording) { delay(1000); seconds++ } }
    BackHandler(panel != Panel.NONE) { panel = Panel.NONE }

    val locked = recording || busy || inFlight > 0

    // Zoom halus: peralihan antar lensa meluncur di ranah logaritma, bukan melompat.
    var zoomJob by remember { mutableStateOf<Job?>(null) }
    fun setZoomNow(v: Float) {
        zoom = v.coerceIn(controller.minZoom, controller.maxZoom)
        controller.setZoom(zoom)
    }
    fun cancelGlide() { zoomJob?.cancel(); zoomJob = null }
    fun glideZoom(target: Float) {
        cancelGlide()
        val to = target.coerceIn(controller.minZoom, controller.maxZoom)
        val from = zoom
        if (abs(ln(to / from)) < 0.005f) { setZoomNow(to); return }
        zoomJob = scope.launch {
            Animatable(0f).animateTo(1f, tween(ZoomMath.glideMillis(from, to), easing = FastOutSlowInEasing)) {
                setZoomNow(ZoomMath.interpolate(from, to, value))
            }
        }
    }
    var showNotice by remember { mutableStateOf(!store.noticeSeen()) }
    var showSettings by remember { mutableStateOf(false) }
    BackHandler(showSettings) { showSettings = false }

    fun saved(uri: Uri, text: String) {
        message = text
        update(s.copy(lastUri = uri.toString()))
    }

    fun shutter() {
        panel = Panel.NONE
        if (recording) { controller.stopVideo(); return }
        // Ketukan kedua saat hitung mundur = batal.
        if (countdown > 0) { job?.cancel(); return }
        if (busy || !controller.ready) return
        val stillMode = mode == CamMode.PHOTO || mode == CamMode.PORTRAIT
        if (stillMode && PhotoQueue.pending + inFlight >= PhotoQueue.LIMIT) {
            message = "Masih menyimpan foto, tunggu sebentar"
            return
        }
        // Satu frame di mode cepat: shutter tidak perlu dikunci, jepretan bisa beruntun.
        val burst = s.fast && stillMode && s.timer == 0 &&
            (mode == CamMode.PORTRAIT || (!s.live && !s.night))
        fun queue(photo: PendingPhoto) = PhotoQueue.submit(photo) { result ->
            result.fold(
                { saved(it, "Tersimpan") },
                { message = if (it is OutOfMemoryError) "Memori tidak cukup, turunkan resolusi" else "Gagal menyimpan: ${it.message?.take(100)}" }
            )
        }
        fun flashScreen() = scope.launch { blink.snapTo(0.8f); blink.animateTo(0f, tween(160)) }
        if (burst) {
            if (inFlight >= 3) return
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            flashScreen()
            val shotMode = mode
            val settings = s
            inFlight++
            scope.launch {
                try {
                    queue(controller.takePhoto(shotMode, settings, screenRatio) {})
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    message = "Gagal: ${e.message?.take(100)}"
                } finally {
                    inFlight--
                }
            }
            return
        }
        if (inFlight > 0) return
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        busy = true
        job = scope.launch {
            try {
                for (t in s.timer downTo 1) { countdown = t; delay(1000) }
                countdown = 0
                val shotMode = mode
                when {
                    shotMode.isVideo -> {
                        recording = controller.startVideo(shotMode == CamMode.CINEMATIC) { uri ->
                            recording = false
                            if (uri != null) saved(uri, "Video tersimpan")
                            if (uri == null) message = "Rekaman gagal"
                        }
                    }
                    shotMode == CamMode.LIVE || (shotMode == CamMode.PHOTO && s.live) -> {
                        progress = "● LIVE, tahan diam"
                        saved(controller.takeLive(s, screenRatio), "Live Photo tersimpan")
                    }
                    else -> {
                        flashScreen()
                        queue(controller.takePhoto(shotMode, s, screenRatio) { progress = it })
                    }
                }
                Unit
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "Gagal: ${e.message?.take(100)}"
            } catch (e: OutOfMemoryError) {
                message = "Memori tidak cukup, turunkan resolusi"
            } finally {
                busy = false
                countdown = 0
                progress = null
            }
        }
    }

    val glass = remember(s.tier) { GlassEnv(s.tier, backdrop) }
    CompositionLocalProvider(LocalGlass provides glass) {
        BoxWithConstraints(
            Modifier.fillMaxSize().background(Color.Black)
                .onGloballyPositioned { screenRatio = it.size.height.toFloat() / it.size.width.coerceAtLeast(1) }
        ) {
            // ---------- viewfinder ----------
            val streamRatio = if (mode.isVideo) 16f / 9f else 4f / 3f
            val viewRatio = when (mode) {
                CamMode.CINEMATIC, CamMode.VIDEO -> 16f / 9f
                CamMode.PORTRAIT -> 4f / 3f
                else -> s.aspect.value
            }
            val full = viewRatio == null
            val depthMode = mode == CamMode.PORTRAIT || mode == CamMode.CINEMATIC
            val viewHeight = if (viewRatio == null) maxHeight else minOf(maxWidth * viewRatio, maxHeight)
            val top = if (full) 0.dp else (maxHeight - viewHeight) * 0.3f
            Box(
                Modifier.padding(top = top).fillMaxWidth().height(viewHeight).clipToBounds()
                    .onGloballyPositioned { previewPos = it.positionInRoot() }
            ) {
                AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                Box(
                    Modifier.fillMaxSize()
                        .pointerInput(streamRatio) {
                            detectTapGestures { o ->
                                if (panel != Panel.NONE) { panel = Panel.NONE; return@detectTapGestures }
                                focusPoint = o
                                // Preview memotong tengah gambar; ubah titik layar ke koordinat gambar penuh.
                                val w = size.width.toFloat()
                                val h = size.height.toFloat()
                                val imageW = if (h / w > streamRatio) h / streamRatio else w
                                val imageH = if (h / w > streamRatio) h else w * streamRatio
                                controller.focusAt(
                                    previewView.meteringPointFactory, o.x, o.y,
                                    (o.x + (imageW - w) / 2f) / imageW, (o.y + (imageH - h) / 2f) / imageH
                                )
                            }
                        }
                        .pointerInput(Unit) {
                            detectTransformGestures { _, _, change, _ ->
                                if (change != 1f) { cancelGlide(); setZoomNow(zoom * change) }
                            }
                        }
                )
                if (depthMode) LevelLine({ roll }, Modifier.fillMaxSize())
                // Kedip layar sebagai tanda foto diambil.
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = blink.value }.background(Color.Black))
                DrawCanvas(Modifier.fillMaxSize()) {
                    if (s.grid) for (i in 1..2) {
                        val c = Color.White.copy(0.28f)
                        drawLine(c, Offset(size.width * i / 3, 0f), Offset(size.width * i / 3, size.height), 1f)
                        drawLine(c, Offset(0f, size.height * i / 3), Offset(size.width, size.height * i / 3), 1f)
                    }
                    focusPoint?.let { f ->
                        val half = 36.dp.toPx()
                        drawRoundRect(
                            IosYellow, Offset(f.x - half, f.y - half), androidx.compose.ui.geometry.Size(half * 2, half * 2),
                            CornerRadius(10.dp.toPx()), Stroke(1.5.dp.toPx())
                        )
                    }
                }
            }

            // ---------- bar atas ----------
            if (depthMode) Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(horizontal = 40.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
            ) {
                fun toggle(p: Panel) { panel = if (panel == p) Panel.NONE else p }
                TopIcon(
                    when (s.flash) { FlashMode.OFF -> Icons.Default.FlashOff; FlashMode.AUTO -> Icons.Default.FlashAuto; else -> Icons.Default.FlashOn },
                    s.flash != FlashMode.OFF
                ) { update(s.copy(flash = s.flash.next())) }
                if (mode.isVideo) TopIcon(
                    Icons.Default.Vibration, controller.stabilizerActive == "EIS" || controller.stabilizerActive == "OIS", !locked
                ) {
                    val choices = controller.stabilizerChoices
                    if (choices.isEmpty()) message = "Stabilizer tidak didukung kamera ini"
                    else {
                        val next = choices[(choices.indexOf(s.stabilizer) + 1) % choices.size]
                        update(s.copy(stabilizer = next))
                        message = "Stabilizer: ${next.label}"
                    }
                }
                FrameBadge(
                    if (mode.isVideo) when (s.videoRes) { VideoRes.HD -> "720"; VideoRes.FHD -> "1080"; VideoRes.UHD -> "4K" }
                    else controller.resolutions.firstOrNull { it.toString() == s.resolution }?.let(::megapixels)?.replace(" ", "") ?: "AUTO"
                ) { if (!locked) toggle(Panel.RESOLUTION) }
                FrameBadge(if (mode.isVideo) "9:16" else "4:3") {
                    message = if (mode.isVideo) "Cinematic memakai rasio 9:16" else "Portrait memakai rasio 4:3"
                }
                TopIcon(if (s.timer == 0) Icons.Default.TimerOff else Icons.Default.Timer, s.timer != 0, !locked) { toggle(Panel.TIMER) }
                TopIcon(Icons.Default.Exposure, s.ev != 0f) { toggle(Panel.EXPOSURE) }
            } else Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
            ) {
                Pill(s.tier.label.uppercase(), s.tier == UiTier.PRO) { update(s.copy(tier = s.tier.next())) }
                Row(
                    Modifier.liquidGlass().padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TopIcon(
                        when (s.flash) { FlashMode.OFF -> Icons.Default.FlashOff; FlashMode.AUTO -> Icons.Default.FlashAuto; else -> Icons.Default.FlashOn },
                        s.flash != FlashMode.OFF
                    ) { update(s.copy(flash = s.flash.next())) }
                    if (mode == CamMode.PHOTO) {
                        TopIcon(if (s.live) Icons.Default.MotionPhotosOn else Icons.Default.MotionPhotosOff, s.live, !locked) {
                            update(s.copy(live = !s.live, hdr = false, night = false))
                        }
                    }
                    Column(
                        Modifier.tap { panel = if (panel == Panel.EXPOSURE) Panel.NONE else Panel.EXPOSURE }.padding(horizontal = 10.dp, vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        val c = if (s.ev != 0f) IosYellow else Color.White
                        Text((if (s.ev > 0) "+" else "") + String.format("%.1f", s.ev), color = c, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text("EV", color = c, fontSize = 9.sp)
                    }
                    if (mode == CamMode.PHOTO) {
                        Text(
                            "HDR", color = if (s.hdr) IosYellow else Color.White.copy(0.6f), fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.tap(!locked) { update(s.copy(hdr = !s.hdr, night = false, live = false)) }.padding(10.dp)
                        )
                    }
                }
                val quality = if (mode.isVideo) "${s.videoRes.label} · ${spec.fps}"
                else if (s.fast && s.resolution == null) "CEPAT"
                else controller.resolutions.let { list -> (list.firstOrNull { it.toString() == s.resolution } ?: list.firstOrNull())?.let(::megapixels) ?: "MAX" }
                Pill(quality, false) { if (!locked) panel = if (panel == Panel.RESOLUTION) Panel.NONE else Panel.RESOLUTION }
            }

            // ---------- kontrol bawah ----------
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ZoomControl(
                    { zoom }, controller.minZoom, controller.maxZoom, plain = depthMode,
                    onTouch = { cancelGlide() }, onSet = { setZoomNow(it) }, onGlide = { glideZoom(it) }
                )
                when (panel) {
                    Panel.EXPOSURE -> SliderCard(
                        "Eksposur (±)", String.format("%+.1f EV", s.ev), s.ev,
                        controller.evMin..controller.evMax, { update(s.copy(ev = Math.round(it * 10f) / 10f)) }
                    ) { Text("Reset", color = Color.White, fontSize = 12.sp, modifier = Modifier.tap { update(s.copy(ev = 0f)) }) }
                    Panel.FILTER -> ChipStrip(Filter.entries, s.filter, { it.label }) { update(s.copy(filter = it)) }
                    Panel.ASPECT -> ChipStrip(Aspect.entries, s.aspect, { it.label }) { update(s.copy(aspect = it)) }
                    Panel.TIMER -> ChipStrip(listOf(0, 3, 5, 10), s.timer, { if (it == 0) "Mati" else "$it dtk" }) { update(s.copy(timer = it)) }
                    Panel.RESOLUTION -> if (mode.isVideo) {
                        ChipStrip(VideoRes.entries, s.videoRes, { it.label }) { if (!locked) update(s.copy(videoRes = it)) }
                        ChipStrip(if (mode == CamMode.CINEMATIC) listOf(24, 30) else listOf(24, 30, 60), spec.fps, { "$it fps" }) {
                            if (!locked) update(if (mode == CamMode.CINEMATIC) s.copy(cineFps = it) else s.copy(fps = it))
                        }
                    } else {
                        val list = controller.resolutions
                        ChipStrip(list, list.firstOrNull { it.toString() == s.resolution } ?: list.firstOrNull().takeIf { !s.fast },
                            { "${megapixels(it)} · ${it.width}×${it.height}" }) {
                            // Ketuk ulang pilihan aktif untuk kembali ke otomatis.
                            if (!locked) update(s.copy(resolution = if (it.toString() == s.resolution) null else it.toString()))
                        }
                    }
                    else -> if (depthMode && panel == Panel.NONE) {
                        ApertureCard(
                            Aperture.label(s.aperture), Aperture.toSlider(s.aperture), s.engine.label, s.depth,
                            onValue = { update(s.copy(aperture = Aperture.fromSlider(it), depth = true)) },
                            onEngine = { if (!locked) update(s.copy(engine = s.engine.next())) },
                            onDepth = { update(s.copy(depth = !s.depth)) },
                        )
                    } else if (panel == Panel.NONE && !mode.isVideo && s.filter != Filter.ASLI) {
                        ChipStrip(Filter.entries, s.filter, { it.label }) { update(s.copy(filter = it)) }
                    }
                }

                Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                    Box(Modifier.align(Alignment.Center)) {
                        Shutter(mode, recording, recording || countdown > 0 || (controller.ready && !busy), glassRing = depthMode) { shutter() }
                    }
                    if (depthMode) Box(Modifier.align(Alignment.CenterStart)) {
                        PhotoShortcut(!locked) { mode = CamMode.PHOTO; panel = Panel.NONE }
                    }
                    Box(Modifier.align(Alignment.CenterEnd)) {
                        RoundButton(Icons.Default.Apps, "Opsi") { panel = if (panel == Panel.OPTIONS) Panel.NONE else Panel.OPTIONS }
                    }
                }

                ModeDock(
                    mode, !locked,
                    onMode = { if (!locked) { mode = it; panel = Panel.NONE } },
                    leading = {
                        Box(
                            Modifier.size(56.dp).clip(CircleShape).background(Color.White.copy(0.12f))
                                .border(1.dp, Color.White.copy(0.3f), CircleShape)
                                .tap { openMedia(ctx, s.lastUri) },
                            contentAlignment = Alignment.Center
                        ) {
                            val t = thumbnail
                            if (t != null) Image(t.asImageBitmap(), "Galeri", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            else Icon(Icons.Default.PhotoLibrary, "Galeri", tint = Color.White)
                        }
                    },
                    trailing = {
                        RoundButton(Icons.Default.Cameraswitch, "Ganti kamera", !locked) { front = !front }
                    },
                )
            }

            // ---------- panel opsi ----------
            if (panel == Panel.OPTIONS) {
                val options = buildList {
                    fun onOff(b: Boolean) = if (b) "Nyala" else "Mati"
                    add(Option(if (s.flash == FlashMode.OFF) Icons.Default.FlashOff else Icons.Default.FlashOn, "FLASH", s.flash.label, s.flash != FlashMode.OFF) {
                        update(s.copy(flash = s.flash.next()))
                    })
                    if (mode == CamMode.PHOTO) add(Option(Icons.Default.MotionPhotosOn, "LIVE", onOff(s.live), s.live) {
                        if (!locked) update(s.copy(live = !s.live, hdr = false, night = false))
                    })
                    if (mode == CamMode.PHOTO || mode == CamMode.LIVE) add(Option(Icons.Default.AspectRatio, "ASPECT", s.aspect.label, s.aspect != Aspect.R4_3) { panel = Panel.ASPECT })
                    add(Option(Icons.Default.Timer, "TIMER", if (s.timer == 0) "Mati" else "${s.timer} dtk", s.timer != 0) { panel = Panel.TIMER })
                    add(Option(Icons.Default.Exposure, "EXPOSURE", String.format("%+.1f", s.ev), s.ev != 0f) { panel = Panel.EXPOSURE })
                    if (!mode.isVideo) add(Option(Icons.Default.FilterVintage, "FILTER", s.filter.label, s.filter != Filter.ASLI) { panel = Panel.FILTER })
                    if (mode == CamMode.PHOTO) {
                        add(Option(Icons.Default.Bedtime, "NIGHT MODE", onOff(s.night), s.night) {
                            if (!locked) update(s.copy(night = !s.night, hdr = false, live = false))
                        })
                        add(Option(Icons.Default.HdrOn, "HDR", if (!s.hdr) "Mati" else if (s.fast) "Instan" else "3-shot", s.hdr) {
                            if (!locked) update(s.copy(hdr = !s.hdr, night = false, live = false))
                        })
                    }
                    if (mode == CamMode.PHOTO || mode == CamMode.PORTRAIT) add(Option(Icons.Default.Image, "FORMAT", if (s.format == PhotoFormat.JPG) "JPG" else "HEIF", s.format == PhotoFormat.HEIF) {
                        update(s.copy(format = s.format.next()))
                    })
                    if (mode.isVideo) add(Option(Icons.Default.Vibration, "STABILIZER",
                        if (s.stabilizer == Stabilizer.AUTO && controller.stabilizerChoices.isNotEmpty()) "Auto · ${controller.stabilizerActive}" else controller.stabilizerActive,
                        controller.stabilizerActive == "EIS" || controller.stabilizerActive == "OIS") {
                        val choices = controller.stabilizerChoices
                        if (!locked && choices.isNotEmpty()) update(s.copy(stabilizer = choices[(choices.indexOf(s.stabilizer) + 1) % choices.size]))
                    })
                    if (mode == CamMode.PHOTO || mode == CamMode.PORTRAIT) add(Option(Icons.Default.Speed, "CEPAT", onOff(s.fast), s.fast) {
                        if (!locked) update(s.copy(fast = !s.fast))
                    })
                    if (mode == CamMode.PHOTO || mode == CamMode.PORTRAIT) add(Option(Icons.Default.Grain, "NOISE", s.noise.label, s.noise != NoiseMode.OFF) {
                        if (!locked) update(s.copy(noise = s.noise.next()))
                    })
                    if (!mode.isVideo) {
                        add(Option(Icons.Default.PhoneIphone, "LOOK IP13", onOff(s.iphoneLook), s.iphoneLook) {
                            if (!locked) update(s.copy(iphoneLook = !s.iphoneLook))
                        })
                        add(Option(Icons.Default.Info, "EXIF IP13", onOff(s.iphoneExif), s.iphoneExif) {
                            if (!locked) update(s.copy(iphoneExif = !s.iphoneExif))
                        })
                    }
                    if (mode == CamMode.CINEMATIC) add(Option(Icons.Default.BlurOn, "BOKEH VIDEO", onOff(s.videoBokeh), s.videoBokeh) {
                        if (!locked) update(s.copy(videoBokeh = !s.videoBokeh))
                    })
                    if (mode == CamMode.PORTRAIT || mode == CamMode.CINEMATIC) add(Option(Icons.Default.Face, "LACAK WAJAH", onOff(s.faceTrack), s.faceTrack) {
                        update(s.copy(faceTrack = !s.faceTrack))
                    })
                    add(Option(Icons.Default.HighQuality, "RESOLUSI", if (mode.isVideo) s.videoRes.label else "Pilih", false) { if (!locked) panel = Panel.RESOLUTION })
                    add(Option(Icons.Default.GridOn, "GRID", onOff(s.grid), s.grid) { update(s.copy(grid = !s.grid)) })
                    add(Option(Icons.Default.BlurOn, "TAMPILAN", s.tier.label, s.tier == UiTier.PRO) { update(s.copy(tier = s.tier.next())) })
                    add(Option(Icons.Default.Settings, "PENGATURAN", "Developer · Update", false) { panel = Panel.NONE; showSettings = true })
                }
                OptionsSheet(options, Modifier.align(Alignment.BottomCenter).navigationBarsPadding()) { panel = Panel.NONE }
            }

            // ---------- status ----------
            val status = when {
                recording -> "● %02d:%02d".format(seconds / 60, seconds % 60)
                else -> progress ?: PhotoQueue.pending.takeIf { it > 0 }?.let { "Menyimpan $it foto…" }
            }
            status?.let {
                Text(
                    it, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 66.dp)
                        .clip(CircleShape).background(if (recording) IosRed else Color.Black.copy(0.6f))
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
            if (countdown > 0) {
                Text("$countdown", color = Color.White, fontSize = 120.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.Center))
            }
            (message ?: controller.problem)?.let {
                Text(
                    it, color = Color.White, fontSize = 14.sp,
                    modifier = Modifier.align(Alignment.Center).padding(32.dp).clip(RoundedCornerShape(20.dp))
                        .background(Color.Black.copy(0.7f)).padding(horizontal = 20.dp, vertical = 12.dp)
                )
            }
            if (!granted) {
                Box(Modifier.align(Alignment.Center)) { Pill("Izinkan akses kamera", true) { permissions.launch(wanted) } }
            }
            if (showSettings) SettingsScreen(controller.lensReport) { showSettings = false }
            if (showNotice && granted) OfficialNotice { showNotice = false; store.markNoticeSeen() }
        }
    }
}

@Composable
private fun Pill(text: String, active: Boolean, onClick: () -> Unit) {
    Text(
        text, color = if (active) IosYellow else Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.jellyTap(onClick = onClick).liquidGlass().padding(horizontal = 14.dp, vertical = 10.dp)
    )
}

@Composable
private fun TopIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, active: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Box(Modifier.size(40.dp).tap(enabled, onClick), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = if (active) IosYellow else Color.White, modifier = Modifier.size(22.dp))
    }
}

private fun openMedia(ctx: Context, uri: String?) {
    val intent = if (uri == null) Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY)
    else Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { ctx.startActivity(intent) }
}

/** Salin preview ke bitmap 1/6 ukuran hingga sekitar 25 kali per detik (hanya mode Pro). */
private suspend fun captureBackdrop(
    view: PreviewView, filter: Filter, position: () -> Offset, out: MutableState<Backdrop?>,
) {
    val div = 6
    val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        if (filter != Filter.ASLI) colorFilter = ColorMatrixColorFilter(filter.matrix())
    }
    // Dua bitmap bergantian agar yang sedang digambar tidak ditimpa.
    val buffers = arrayOfNulls<Bitmap>(2)
    var raw: Bitmap? = null
    var i = 0
    while (true) {
        delay(40)
        val texture = (0 until view.childCount).map { view.getChildAt(it) }.filterIsInstance<TextureView>().firstOrNull() ?: continue
        if (!texture.isAvailable || view.width < div || view.height < div || texture.width < div || texture.height < div) continue
        val rw = texture.width / div
        val rh = texture.height / div
        val source = raw?.takeIf { it.width == rw && it.height == rh }
            ?: Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888).also { raw = it }
        texture.getBitmap(source)
        val w = view.width / div
        val h = view.height / div
        i = 1 - i
        val target = buffers[i]?.takeIf { it.width == w && it.height == h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { buffers[i] = it }
        target.eraseColor(android.graphics.Color.BLACK)
        Canvas(target).apply {
            scale(1f / div, 1f / div)
            translate(texture.left.toFloat(), texture.top.toFloat())
            concat(texture.matrix)
            drawBitmap(source, null, RectF(0f, 0f, texture.width.toFloat(), texture.height.toFloat()), paint)
        }
        val p = position()
        out.value = Backdrop(target, p.x, p.y, view.width.toFloat(), view.height.toFloat())
    }
}
