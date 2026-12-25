package com.hojayega.app.ui

import android.provider.Settings.Global
import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import com.hojayega.app.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

enum class Mood(@DrawableRes val icon: Int, val action: String) {
    IDLE(R.drawable.ic_mic, "Speak"),
    LISTENING(R.drawable.ic_check, "Finish speaking"),
    THINKING(R.drawable.ic_square, "Stop"),
    SPEAKING(R.drawable.ic_mic, "Speak"),
}

private const val TURN = 2 * PI.toFloat()

/**
 * The microphone button, and the app's face. Each mood has its own movement, and moods fade into each other:
 * idle breathes, listening ripples with the user's voice, thinking orbits, and speaking shows the reply's own loudness.
 */
@Composable
fun VoiceOrb(mood: Mood, level: () -> Float, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    // Android's "Remove animations" setting: keep the shapes, but hold them still.
    val still = remember { Global.getFloat(context.contentResolver, Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    val currentLevel by rememberUpdatedState(level)
    var time by remember { mutableFloatStateOf(0f) }
    var loud by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(still) {
        var last = 0L
        while (!still) withFrameNanos { now ->
            val step = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f)
            last = now
            time += step
            val target = currentLevel()
            // Rise quickly and fall slowly, as a sound meter does.
            loud += (target - loud) * (1 - exp(-step * if (target > loud) 18f else 7f))
        }
    }
    val shares = Mood.entries.map { animateFloatAsState(if (it == mood) 1f else 0f, tween(450), label = it.name) }

    Box(modifier, Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val core = size.minDimension * 0.27f
            val (idle, listening, thinking, speaking) = shares.map { it.value }
            if (idle > 0f) breathe(core, time, idle, colors.primary)
            if (listening > 0f) ripple(core, time, loud, listening, colors.primary)
            if (thinking > 0f) orbit(core, time, thinking, colors.primary, colors.tertiary)
            if (speaking > 0f) soundRing(core, time, loud, speaking, colors.primary)
            val swell = 1f + 0.02f * sin(time * 1.7f) + 0.06f * loud * (listening + speaking)
            drawCircle(colors.primary, core * swell)
        }
        Box(Modifier.fillMaxSize(0.54f).clip(CircleShape).clickable(onClickLabel = mood.action, role = Role.Button, onClick = onClick), Alignment.Center) {
            Crossfade(mood, animationSpec = tween(250), label = "icon") {
                Box(Modifier.fillMaxSize(), Alignment.Center) {
                    Icon(painterResource(it.icon), it.action, Modifier.fillMaxSize(0.38f), tint = colors.onPrimary)
                }
            }
        }
    }
}

/** Two soft discs that grow and shrink slowly, out of step. */
private fun DrawScope.breathe(core: Float, time: Float, share: Float, color: Color) {
    for (ring in 1..2) drawCircle(
        color, core * (1.12f + 0.2f * ring + 0.06f * sin(time * 1.7f - ring * 0.9f)), alpha = share * 0.18f / ring,
    )
}

/** Three wavy outlines that swell and roughen as the user gets louder. */
private fun DrawScope.ripple(core: Float, time: Float, loud: Float, share: Float, color: Color) {
    for (ring in 3 downTo 1) {
        val radius = core * (1.08f + 0.13f * ring + loud * 0.13f * ring)
        val bump = core * (0.025f + 0.11f * loud)
        drawPath(
            closedCurve { angle ->
                radius + bump * (sin(angle * 3 + time * (1.6f + ring * 0.5f)) + 0.6f * sin(angle * 5 - time * 2.3f + ring * 2f))
            },
            color, alpha = share * (0.34f - 0.08f * ring),
        )
    }
}

private inline fun DrawScope.closedCurve(radiusAt: (Float) -> Float) = Path().apply {
    val points = 90
    for (i in 0 until points) {
        val angle = TURN * i / points
        val radius = radiusAt(angle)
        val x = center.x + radius * cos(angle)
        val y = center.y + radius * sin(angle)
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

/** Two arcs that chase each other at different speeds, each led by a dot. */
private fun DrawScope.orbit(core: Float, time: Float, share: Float, first: Color, second: Color) {
    val width = core * 0.075f
    drawCircle(first, core * 1.32f, alpha = share * 0.1f)
    for ((i, color) in listOf(first, second).withIndex()) {
        val radius = core * (1.32f + 0.26f * i)
        val sweep = 95f + 55f * sin(time * 1.9f + i * 2f)
        val start = if (i == 0) time * 190f % 360f else -time * 130f % 360f
        drawArc(
            color, start, sweep, false, center - Offset(radius, radius), Size(radius * 2, radius * 2),
            alpha = share * (0.9f - 0.3f * i), style = Stroke(width, cap = StrokeCap.Round),
        )
        val head = (if (i == 0) start + sweep else start) * TURN / 360f
        drawCircle(color, width * 1.25f, center + Offset(radius * cos(head), radius * sin(head)), alpha = share)
    }
}

/** Bars around the button that follow the loudness of the spoken reply. */
private fun DrawScope.soundRing(core: Float, time: Float, loud: Float, share: Float, color: Color) {
    drawCircle(color, core * 1.2f, alpha = share * 0.14f)
    val bars = 32
    for (i in 0 until bars) {
        val angle = TURN * i / bars
        val dance = abs(sin(angle * 2 + time * 2.3f) * 0.6f + sin(angle * 3 - time * 3.4f) * 0.4f)
        val length = core * (0.05f + loud * (0.12f + 0.42f * dance))
        val direction = Offset(cos(angle), sin(angle))
        drawLine(
            color, center + direction * (core * 1.27f), center + direction * (core * 1.27f + length),
            core * 0.09f, StrokeCap.Round, alpha = share * 0.85f,
        )
    }
}
