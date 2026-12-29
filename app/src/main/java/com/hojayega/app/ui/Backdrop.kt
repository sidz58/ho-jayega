package com.hojayega.app.ui

import android.provider.Settings.Global
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hojayega.app.R
import com.hojayega.app.agent.Scene
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin

/** The colours of a scene, from top to bottom, and the light that drifts through it. All are dark enough for white text. */
private class Look(@DrawableRes val icon: Int, val top: Color, val bottom: Color, val glow: Color)

private val Scene.look
    get() = when (this) {
        Scene.CALL -> Look(R.drawable.ic_phone, Color(0xFF0B5D4B), Color(0xFF071F2B), Color(0xFF25C08A))
        Scene.MESSAGE -> Look(R.drawable.ic_message_circle, Color(0xFF14508C), Color(0xFF0B1638), Color(0xFF3FA9F5))
        Scene.STUDY -> Look(R.drawable.ic_book_open, Color(0xFF4A2A9C), Color(0xFF150C38), Color(0xFF9A6BFF))
        Scene.MOVE -> Look(R.drawable.ic_dumbbell, Color(0xFFB3340F), Color(0xFF330B1C), Color(0xFFFF8A3D))
        Scene.SHOP -> Look(R.drawable.ic_shopping_cart, Color(0xFF3E6B12), Color(0xFF0E2413), Color(0xFFA6D93B))
        Scene.HOME -> Look(R.drawable.ic_house, Color(0xFF0C6478), Color(0xFF0A1F3A), Color(0xFF4FD5E8))
        Scene.MONEY -> Look(R.drawable.ic_wallet, Color(0xFF85560A), Color(0xFF2A1408), Color(0xFFFFC53D))
        Scene.OTHER -> Look(R.drawable.ic_sun, Color(0xFFA3265C), Color(0xFF1F0F45), Color(0xFFFF8A3D))
    }

/** Where the picture's middle is, from the top. The words need the lower half. */
internal const val MIDDLE = 0.36f
private const val TURN = 2 * PI.toFloat()

/** The moving picture behind a reel. It is all drawn here, so a video of the user's own could take its place. */
@Composable
fun Backdrop(scene: Scene, level: () -> Float, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val still = remember { Global.getFloat(context.contentResolver, Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    val currentLevel by rememberUpdatedState(level)
    var time by remember { mutableFloatStateOf(3f) }
    var loud by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(still) {
        var last = 0L
        while (!still) withFrameNanos { now ->
            val step = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f)
            last = now
            time += step
            val target = currentLevel()
            loud += (target - loud) * (1 - exp(-step * if (target > loud) 18f else 7f))
        }
    }
    val look = scene.look
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.verticalGradient(listOf(look.top, look.bottom)))
            for (i in 0 until 3) {
                val place = Offset(
                    size.width * (0.5f + 0.45f * sin(time * (0.23f + 0.07f * i) + i * 2.1f)),
                    size.height * (0.3f + 0.25f * i + 0.12f * cos(time * 0.31f + i * 1.7f)),
                )
                val reach = size.width * (0.7f + 0.1f * i)
                drawCircle(Brush.radialGradient(listOf(look.glow.copy(alpha = 0.34f), Color.Transparent), place, reach), reach, place)
            }
            when (scene) {
                Scene.CALL -> rings(time, look.glow)
                Scene.MESSAGE -> messages(time)
                Scene.STUDY -> pages(time)
                Scene.MOVE -> streaks(time, look.glow)
                Scene.SHOP -> parcels(time, look.glow)
                Scene.HOME -> bubbles(time)
                Scene.MONEY -> coins(time, look.glow)
                Scene.OTHER -> rays(time, look.glow)
            }
        }
        Box(Modifier.fillMaxWidth().fillMaxHeight(2 * MIDDLE), Alignment.Center) { Box(
            Modifier.size(136.dp)
                .graphicsLayer { val swell = 1f + 0.03f * sin(time * 1.7f) + 0.22f * loud; scaleX = swell; scaleY = swell }
                .background(Color.White.copy(alpha = 0.18f), CircleShape),
            Alignment.Center,
        ) { LucideIcon(look.icon, null, Modifier.size(60.dp), Color.White) } }
    }
}

/** The same "random" number from 0 to 1 every time, so that things keep their place from frame to frame. */
private fun scatter(i: Int, salt: Int): Float = (sin(i * 12.9898f + salt * 78.233f) * 43_758.547f).let { it - floor(it) }
private fun loop(time: Float, speed: Float, i: Int) = (time * speed + scatter(i, 1)).let { it - floor(it) }
/** Fades in at the start of a [loop] and out at its end, so nothing pops. */
private fun fade(at: Float) = (minOf(at, 1 - at) * 6).coerceIn(0f, 1f)

private fun DrawScope.rings(time: Float, color: Color) {
    for (i in 0 until 5) {
        val at = (time * 0.28f + i / 5f) % 1f
        drawCircle(color, size.width * (0.16f + 0.6f * at), Offset(size.width / 2, size.height * MIDDLE), (1 - at) * 0.7f, Stroke(3.dp.toPx()))
    }
}

private fun DrawScope.messages(time: Float) {
    for (i in 0 until 10) {
        val at = loop(time, 0.05f + 0.03f * scatter(i, 2), i)
        val wide = size.width * (0.2f + 0.18f * scatter(i, 3))
        val high = 38.dp.toPx()
        val place = Offset(if (i % 2 == 0) size.width * 0.05f * (1 + i % 3) else size.width * (0.96f - 0.04f * (i % 3)) - wide, size.height * (1.05f - 1.1f * at))
        drawRoundRect(Color.White, place, Size(wide, high), CornerRadius(high / 2), alpha = 0.17f * fade(at))
        for (dot in 0 until 3) drawCircle(
            Color.White, 3.5.dp.toPx(), place + Offset(high * (0.6f + 0.42f * dot), high / 2 - 3.dp.toPx() * maxOf(0f, sin(time * 5 - dot * 0.9f + i))),
            0.5f * fade(at),
        )
    }
}

private fun DrawScope.pages(time: Float) {
    for (i in 0 until 9) {
        val at = loop(time, 0.045f + 0.02f * scatter(i, 2), i)
        val wide = (54 + 30 * scatter(i, 3)).dp.toPx()
        val middle = Offset(size.width * (0.05f + 0.9f * scatter(i, 4)) + 24.dp.toPx() * sin(time * 0.8f + i), size.height * (1.1f * at - 0.05f))
        rotate(28f * sin(time * 0.6f + i * 1.9f), middle) {
            val corner = middle - Offset(wide / 2, wide * 0.65f)
            drawRoundRect(Color.White, corner, Size(wide, wide * 1.3f), CornerRadius(6.dp.toPx()), alpha = 0.18f * fade(at))
            for (row in 0 until 4) drawLine(
                Color.White, corner + Offset(wide * 0.16f, wide * (0.26f + 0.24f * row)), corner + Offset(wide * (if (row == 3) 0.5f else 0.84f), wide * (0.26f + 0.24f * row)),
                2.5.dp.toPx(), StrokeCap.Round, alpha = 0.38f * fade(at),
            )
        }
    }
}

private fun DrawScope.streaks(time: Float, color: Color) {
    for (i in 0 until 18) {
        val at = loop(time, 0.35f + 0.45f * scatter(i, 2), i)
        val long = size.width * (0.14f + 0.28f * scatter(i, 3))
        val start = Offset(size.width * (1.5f * at - 0.35f), size.height * scatter(i, 4) - size.height * 0.12f * at)
        drawLine(if (i % 3 == 0) Color.White else color, start, start + Offset(long, -long * 0.28f), (2 + 4 * scatter(i, 5)).dp.toPx(), StrokeCap.Round, alpha = 0.42f * fade(at))
    }
}

private fun DrawScope.parcels(time: Float, color: Color) {
    for (i in 0 until 11) {
        val at = loop(time, 0.08f + 0.05f * scatter(i, 2), i)
        val side = (30 + 30 * scatter(i, 3)).dp.toPx()
        val middle = Offset(size.width * (0.04f + 0.92f * scatter(i, 4)), size.height * (1.1f * at - 0.05f))
        rotate(time * (20 + 25 * scatter(i, 5)) * (if (i % 2 == 0) 1 else -1), middle) {
            val corner = middle - Offset(side / 2, side / 2)
            drawRoundRect(if (i % 2 == 0) Color.White else color, corner, Size(side, side), CornerRadius(side * 0.2f), alpha = 0.24f * fade(at))
            drawLine(Color.White, corner + Offset(side / 2, 0f), corner + Offset(side / 2, side), side * 0.1f, alpha = 0.35f * fade(at))
            drawLine(Color.White, corner + Offset(0f, side / 2), corner + Offset(side, side / 2), side * 0.1f, alpha = 0.35f * fade(at))
        }
    }
}

private fun DrawScope.bubbles(time: Float) {
    for (i in 0 until 16) {
        val at = loop(time, 0.06f + 0.05f * scatter(i, 2), i)
        val radius = (9 + 30 * scatter(i, 3)).dp.toPx()
        val place = Offset(size.width * scatter(i, 4) + 18.dp.toPx() * sin(time * 1.2f + i), size.height * (1.05f - 1.1f * at))
        drawCircle(Color.White, radius, place, 0.1f * fade(at))
        drawCircle(Color.White, radius, place, 0.45f * fade(at), Stroke(1.5.dp.toPx()))
        drawCircle(Color.White, radius * 0.16f, place - Offset(radius * 0.4f, radius * 0.4f), 0.7f * fade(at))
    }
}

private fun DrawScope.coins(time: Float, color: Color) {
    for (i in 0 until 13) {
        val at = loop(time, 0.1f + 0.07f * scatter(i, 2), i)
        val radius = (13 + 14 * scatter(i, 3)).dp.toPx()
        // A coin that spins looks narrower as it turns its edge to us.
        val wide = radius * maxOf(0.12f, abs(cos(time * (1.6f + scatter(i, 5)) + i)))
        val place = Offset(size.width * (0.04f + 0.92f * scatter(i, 4)), size.height * (1.1f * at - 0.05f))
        drawOval(color, place - Offset(wide, radius), Size(wide * 2, radius * 2), 0.5f * fade(at))
        drawOval(Color.White, place - Offset(wide * 0.7f, radius * 0.7f), Size(wide * 1.4f, radius * 1.4f), 0.4f * fade(at), Stroke(2.dp.toPx()))
    }
}

private fun DrawScope.rays(time: Float, color: Color) {
    val sun = Offset(size.width / 2, size.height * MIDDLE)
    for (i in 0 until 16) {
        val angle = TURN * i / 16 + time * 0.09f
        val direction = Offset(cos(angle), sin(angle))
        val reach = size.width * (0.42f + 0.1f * sin(time * 1.3f + i * 1.9f))
        drawLine(color, sun + direction * (size.width * 0.25f), sun + direction * reach, 7.dp.toPx(), StrokeCap.Round, alpha = 0.45f)
    }
}
