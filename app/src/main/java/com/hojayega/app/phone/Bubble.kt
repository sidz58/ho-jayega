package com.hojayega.app.phone

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.hojayega.app.App
import com.hojayega.app.R
import com.hojayega.app.agent.Assistant
import com.hojayega.app.agent.AssistantState
import com.hojayega.app.agent.Choice
import com.hojayega.app.agent.Line
import com.hojayega.app.agent.Who
import com.hojayega.app.ui.Choices
import com.hojayega.app.ui.HoJayegaTheme
import com.hojayega.app.ui.LucideIcon
import com.hojayega.app.ui.Mood
import com.hojayega.app.ui.SunriseBrush
import com.hojayega.app.ui.VoiceOrb
import com.hojayega.app.ui.mood
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** The assistant floating above other apps: a card while it listens and replies, and only the button while it works. */
class Bubble(private val service: AccessibilityService) {
    private val app = App.of(service)
    private val windows = service.getSystemService(WindowManager::class.java)
    private var window: ComposeView? = null
    private var owner: Owner? = null

    /** Runs on the main thread for as long as phone control is on. */
    suspend fun run() = try {
        combine(app.assistant.ui, app.assistant.voice, app.visible, app.onCallScreen) { state, voice, inApp, onCall ->
            !(inApp || onCall) to (state.busy != null || state.hearing != null || state.round != null || voice != null)
        }.distinctUntilChanged().collectLatest { (outside, active) ->
            if (outside && active) show() else {
                if (outside) delay(READING_MS) // time to read the reply
                hide()
            }
        }
    } finally {
        hide()
    }

    private fun show() {
        if (window != null) return
        val life = Owner()
        val params = LayoutParams(
            LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.END; y = (4 * service.resources.displayMetrics.density).toInt() }
        val view = ComposeView(service)
        view.setViewTreeLifecycleOwner(life)
        view.setViewTreeSavedStateRegistryOwner(life)
        // Android narrows a window that only wraps its content to the width of a dialog, so the card asks for the full width.
        fun widen(card: Boolean) {
            val width = if (card) LayoutParams.MATCH_PARENT else LayoutParams.WRAP_CONTENT
            if (params.width == width || !view.isAttachedToWindow) return
            params.width = width
            windows.updateViewLayout(view, params)
        }
        view.setContent { HoJayegaTheme(app.settings.isDark) { BubbleContent(app.assistant, { app.mic.level.value }, ::hide, ::widen) } }
        life.lifecycle.currentState = Lifecycle.State.RESUMED
        windows.addView(view, params)
        window = view
        owner = life
    }

    private fun hide() {
        window?.let { runCatching { windows.removeView(it) } }
        owner?.lifecycle?.currentState = Lifecycle.State.DESTROYED
        window = null
        owner = null
    }

    /** Compose needs these from its host. An activity has them, and a service does not. */
    private class Owner : SavedStateRegistryOwner {
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle = LifecycleRegistry(this)
        override val savedStateRegistry get() = saved.savedStateRegistry
        init { saved.performRestore(Bundle()) }
    }

    private companion object { const val READING_MS = 5_000L }
}

@Composable
private fun BubbleContent(assistant: Assistant, micLevel: () -> Float, onClose: () -> Unit, onCard: (Boolean) -> Unit) {
    val state by assistant.ui.collectAsState()
    val voice = assistant.voice.collectAsState()
    val speaking by remember { derivedStateOf { voice.value != null } }
    val mood = state.mood(speaking)
    val words = state.bubbleWords()
    LaunchedEffect(words == null) { onCard(words != null) }
    // Only a slight pop, so that the card is never tiny even if the first frames are slow to come.
    val entrance = remember { Animatable(0.9f) }
    LaunchedEffect(Unit) { entrance.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow)) }

    val orb = @Composable {
        VoiceOrb(mood, { if (mood == Mood.LISTENING) micLevel() else voice.value ?: 0f }, Modifier.size(88.dp), state.round?.countdown, compact = true) {
            when (mood) {
                Mood.LISTENING -> assistant.finishListening()
                Mood.THINKING -> assistant.stop()
                Mood.FOCUS -> assistant.finishCountdown()
                else -> assistant.listen()
            }
        }
    }
    Surface(
        Modifier.padding(12.dp).then(if (words == null) Modifier else Modifier.fillMaxWidth()).graphicsLayer { scaleX = entrance.value; scaleY = entrance.value; transformOrigin = TransformOrigin(0.9f, 0.3f) },
        if (words == null) CircleShape else RoundedCornerShape(30.dp),
        MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 8.dp,
        border = if (words == null) null else BorderStroke(2.dp, SunriseBrush),
    ) {
        if (words == null) orb() else Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton({
                    if (state.round != null) assistant.choose(Choice.STOP) else when (mood) {
                        Mood.LISTENING -> assistant.cancelListening()
                        Mood.THINKING -> assistant.stop()
                        else -> assistant.quiet()
                    }
                    onClose()
                }) { LucideIcon(R.drawable.ic_x, "Close", Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant) }
                Text(
                    words, Modifier.weight(1f).padding(vertical = 18.dp), maxLines = 8, style = MaterialTheme.typography.bodyLarge,
                    overflow = if (mood == Mood.LISTENING) TextOverflow.StartEllipsis else TextOverflow.Ellipsis,
                )
                orb()
            }
            state.round?.takeIf { it.question != null }?.let { Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) { Choices(it, assistant::choose) } }
        }
    }
}

/** What the card says, or null while a task runs. Then only the button is shown, so the app underneath stays visible. */
internal fun AssistantState.bubbleWords(): String? {
    if (round != null && hearing.isNullOrEmpty()) return round.question
    hearing?.let { return it.ifEmpty { "Listening…" } }
    val last: Line? = lines.lastOrNull()
    if (last?.who == Who.ASSISTANT || last?.who == Who.ERROR) return last.text
    return if (busy != null) null else last?.text ?: "Speak now"
}
