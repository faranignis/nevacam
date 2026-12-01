package com.nevaglass.cam.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nevaglass.cam.core.ZoomMath
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Kontrol zoom ala iPhone: deretan titik lensa. Ketuk = meluncur halus ke lensa itu;
 * geser = roda melingkar muncul dan zoom ikut berputar mulus melewati semua lensa.
 */
@Composable
fun ZoomControl(
    zoom: () -> Float, min: Float, max: Float, plain: Boolean = false,
    onTouch: () -> Unit, onSet: (Float) -> Unit, onGlide: (Float) -> Unit,
) {
    var dragging by remember { mutableStateOf(false) }
    var showWheel by remember { mutableStateOf(false) }
    LaunchedEffect(dragging) {
        if (dragging) showWheel = true else { delay(900); showWheel = false }
    }
    val wheelAlpha by animateFloatAsState(if (showWheel) 1f else 0f, label = "wheel")
    val stops = remember(min, max) { ZoomMath.stops(min, max) }
    val ticks = remember(min, max) { ZoomMath.ticks(min, max) }
    val measurer = rememberTextMeasurer()
    val z = zoom()

    Box(
        Modifier.fillMaxWidth().height(64.dp)
            .pointerInput(min, max) {
                val pxPerLn = 300.dp.toPx() * ZoomMath.RAD_PER_LN
                detectHorizontalDragGestures(
                    onDragStart = { dragging = true; onTouch() },
                    onDragEnd = { dragging = false; onSet(ZoomMath.snap(zoom(), stops)) },
                    onDragCancel = { dragging = false },
                ) { change, dx ->
                    change.consume()
                    onSet(ZoomMath.scrub(zoom(), dx, pxPerLn, min, max))
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (wheelAlpha < 0.99f) {
            val nearest = stops.minByOrNull { abs(it - z) } ?: 1f
            Row(Modifier.graphicsLayer { alpha = 1f - wheelAlpha }, verticalAlignment = Alignment.CenterVertically) {
                stops.forEach { s ->
                    val sel = s == nearest
                    Box(
                        Modifier.padding(horizontal = 4.dp).size(if (sel) 42.dp else 36.dp).clip(CircleShape)
                            .background(Color.Black.copy(if (plain) 0f else if (sel) 0.55f else 0.22f))
                            .tap(wheelAlpha < 0.05f) { onTouch(); onGlide(s) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (sel) decimal(z) + "×" else decimal(s),
                            color = if (sel) IosYellow else Color.White,
                            fontSize = if (sel) 14.sp else 13.sp, fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
        if (wheelAlpha > 0.01f) {
            Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = wheelAlpha }) {
                val r = 300.dp.toPx()
                val cx = size.width / 2f
                val cy = 6.dp.toPx() + r
                val current = zoom()
                val labelStyle = TextStyle(color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                ticks.forEach { t ->
                    val a = ZoomMath.angle(t.zoom, current)
                    if (abs(a) > 0.62f) return@forEach
                    val len = (if (t.major) 14.dp else 7.dp).toPx()
                    val fade = (1f - abs(a) / 0.62f).coerceIn(0f, 1f)
                    val sx = cx + r * sin(a)
                    val sy = cy - r * cos(a)
                    val ex = cx + (r - len) * sin(a)
                    val ey = cy - (r - len) * cos(a)
                    drawLine(
                        Color.White.copy(fade * if (t.major) 0.95f else 0.6f), Offset(sx, sy), Offset(ex, ey),
                        strokeWidth = (if (t.major) 2f else 1.2f).dp.toPx()
                    )
                    if (t.major && abs(a) > 0.1f) {
                        val lr = r - len - 12.dp.toPx()
                        val layout = measurer.measure(decimal(t.zoom), labelStyle)
                        drawText(
                            layout, topLeft = Offset(cx + lr * sin(a) - layout.size.width / 2f, cy - lr * cos(a) - layout.size.height / 2f),
                            alpha = fade
                        )
                    }
                }
                // Penanda tengah + nilai zoom saat ini.
                drawLine(IosYellow, Offset(cx, 2.dp.toPx()), Offset(cx, 22.dp.toPx()), strokeWidth = 2.5f.dp.toPx())
                val value = measurer.measure(decimal(current) + "×", TextStyle(color = IosYellow, fontSize = 15.sp, fontWeight = FontWeight.Bold))
                drawText(value, topLeft = Offset(cx - value.size.width / 2f, 30.dp.toPx()))
            }
        }
    }
}
