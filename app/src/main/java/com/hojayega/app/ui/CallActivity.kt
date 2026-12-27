package com.hojayega.app.ui

import android.Manifest.permission.RECORD_AUDIO
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hojayega.app.App
import com.hojayega.app.R
import com.hojayega.app.agent.CallPhase
import com.hojayega.app.agent.FutureCall
import com.hojayega.app.tasks.Calls
import kotlinx.coroutines.delay

/** Future You is calling: rings, also over the lock screen, then shows the conversation. */
class CallActivity : ComponentActivity() {
    private var ringing by mutableStateOf(true)
    private var ringtone: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val missed = Runnable { finish() }
    private var taskId = 0
    /** Set once the app is being opened, so that the call changing underneath does not close this screen first. */
    private var leaving = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The call is always night outside, so the bars' own icons are light.
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val app = App.of(this)
        val task = FutureCall.pick(app.tasks.pending(), intent.getIntExtra(TASK, 0))
        val live = intent.getBooleanExtra(LIVE, false)
        if (task == null && !live) return finish()
        taskId = task?.id ?: 0
        getSystemService(NotificationManager::class.java).cancel(Calls.NOTIFICATION)
        ringing = !live
        if (ringing) ring()

        setContent {
            val state by app.assistant.ui.collectAsState()
            val call = state.call
            val voice by app.assistant.voice.collectAsState()
            var seen by remember { mutableStateOf(false) }
            LaunchedEffect(call?.phase, ringing) {
                when {
                    ringing || leaving -> Unit
                    call?.phase == CallPhase.DOING -> openApp()
                    call != null -> seen = true
                    seen -> finish()
                }
            }
            var seconds by remember { mutableIntStateOf(0) }
            LaunchedEffect(ringing) { if (!ringing) while (true) { delay(1_000); seconds++ } }
            val thanks = call?.phase == CallPhase.THANKS
            // Night until the to-do is done, then the sun comes up.
            val top by animateColorAsState(if (thanks) Sunrise[0] else Night[0], tween(1_500), label = "top")
            val middle by animateColorAsState(if (thanks) Sunrise[1] else Night[1], tween(1_500), label = "middle")
            val bottom by animateColorAsState(if (thanks) Sunrise[2] else Night[2], tween(1_500), label = "bottom")
            val faint = Color.White.copy(alpha = 0.72f)

            HoJayegaTheme(true) {
                Column(
                    Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(top, middle, bottom))).safeDrawingPadding().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        if (ringing) "INCOMING CALL" else "%d:%02d".format(seconds / 60, seconds % 60),
                        color = faint, style = MaterialTheme.typography.labelMedium,
                    )
                    Text("Future You", Modifier.padding(top = 4.dp), Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.displaySmall)
                    Text(
                        if (app.settings.voiceId != null) "AI voice cloned from yours" else "AI, standard voice",
                        color = faint, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                    )
                    Surface(Modifier.padding(top = 16.dp), RoundedCornerShape(50), Color.White.copy(alpha = 0.12f)) {
                        Text(
                            "About: " + (call?.title ?: task?.text.orEmpty()), Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                            Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge,
                        )
                    }

                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                        Arrangement.Center, Alignment.CenterHorizontally,
                    ) {
                        if (ringing) Caller()
                        else {
                            val mood = when {
                                state.hearing != null -> Mood.LISTENING
                                voice != null -> Mood.SPEAKING
                                else -> Mood.THINKING
                            }
                            VoiceOrb(mood, { if (state.hearing != null) app.mic.level.value else voice ?: 0f }, Modifier.size(200.dp)) {
                                app.assistant.finishListening()
                            }
                            Text(
                                when {
                                    thanks -> "Done. See you tomorrow."
                                    mood == Mood.LISTENING -> "Your turn. Tap the circle to send."
                                    mood == Mood.SPEAKING -> "Speaking…"
                                    else -> "Thinking…"
                                },
                                color = faint, style = MaterialTheme.typography.labelMedium,
                            )
                            val line = call?.line.orEmpty()
                            if (line.isNotEmpty()) Surface(Modifier.padding(top = 16.dp), MaterialTheme.shapes.large, Color.White.copy(alpha = 0.12f)) {
                                Text(line, Modifier.padding(20.dp, 16.dp), Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
                            }
                            state.hearing?.takeIf { it.isNotEmpty() }?.let {
                                Text("“$it”", Modifier.padding(top = 12.dp), faint, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }

                    if (ringing) Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                        RoundButton(R.drawable.ic_phone_off, "Decline", Red) { finish() }
                        RoundButton(R.drawable.ic_phone, "Answer", Green) { answer() }
                    } else if (!thanks) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp), Alignment.Top) {
                        RoundButton(R.drawable.ic_phone_off, "Hang up", Red) { app.assistant.hangUp(); finish() }
                        Button(
                            { app.assistant.doItNow(call?.task ?: taskId); openApp() }, Modifier.weight(1f).height(72.dp),
                            colors = ButtonDefaults.buttonColors(Color.White, Night[0]),
                        ) {
                            LucideIcon(R.drawable.ic_check, null, Modifier.size(22.dp))
                            Text("OK, do it", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        App.of(this).onCallScreen.value = true
    }

    override fun onStop() {
        super.onStop()
        App.of(this).onCallScreen.value = false
    }

    override fun onDestroy() {
        silence()
        val app = App.of(this)
        val phase = app.assistant.ui.value.call?.phase
        if (isFinishing && !ringing && (phase == CallPhase.TALKING || phase == CallPhase.LISTENING)) app.assistant.hangUp()
        super.onDestroy()
    }

    /** The one calling, with rings spreading out from them. */
    @Composable
    private fun Caller() = Box(Modifier.size(240.dp), Alignment.Center) {
        val spread by rememberInfiniteTransition(label = "ringing").animateFloat(0f, 1f, infiniteRepeatable(tween(1_800, easing = LinearEasing)), label = "spread")
        Canvas(Modifier.fillMaxSize()) {
            for (i in 0 until 3) {
                val at = (spread + i / 3f) % 1f
                drawCircle(Sunrise[1], size.minDimension * (0.25f + 0.25f * at), alpha = (1f - at) * 0.7f, style = Stroke(3.dp.toPx()))
            }
        }
        Box(Modifier.size(124.dp).clip(CircleShape).background(SunriseBrush), Alignment.Center) {
            LucideIcon(R.drawable.ic_phone, null, Modifier.size(48.dp), Color.White)
        }
    }

    @Composable
    private fun RoundButton(@DrawableRes icon: Int, label: String, color: Color, onClick: () -> Unit) =
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            FilledIconButton(onClick, Modifier.size(72.dp), colors = IconButtonDefaults.filledIconButtonColors(color, Color.White)) {
                LucideIcon(icon, label, Modifier.size(30.dp))
            }
            Text(label, Modifier.padding(top = 8.dp), Color.White, style = MaterialTheme.typography.labelMedium)
        }

    private fun answer() {
        silence()
        if (checkSelfPermission(RECORD_AUDIO) != PERMISSION_GRANTED) requestPermissions(arrayOf(RECORD_AUDIO), 0)
        ringing = false
        App.of(this).assistant.answerCall(taskId)
    }

    /** The to-do is being done in the app itself, which needs the phone unlocked. */
    private fun openApp() {
        if (leaving) return
        leaving = true
        val open = {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
        }
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (!keyguard.isKeyguardLocked) return open()
        keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { open() }
            override fun onDismissCancelled() { finish() }
        })
    }

    private fun ring() {
        val mode = getSystemService(AudioManager::class.java).ringerMode
        // Android itself mutes this under Do Not Disturb, which is as it should be.
        if (mode == AudioManager.RINGER_MODE_NORMAL) ringtone = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(Calls.sound)
                setDataSource(this@CallActivity, Calls.ringtone(this@CallActivity))
                isLooping = true
                prepare()
                start()
            }
        }.onFailure { Log.w("HoJayega", "The ringtone could not be played", it) }.getOrNull()
        if (mode != AudioManager.RINGER_MODE_SILENT) {
            getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 700), 0))
        }
        handler.postDelayed(missed, 30_000)
    }

    private fun silence() {
        handler.removeCallbacks(missed)
        ringtone?.release()
        ringtone = null
        getSystemService(Vibrator::class.java).cancel()
    }

    companion object {
        private const val TASK = "task"
        private const val LIVE = "live"
        private val Red = Color(0xFFE5484D)
        private val Green = Color(0xFF17A362)

        /** [taskId] 0 picks the to-do put off most. [live] skips the ringing, for a call already going on. */
        fun intent(context: Context, taskId: Int = 0, live: Boolean = false): Intent =
            Intent(context, CallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(TASK, taskId).putExtra(LIVE, live)
    }
}
