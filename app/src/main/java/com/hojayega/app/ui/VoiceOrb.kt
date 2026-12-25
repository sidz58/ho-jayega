package com.hojayega.app.ui

import android.provider.Settings.Global
import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.TextUnit
import com.hojayega.app.R
import com.hojayega.app.agent.AssistantState
import com.hojayega.app.agent.Countdown
import kotlinx.coroutines.delay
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
    /** A countdown while the user works on something themselves. */
    FOCUS(R.drawable.ic_check, "Finish early"),
}

fun AssistantState.mood(speaking: Boolean) = when {
    hearing != null -> Mood.LISTENING
    busy != null -> Mood.THINKING
    round?.countdown != null -> Mood.FOCUS
    speaking -> Mood.SPEAKING
    else -> Mood.IDLE
}

private const val TURN = 2 * PI.toFloat()

/**
 * The microphone button, and the app's face. Each mood has its own movement, and moods fade into each other:
 * idle breathes, listening ripples with the user's voice, thinking swirls, speaking shows the reply's own loudness, and
 * focus is a ring that empties as a [countdown] runs down.
 */
@Composable
fun VoiceOrb(mood: Mood, level: () -> Float, modifier: Modifier = Modifier, countdown: Countdown? = null, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    // Android's "Remove animations" setting: keep the shapes, but hold them still.
    val still = remember { Global.getFloat(context.contentResolver, Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    val currentLevel by rememberUpdatedState(level)
    var time by remember { mutableFloatStateOf(0f) }
    var loud by remember { mutableFloatStateOf(0f) }
    // How far the blues have drifted. Kept apart from time, so changing speed never makes them jump.
    var drift by remember { mutableFloatStateOf(0f) }
    val busy by rememberUpdatedState(mood == Mood.THINKING)
    LaunchedEffect(still) {
        var last = 0L
        while (!still) withFrameNanos { now ->
            val step = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f)
            last = now
            time += step
            val target = currentLevel()
            // Rise quickly and fall slowly, as a sound meter does.
            drift += step * ((if (busy) 1f else 0.4f) + 1.6f * loud)
            loud += (target - loud) * (1 - exp(-step * if (target > loud) 18f else 7f))
        }
    }
    // Kept after the countdown ends, so that the ring can fade out.
    var lastCountdown by remember { mutableStateOf(countdown) }
    if (countdown != null) lastCountdown = countdown
    var secondsLeft by remember { mutableLongStateOf(0L) }
    LaunchedEffect(countdown) {
        while (countdown != null) {
            secondsLeft = (countdown.left() + 999) / 1_000
            delay(200)
        }
    }
    val shares = Mood.entries.map { animateFloatAsState(if (it == mood) 1f else 0f, tween(450), label = it.name) }

    Box(modifier, Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val core = size.minDimension * 0.27f
            val (idle, listening, thinking, speaking, focus) = shares.map { it.value }
            if (idle > 0f) breathe(core, time, idle, blend(colors.primary, core * 1.6f, drift))
            if (listening > 0f) ripple(core, time, loud, listening, blend(colors.primary, core * 1.8f, drift))
            if (speaking > 0f) soundRing(core, time, loud, speaking, blend(colors.primary, core * 1.7f, drift))
            if (focus > 0f) lastCountdown?.let {
                time // redraws with every frame
                timeRing(core, it.left().toFloat() / it.length, focus, blend(colors.primary, core * 1.7f, drift))
            }
            val swell = 1f + 0.02f * sin(time * 1.7f) + 0.06f * loud * (listening + speaking)
            val wobble = 0.25f * (idle + focus) + (0.35f + loud) * listening + thinking + (0.3f + 0.7f * loud) * speaking
            liquid(core * swell, drift, wobble, thinking, colors.primary)
        }
        Box(Modifier.fillMaxSize(0.54f).clip(CircleShape).clickable(onClickLabel = mood.action, role = Role.Button, onClick = onClick), Alignment.Center) {
            Crossfade(mood, animationSpec = tween(250), label = "icon") {
                BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
                    if (it == Mood.FOCUS) Text(
                        "%d:%02d".format(secondsLeft / 60, secondsLeft % 60), Modifier.semantics { contentDescription = "Time left. ${it.action}" },
                        color = colors.onPrimary, fontSize = with(LocalDensity.current) { (maxWidth * 0.32f).toSp() }, maxLines = 1, softWrap = false,
                        style = MaterialTheme.typography.titleLarge.copy(lineHeight = TextUnit.Unspecified, fontFeatureSettings = "tnum"),
                    ) else Icon(painterResource(it.icon), it.action, Modifier.fillMaxSize(0.38f), tint = colors.onPrimary)
                }
            }
        }
    }
}

/** Two soft discs that grow and shrink slowly, out of step. */
private fun DrawScope.breathe(core: Float, time: Float, share: Float, blues: Brush) {
    for (ring in 1..2) drawCircle(
        blues, core * (1.12f + 0.2f * ring + 0.06f * sin(time * 1.7f - ring * 0.9f)), alpha = share * 0.26f / ring,
    )
}

/** A full circle that empties clockwise. */
private fun DrawScope.timeRing(core: Float, share: Float, visible: Float, blues: Brush) {
    val radius = core * 1.42f
    val corner = center - Offset(radius, radius)
    val area = Size(radius * 2, radius * 2)
    drawCircle(blues, radius, alpha = visible * 0.2f, style = Stroke(core * 0.13f))
    drawArc(blues, -90f, 360f * share, false, corner, area, visible, Stroke(core * 0.13f, cap = StrokeCap.Round))
}

/** Three wavy outlines that swell and roughen as the user gets louder. */
private fun DrawScope.ripple(core: Float, time: Float, loud: Float, share: Float, blues: Brush) {
    for (ring in 3 downTo 1) {
        val radius = core * (1.08f + 0.13f * ring + loud * 0.13f * ring)
        val bump = core * (0.025f + 0.11f * loud)
        drawPath(
            closedCurve { angle ->
                radius + bump * (sin(angle * 3 + time * (1.6f + ring * 0.5f)) + 0.6f * sin(angle * 5 - time * 2.3f + ring * 2f))
            },
            blues, alpha = share * (0.46f - 0.1f * ring),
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

/** The button itself: light and dark patches drift inside it like liquid, and its edge changes shape by [wobble]. */
private fun DrawScope.liquid(core: Float, drift: Float, wobble: Float, thinking: Float, color: Color) {
    fun edge(size: Float) = closedCurve { angle ->
        core * size * (1f + wobble * (0.045f * sin(angle * 2 + drift * 1.3f) + 0.035f * sin(angle * 3 - drift * 1.7f)))
    }
    if (thinking > 0f) drawPath(edge(1.3f + 0.04f * sin(drift * 1.5f)), color, alpha = thinking * 0.16f)
    val shape = edge(1f + 0.06f * thinking)
    drawPath(shape, color)
    clipPath(shape) {
        for (i in 0 until 4) {
            val patch = if (i % 2 == 0) lighter(color) else darker(color)
            val turn = drift * (0.9f + 0.23f * i) * (if (i % 2 == 0) 1 else -1) + i * TURN / 4
            val place = center + Offset(cos(turn), sin(turn * 1.2f)) * (core * (0.62f + 0.14f * sin(drift * 0.8f + i)))
            val reach = core * (0.95f + 0.03f * i)
            drawCircle(Brush.radialGradient(listOf(patch, patch.copy(alpha = 0f)), place, reach), reach, place, alpha = 0.75f)
        }
    }
}

private fun lighter(color: Color) = lerp(color, Color.White, 0.5f)
private fun darker(color: Color) = lerp(color, Color.Black, 0.38f)

/** A blend from light to dark blue that turns slowly, for the rings and bars around the button. */
private fun DrawScope.blend(color: Color, reach: Float, drift: Float): Brush {
    val side = Offset(cos(drift * 0.8f), sin(drift * 0.8f)) * reach
    return Brush.linearGradient(listOf(lighter(color), color, darker(color)), center - side, center + side)
}

/** Bars around the button that follow the loudness of the spoken reply. */
private fun DrawScope.soundRing(core: Float, time: Float, loud: Float, share: Float, blues: Brush) {
    drawCircle(blues, core * 1.2f, alpha = share * 0.2f)
    val bars = 32
    for (i in 0 until bars) {
        val angle = TURN * i / bars
        val dance = abs(sin(angle * 2 + time * 2.3f) * 0.6f + sin(angle * 3 - time * 3.4f) * 0.4f)
        val length = core * (0.05f + loud * (0.12f + 0.42f * dance))
        val direction = Offset(cos(angle), sin(angle))
        drawLine(
            blues, center + direction * (core * 1.27f), center + direction * (core * 1.27f + length),
            core * 0.09f, StrokeCap.Round, alpha = share,
        )
    }
}
