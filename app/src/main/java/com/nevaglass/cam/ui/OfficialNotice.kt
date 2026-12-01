package com.nevaglass.cam.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap

/** Pemberitahuan resmi sekali tampil setelah pemasangan. */
@Composable
fun OfficialNotice(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val icon = remember {
        runCatching { ctx.packageManager.getApplicationIcon(ctx.packageName).toBitmap(160, 160).asImageBitmap() }.getOrNull()
    }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(0.6f))
            .clickable(remember { MutableInteractionSource() }, null) {},
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.padding(horizontal = 28.dp).widthIn(max = 360.dp).fillMaxWidth()
                .clip(RoundedCornerShape(30.dp))
                .background(Color(0xFF2C2C2E).copy(0.94f))
                .border(0.6.dp, Color.White.copy(0.18f), RoundedCornerShape(30.dp))
                .padding(horizontal = 24.dp, vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (icon != null) Image(icon, null, Modifier.size(72.dp).clip(RoundedCornerShape(18.dp)))
            Spacer(Modifier.height(14.dp))
            Text("Pemberitahuan Resmi", color = IosYellow, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(14.dp))
            Text(
                "Aplikasi: NevaCam\nDeveloper: Faran Ignis\nDibuat bersama: Claude",
                color = Color.White, fontSize = 15.sp, lineHeight = 22.sp, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "Pemberitahuan ini hanya muncul sekali setelah pemasangan.",
                color = Color.White.copy(0.65f), fontSize = 13.sp, lineHeight = 18.sp, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(22.dp))
            Box(
                Modifier.fillMaxWidth().clip(CircleShape).background(Color.White.copy(0.16f))
                    .clickable(onClick = onDismiss).padding(vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) { Text("Oke", color = IosYellow, fontSize = 17.sp, fontWeight = FontWeight.Bold) }
        }
    }
}
