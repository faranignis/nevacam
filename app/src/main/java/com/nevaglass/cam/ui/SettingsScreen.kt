package com.nevaglass.cam.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.nevaglass.cam.update.REPO_URL
import com.nevaglass.cam.update.UpdateResult
import com.nevaglass.cam.update.checkForUpdate
import kotlinx.coroutines.launch

/** Layar Pengaturan: kartu developer dan menu pembaruan. */
@Composable
fun SettingsScreen(lensReport: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val info = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull() }
    val version = info?.versionName ?: "?"
    val code = info?.longVersionCode ?: 0L
    val icon = remember {
        runCatching { ctx.packageManager.getApplicationIcon(ctx.packageName).toBitmap(160, 160).asImageBitmap() }.getOrNull()
    }
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<UpdateResult?>(null) }
    fun open(url: String) { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }

    Box(Modifier.fillMaxSize().background(Color.Black.copy(0.94f)).clickable(remember { MutableInteractionSource() }, null) {}) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Pengaturan", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Box(Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(0.14f)).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Close, "Tutup", tint = Color.White)
                }
            }
            Spacer(Modifier.height(20.dp))

            // ---------- kartu developer ----------
            SettingsCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (icon != null) Image(icon, null, Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)))
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text("NevaCam", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text("Versi $version ($code)", color = Color.White.copy(0.65f), fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(16.dp))
                InfoRow("Developer", "Faran Ignis")
                InfoRow("Dibuat bersama", "Claude")
                Spacer(Modifier.height(14.dp))
                ActionButton("Buka halaman proyek") { open(REPO_URL) }
            }

            Spacer(Modifier.height(16.dp))

            // ---------- info kamera ----------
            SettingsCard {
                Text("Info lensa", color = IosYellow, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(lensReport, color = Color.White.copy(0.8f), fontSize = 12.sp, lineHeight = 17.sp)
            }

            Spacer(Modifier.height(16.dp))

            // ---------- pembaruan ----------
            SettingsCard {
                Text("Pembaruan", color = IosYellow, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                when (val r = result) {
                    null -> Text(
                        if (checking) "Memeriksa rilis terbaru…" else "Periksa apakah ada versi NevaCam yang lebih baru.",
                        color = Color.White.copy(0.8f), fontSize = 14.sp
                    )
                    UpdateResult.UpToDate -> Text("Kamu sudah memakai versi terbaru ($version).", color = Color.White, fontSize = 14.sp)
                    is UpdateResult.Failed -> Text(r.reason, color = Color(0xFFFF6B6B), fontSize = 14.sp)
                    is UpdateResult.Available -> {
                        Text("Versi ${r.version} tersedia", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        if (r.notes.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(r.notes.take(600), color = Color.White.copy(0.75f), fontSize = 13.sp, lineHeight = 18.sp)
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                val r = result
                if (r is UpdateResult.Available) {
                    ActionButton("Unduh versi ${r.version}") { open(r.downloadUrl) }
                    Spacer(Modifier.height(8.dp))
                }
                ActionButton(if (checking) "Memeriksa…" else "Periksa pembaruan", enabled = !checking) {
                    checking = true
                    result = null
                    scope.launch { result = checkForUpdate(version); checking = false }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Color(0xFF2C2C2E).copy(0.92f)).padding(20.dp),
        content = content
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, color = Color.White.copy(0.6f), fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(value, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ActionButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(CircleShape).background(Color.White.copy(if (enabled) 0.16f else 0.07f))
            .clickable(enabled = enabled, onClick = onClick).padding(vertical = 13.dp),
        contentAlignment = Alignment.Center
    ) { Text(text, color = if (enabled) IosYellow else Color.White.copy(0.4f), fontSize = 15.sp, fontWeight = FontWeight.Bold) }
}
