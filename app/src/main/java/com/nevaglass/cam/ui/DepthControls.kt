package com.nevaglass.cam.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/** Kartu bukaan lensa: angka f di kiri, chip mesin dan DEPTH di kanan, slider di bawah. */
@Composable
fun ApertureCard(
    label: String, value: Float, engine: String, depth: Boolean,
    onValue: (Float) -> Unit, onEngine: () -> Unit, onDepth: () -> Unit,
) {
    Column(Modifier.padding(horizontal = 18.dp).fillMaxWidth().liquidGlass(22.dp).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("ƒ/" + label.removePrefix("f/"), color = IosYellow, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f))
            Chip("$engine ▾", IosYellow, onEngine)
            Spacer(Modifier.width(8.dp))
            Chip("DEPTH", if (depth) Color.White else Color.White.copy(0.4f), onDepth)
        }
        PillSlider(value, onValue)
    }
}

@Composable
private fun Chip(text: String, color: Color, onClick: () -> Unit) {
    Text(
        text, color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.jellyTap(onClick = onClick).clip(CircleShape).background(Color.White.copy(0.1f))
            .border(0.5.dp, Color.White.copy(0.28f), CircleShape).padding(horizontal = 13.dp, vertical = 7.dp)
    )
}

@Composable
private fun PillSlider(value: Float, onValue: (Float) -> Unit) {
    val change by rememberUpdatedState(onValue)
    Canvas(
        Modifier.fillMaxWidth().height(42.dp)
            .semantics {
                contentDescription = "Bukaan lensa"
                progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f)
                setProgress { change(it.coerceIn(0f, 1f)); true }
            }
            .pointerInput(Unit) {
                val half = 18.dp.toPx()
                detectTapGestures { change(((it.x - half) / (size.width - 2 * half)).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                val half = 18.dp.toPx()
                detectHorizontalDragGestures { event, _ ->
                    event.consume()
                    change(((event.position.x - half) / (size.width - 2 * half)).coerceIn(0f, 1f))
                }
            }
    ) {
        val thumb = Size(36.dp.toPx(), 26.dp.toPx())
        val y = size.height / 2f
        val x = thumb.width / 2f + value.coerceIn(0f, 1f) * (size.width - thumb.width)
        val line = 5.dp.toPx()
        drawLine(Color.White.copy(0.25f), Offset(line / 2, y), Offset(size.width - line / 2, y), line, StrokeCap.Round)
        drawLine(IosYellow, Offset(line / 2, y), Offset(x, y), line, StrokeCap.Round)
        drawRoundRect(Color(0xFFF2F2F7), Offset(x - thumb.width / 2, y - thumb.height / 2), thumb, CornerRadius(thumb.height / 2))
    }
}

/** Ikon bingkai sudut berisi teks, misalnya "1080" atau "9:16". */
@Composable
fun FrameBadge(text: String, onClick: () -> Unit) {
    Box(Modifier.size(42.dp).tap(onClick = onClick), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(32.dp)) {
            val arm = 8.dp.toPx()
            val s = 1.8.dp.toPx()
            for (cx in listOf(0f, size.width)) for (cy in listOf(0f, size.height)) {
                val dx = if (cx == 0f) arm else -arm
                val dy = if (cy == 0f) arm else -arm
                drawLine(Color.White, Offset(cx, cy), Offset(cx + dx, cy), s, StrokeCap.Round)
                drawLine(Color.White, Offset(cx, cy), Offset(cx, cy + dy), s, StrokeCap.Round)
            }
        }
        Text(text, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}

/** Tombol bulat kuning di kiri shutter: kembali ke mode Photo. */
@Composable
fun PhotoShortcut(enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(56.dp).jellyTap(enabled, onClick).liquidGlass(), contentAlignment = Alignment.Center) {
        Icon(Icons.Default.PhotoCamera, "Mode foto", tint = IosYellow, modifier = Modifier.size(25.dp))
    }
}

/** Garis waterpas di tengah viewfinder; [roll] dalam derajat, kuning saat lurus. */
@Composable
fun LevelLine(roll: () -> Float, modifier: Modifier) {
    Canvas(modifier) {
        val r = roll()
        val level = abs(r) < 1f
        val half = 50.dp.toPx()
        val tick = 18.dp.toPx()
        val s = 1.5.dp.toPx()
        val faint = Color.White.copy(0.45f)
        drawLine(faint, Offset(center.x - half - tick - 6.dp.toPx(), center.y), Offset(center.x - half - 6.dp.toPx(), center.y), s)
        drawLine(faint, Offset(center.x + half + 6.dp.toPx(), center.y), Offset(center.x + half + tick + 6.dp.toPx(), center.y), s)
        rotate(-r) {
            drawLine(if (level) IosYellow else Color.White, Offset(center.x - half, center.y), Offset(center.x + half, center.y), s)
        }
    }
}
