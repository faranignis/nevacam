package com.nevaglass.cam.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nevaglass.cam.config.CamMode
import com.nevaglass.cam.config.UiTier
import com.nevaglass.cam.core.DockLayout
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Jarak kapsul dari tepi layar saat diam: memberi tempat untuk tombol kiri dan kanan. */
private val SIDE_INSET = 84.dp

/**
 * Dock mode ala iPhone. Saat diam: kapsul gelap dengan lensa kaca di tengah.
 * Saat digeser: kapsul dan tombol samping memudar, label melebar selebar layar mengikuti jari,
 * dan lensa membesar serta memperbesar teks di dalamnya. Mode berganti saat jari dilepas.
 */
@Composable
fun ModeDock(
    mode: CamMode, enabled: Boolean, onMode: (CamMode) -> Unit,
    leading: @Composable () -> Unit, trailing: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val haptic = LocalHapticFeedback.current
    val pro = LocalGlass.current.tier == UiTier.PRO
    val scope = rememberCoroutineScope()

    val style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp, color = Color.White)
    val labels = remember(density) { CamMode.entries.map { measurer.measure(it.label, style, maxLines = 1) } }
    val layout = remember(labels) {
        DockLayout(FloatArray(labels.size) { labels[it].size.width.toFloat() }, with(density) { 30.dp.toPx() })
    }

    val scroll = remember(layout) { Animatable(layout.centers[mode.ordinal]) }
    var dragging by remember { mutableStateOf(false) }
    val press by animateFloatAsState(
        if (dragging) 1f else 0f, spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow), label = "dock"
    )
    val current by rememberUpdatedState(mode)
    val pick by rememberUpdatedState(onMode)
    val settle = spring<Float>(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 0.5f)

    LaunchedEffect(enabled) { if (!enabled) dragging = false }
    LaunchedEffect(mode, layout, dragging) {
        if (!dragging) scroll.animateTo(layout.centers[mode.ordinal], settle)
    }

    Box(Modifier.fillMaxWidth().height(64.dp), contentAlignment = Alignment.Center) {
        // Latar kapsul, memudar saat digeser.
        Box(
            Modifier.padding(horizontal = SIDE_INSET).fillMaxWidth().height(54.dp)
                .graphicsLayer { alpha = (1f - press).coerceIn(0f, 1f) }.liquidGlass()
        )
        Canvas(
            Modifier.fillMaxSize()
                .semantics { contentDescription = "Mode ${mode.label}. Ketuk atau geser untuk ganti." }
                .pointerInput(enabled, layout) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { tap ->
                        val fromCenter = tap.x - size.width / 2f
                        if (abs(fromCenter) <= size.width / 2f - SIDE_INSET.toPx()) {
                            val target = CamMode.entries[layout.nearest(scroll.value + fromCenter)]
                            if (target != current) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                pick(target)
                            }
                        }
                    }
                }
                .pointerInput(enabled, layout) {
                    if (!enabled) return@pointerInput
                    val velocity = VelocityTracker()
                    var position = 0f
                    var hovered = 0
                    fun release(fling: Float) {
                        // Lemparan cepat meneruskan geseran beberapa mode.
                        val target = layout.nearest(position - fling * 0.1f)
                        scope.launch {
                            scroll.animateTo(layout.centers[target], settle, initialVelocity = -fling)
                            pick(CamMode.entries[target])
                            dragging = false
                        }
                    }
                    detectHorizontalDragGestures(
                        onDragStart = {
                            velocity.resetTracking()
                            position = scroll.value
                            hovered = layout.nearest(position)
                            dragging = true
                        },
                        onDragEnd = { release(velocity.calculateVelocity().x) },
                        onDragCancel = { release(0f) },
                    ) { change, dx ->
                        change.consume()
                        velocity.addPosition(change.uptimeMillis, change.position)
                        position = (position - dx).coerceIn(layout.first, layout.last)
                        val over = layout.nearest(position)
                        if (over != hovered) {
                            hovered = over
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        val next = position
                        scope.launch { scroll.snapTo(next) }
                    }
                }
        ) {
            val p = press.coerceIn(0f, 1f)
            val x = scroll.value
            val middle = center
            val inset = SIDE_INSET.toPx() * (1f - p)
            val visible = rounded(Rect(inset, 0f, size.width - inset, size.height))
            val lensWidth = layout.widthAt(x) + (32.dp + 10.dp * p).toPx()
            val lensHeight = (44.dp + 12.dp * p).toPx()
            val lensRect = Rect(
                middle.x - lensWidth / 2f, middle.y - lensHeight / 2f,
                middle.x + lensWidth / 2f, middle.y + lensHeight / 2f
            )
            val lens = rounded(lensRect)

            fun DrawScope.words(color: Color, shift: Float = 0f, alpha: Float = 1f) {
                labels.forEachIndexed { i, text ->
                    val left = middle.x + layout.centers[i] - x - text.size.width / 2f + shift
                    if (left < size.width && left + text.size.width > 0f) {
                        drawText(text, color, Offset(left, middle.y - text.size.height / 2f), alpha)
                    }
                }
            }

            // Badan lensa kaca.
            val corner = CornerRadius(lensHeight / 2f)
            drawRoundRect(
                Brush.verticalGradient(
                    listOf(Color.White.copy(0.22f), Color.White.copy(0.12f), Color.White.copy(0.16f)),
                    startY = lensRect.top, endY = lensRect.bottom
                ),
                lensRect.topLeft, Size(lensWidth, lensHeight), corner
            )

            // Teks di luar lensa: putih.
            clipPath(visible) { clipPath(lens, ClipOp.Difference) { words(Color.White) } }

            // Teks di dalam lensa: kuning dan sedikit membesar.
            clipPath(lens) {
                scale(1.04f + 0.1f * p, middle) { words(IosYellow) }
                // Pro: semburat warna di tepi lensa saat bergerak, seperti pembiasan kaca.
                if (pro && p > 0.01f) {
                    val edge = 14.dp.toPx()
                    val split = 3.dp.toPx() * p
                    listOf(lensRect.left, lensRect.right - edge).forEach { from ->
                        clipRect(from, lensRect.top, from + edge, lensRect.bottom) {
                            scale(1.04f + 0.22f * p, middle) {
                                words(IosRed, -split, 0.7f * p)
                                words(Color(0xFF34C759), split, 0.7f * p)
                            }
                        }
                    }
                }
            }

            // Garis tepi lensa: lebih terang di atas.
            drawRoundRect(
                Brush.verticalGradient(
                    listOf(Color.White.copy(0.55f), Color.White.copy(0.12f), Color.White.copy(0.3f)),
                    startY = lensRect.top, endY = lensRect.bottom
                ),
                lensRect.topLeft, Size(lensWidth, lensHeight), corner, style = Stroke(1.dp.toPx())
            )
        }
        Box(Modifier.align(Alignment.CenterStart).padding(start = 18.dp).graphicsLayer { alpha = (1f - press).coerceIn(0f, 1f) }) { leading() }
        Box(Modifier.align(Alignment.CenterEnd).padding(end = 18.dp).graphicsLayer { alpha = (1f - press).coerceIn(0f, 1f) }) { trailing() }
    }
}

private fun rounded(r: Rect) = Path().apply { addRoundRect(RoundRect(r, CornerRadius(r.height / 2f))) }
