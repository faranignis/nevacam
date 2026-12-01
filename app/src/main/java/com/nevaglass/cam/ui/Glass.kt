package com.nevaglass.cam.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.nevaglass.cam.config.UiTier
import kotlin.math.roundToInt

val IosYellow = Color(0xFFFFD60A)
val IosRed = Color(0xFFFF3B30)

@Composable
fun NevaTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = darkColorScheme(primary = IosYellow), content = content)

/**
 * Salinan kecil gambar preview untuk dipantulkan kaca mode Pro.
 * [left],[top],[width],[height] = posisi preview pada layar (px).
 */
class Backdrop(val bitmap: Bitmap, val left: Float, val top: Float, val width: Float, val height: Float)

class GlassEnv(val tier: UiTier, val backdrop: State<Backdrop?>)

val LocalGlass = staticCompositionLocalOf { GlassEnv(UiTier.LITE, mutableStateOf(null)) }

/**
 * Lite: hanya isi tembus pandang tipis dan garis tepi; nyaris tanpa beban GPU.
 * Pro: blur latar, pembiasan di tepi (AGSL, Android 13+), pantulan cahaya, dan bayangan.
 */
fun Modifier.liquidGlass(corner: Dp = 100.dp, selected: Boolean = false): Modifier = composed {
    val env = LocalGlass.current
    val shape = RoundedCornerShape(corner)
    if (env.tier == UiTier.LITE) {
        this.clip(shape)
            .background(if (selected) Color.White.copy(0.24f) else Color(0xFF14161C).copy(0.58f))
            .border(0.5.dp, Color.White.copy(0.16f), shape)
    } else {
        var position by remember { mutableStateOf(Offset.Zero) }
        val shader = remember {
            // Bila driver menolak shader, pakai blur sederhana alih-alih crash.
            if (Build.VERSION.SDK_INT >= 33) runCatching { GlassShader() }.getOrNull() else null
        }
        this.onGloballyPositioned { position = it.positionInRoot() }
            .shadow(12.dp, shape, ambientColor = Color.Black.copy(0.25f), spotColor = Color.Black.copy(0.35f))
            .clip(shape)
            .drawBehind {
                val b = env.backdrop.value
                val radius = minOf(corner.toPx(), size.minDimension / 2f)
                if (b == null) {
                    drawRect(Color(0xFF1B1E26).copy(0.7f))
                } else if (Build.VERSION.SDK_INT >= 33 && shader != null) {
                    shader.draw(this, b, position, radius, if (selected) 0.30f else 0.08f)
                } else {
                    drawFallback(b, position)
                    drawRect(if (selected) Color.White.copy(0.26f) else Color.Black.copy(0.22f))
                }
                drawRect(Brush.verticalGradient(0f to Color.White.copy(0.14f), 0.5f to Color.Transparent, 1f to Color.White.copy(0.05f)))
            }
            .border(
                1.dp,
                Brush.linearGradient(listOf(Color.White.copy(0.75f), Color.White.copy(0.06f), Color.White.copy(0.06f), Color.White.copy(0.45f))),
                shape
            )
    }
}

/** Android 12 ke bawah: bitmap kecil yang diperbesar sudah tampak buram. */
private fun DrawScope.drawFallback(b: Backdrop, pos: Offset) {
    drawRect(Color.Black)
    drawImage(
        b.bitmap.asImageBitmap(),
        dstOffset = IntOffset((b.left - pos.x).roundToInt(), (b.top - pos.y).roundToInt()),
        dstSize = IntSize(b.width.roundToInt(), b.height.roundToInt()),
    )
}

@RequiresApi(33)
private class GlassShader {
    private val shader = RuntimeShader(AGSL)
    private val brush = ShaderBrush(shader)

    fun draw(scope: DrawScope, b: Backdrop, pos: Offset, radius: Float, tint: Float) = with(scope) {
        shader.setInputShader(
            "backdrop",
            BitmapShader(b.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                .apply { filterMode = BitmapShader.FILTER_MODE_LINEAR }
        )
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("origin", pos.x, pos.y)
        shader.setFloatUniform("frame", b.left, b.top, b.width, b.height)
        shader.setFloatUniform("bitmapSize", b.bitmap.width.toFloat(), b.bitmap.height.toFloat())
        shader.setFloatUniform("radius", radius)
        shader.setFloatUniform("dp", density)
        shader.setFloatUniform("tint", tint)
        drawRect(brush)
    }
}

private const val AGSL = """
uniform shader backdrop;
uniform float2 size;
uniform float2 origin;
uniform float4 frame;
uniform float2 bitmapSize;
uniform float radius;
uniform float dp;
uniform float tint;

float3 look(float2 p) {
  float2 uv = (origin + p - frame.xy) / frame.zw;
  if (uv.x < 0.0 || uv.y < 0.0 || uv.x > 1.0 || uv.y > 1.0) return float3(0.02);
  return backdrop.eval(uv * bitmapSize).rgb;
}

float3 soft(float2 p) {
  float3 c = look(p) * 2.0;
  for (int i = 0; i < 8; i++) {
    float a = float(i) * 0.785398;
    float2 d = float2(cos(a), sin(a));
    c += look(p + d * 7.0 * dp);
    c += look(p + float2(d.y, -d.x) * 14.0 * dp) * 0.5;
  }
  return c / 14.0;
}

half4 main(float2 p) {
  float2 halfSize = size * 0.5;
  float2 q = p - halfSize;
  float2 k = abs(q) - (halfSize - radius);
  float d = length(max(k, 0.0)) + min(max(k.x, k.y), 0.0) - radius;
  float2 n = (k.x > 0.0 && k.y > 0.0) ? normalize(k) : (k.x > k.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
  n *= sign(q + float2(0.001));
  float band = min(18.0 * dp, min(halfSize.x, halfSize.y));
  float edge = 1.0 - clamp(-d / band, 0.0, 1.0);
  float2 bend = -n * edge * edge * 22.0 * dp;
  float3 c = soft(p + bend);
  // Dispersi warna tipis di tepi, seperti kaca sungguhan.
  c.r = mix(c.r, look(p + bend * 1.35).r, edge * 0.6);
  c.b = mix(c.b, look(p + bend * 0.65).b, edge * 0.6);
  float l = dot(c, float3(0.213, 0.715, 0.072));
  c = mix(float3(l), c, 1.45) * 0.86;
  c = mix(c, float3(1.0), tint);
  float rim = smoothstep(-2.5 * dp, 0.0, d);
  float light = pow(abs(dot(n, normalize(float2(-0.6, -0.8)))), 3.0);
  c += rim * (0.12 + 0.55 * light);
  return half4(half3(clamp(c, 0.0, 1.0)), 1.0);
}
"""

fun Modifier.tap(enabled: Boolean = true, onClick: () -> Unit): Modifier = composed {
    clickable(remember { MutableInteractionSource() }, null, enabled, onClick = onClick)
}

/** Tombol dengan pantulan "jelly" di mode Pro; mode Lite tanpa animasi. */
fun Modifier.jellyTap(enabled: Boolean = true, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pro = LocalGlass.current.tier == UiTier.PRO
    val pressed by source.collectIsPressedAsState()
    val scale = if (pro) animateFloatAsState(
        if (pressed) 0.86f else 1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), label = "jelly"
    ).value else 1f
    graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(source, null, enabled, onClick = onClick)
}
