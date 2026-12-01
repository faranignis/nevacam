package com.nevaglass.cam.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nevaglass.cam.config.CamMode
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val ID = Locale("id", "ID")
fun decimal(v: Float): String = String.format(ID, "%.1f", v).removeSuffix(",0")

@Composable
fun RoundButton(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(56.dp).jellyTap(enabled, onClick).liquidGlass(),
        contentAlignment = Alignment.Center
    ) { Icon(icon, label, tint = Color.White, modifier = Modifier.size(26.dp)) }
}

@Composable
fun ZoomRow(zoom: Float, min: Float, max: Float, onZoom: (Float) -> Unit) {
    val stops = buildList {
        if (min < 0.95f) add(min)
        listOf(1f, 2f, 3f, 5f).forEach { if (it == 1f || it <= max + 0.01f) add(it) }
    }
    val nearest = stops.minByOrNull { abs(it - zoom) } ?: 1f
    Row(verticalAlignment = Alignment.CenterVertically) {
        stops.forEach { s ->
            val sel = s == nearest
            Box(
                Modifier.padding(horizontal = 4.dp).size(if (sel) 42.dp else 36.dp).clip(CircleShape)
                    .background(Color.Black.copy(if (sel) 0.55f else 0.22f)).tap { onZoom(s) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (sel) decimal(zoom) + "×" else decimal(s),
                    color = if (sel) IosYellow else Color.White, fontSize = if (sel) 14.sp else 13.sp, fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

/** Deretan pilihan geser di dalam satu kapsul kaca (filter, rasio, timer, resolusi). */
@Composable
fun <T> ChipStrip(items: List<T>, selected: T?, label: (T) -> String, onPick: (T) -> Unit) {
    Box(Modifier.padding(horizontal = 24.dp).liquidGlass()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items.forEach { item ->
                val sel = item == selected
                Text(
                    label(item), color = if (sel) IosYellow else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(CircleShape)
                        .background(Color.White.copy(if (sel) 0.18f else 0f))
                        .border(0.5.dp, Color.White.copy(0.2f), CircleShape)
                        .tap { onPick(item) }.padding(horizontal = 14.dp, vertical = 9.dp)
                )
            }
        }
    }
}

@Composable
fun SliderCard(
    title: String, valueLabel: String, value: Float, range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit, footer: @Composable () -> Unit = {},
) {
    Column(Modifier.padding(horizontal = 24.dp).fillMaxWidth().liquidGlass(24.dp).padding(horizontal = 18.dp, vertical = 10.dp)) {
        Row {
            Text(title, color = Color.White.copy(0.8f), fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(valueLabel, color = IosYellow, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Slider(
            value.coerceIn(range.start, range.endInclusive), onChange, valueRange = range,
            modifier = Modifier.height(32.dp),
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = IosYellow, inactiveTrackColor = Color.White.copy(0.25f)),
        )
        footer()
    }
}

/** Carousel mode ala iPhone: mode aktif selalu di tengah; ketuk atau geser untuk pindah. */
@Composable
fun ModeCarousel(mode: CamMode, enabled: Boolean, modifier: Modifier, onMode: (CamMode) -> Unit) {
    val item = 104.dp
    val current by rememberUpdatedState(mode)
    val pick by rememberUpdatedState(onMode)
    BoxWithConstraints(
        modifier.height(56.dp).liquidGlass().clipToBounds().pointerInput(enabled) {
            var total = 0f
            detectHorizontalDragGestures(
                onDragStart = { total = 0f },
                onDragEnd = {
                    if (enabled && abs(total) > 40f) {
                        val steps = (abs(total) / (item.toPx() * 0.7f)).roundToInt().coerceAtLeast(1)
                        val next = current.ordinal + if (total < 0) steps else -steps
                        pick(CamMode.entries[next.coerceIn(0, CamMode.entries.lastIndex)])
                    }
                },
            ) { change, dx -> change.consume(); total += dx }
        }
    ) {
        val offset by animateDpAsState((maxWidth - item) / 2 - item * mode.ordinal, label = "mode")
        Row(
            Modifier.wrapContentWidth(Alignment.Start, unbounded = true).offset(x = offset).fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CamMode.entries.forEach { m ->
                val sel = m == mode
                Box(
                    Modifier.width(item).height(46.dp).clip(RoundedCornerShape(50))
                        .background(Color.White.copy(if (sel) 0.2f else 0f)).tap(enabled) { onMode(m) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        m.label, color = if (sel) IosYellow else Color.White, fontSize = 13.sp,
                        fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
fun Shutter(mode: CamMode, recording: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val inner by animateDpAsState(if (recording) 32.dp else 64.dp, label = "inner")
    val corner by animateDpAsState(if (recording) 8.dp else 32.dp, label = "corner")
    Box(
        Modifier.size(82.dp).jellyTap(enabled, onClick).border(4.dp, Color.White.copy(if (enabled) 0.9f else 0.35f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(inner).clip(RoundedCornerShape(corner))
                .background((if (mode.isVideo) IosRed else Color.White).copy(if (enabled) 1f else 0.4f))
        )
    }
}

class Option(val icon: ImageVector, val label: String, val value: String, val active: Boolean, val onClick: () -> Unit)

/** Panel opsi 3 kolom dari tombol titik-titik. */
@Composable
fun OptionsSheet(options: List<Option>, modifier: Modifier, onClose: () -> Unit) {
    Column(
        modifier.fillMaxWidth().padding(10.dp).liquidGlass(40.dp).tap {}.padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.width(80.dp).height(24.dp).tap(onClick = onClose),
            contentAlignment = Alignment.Center
        ) { Box(Modifier.width(48.dp).height(5.dp).clip(CircleShape).background(Color.White.copy(0.45f))) }
        options.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                row.forEach { o ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier.size(64.dp).jellyTap(onClick = o.onClick).clip(CircleShape)
                                .background(Color.Black.copy(0.55f)),
                            contentAlignment = Alignment.Center
                        ) { Icon(o.icon, o.label, tint = if (o.active) IosYellow else Color.White, modifier = Modifier.size(28.dp)) }
                        Spacer(Modifier.height(5.dp))
                        Text(o.label, color = Color.White, fontSize = 11.sp, letterSpacing = 1.sp, maxLines = 1)
                        Text(o.value, color = if (o.active) IosYellow else Color.White.copy(0.55f), fontSize = 10.sp, maxLines = 1)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
