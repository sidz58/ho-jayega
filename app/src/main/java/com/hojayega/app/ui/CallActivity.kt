package com.hojayega.app.ui

import android.Manifest.permission.RECORD_AUDIO
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hojayega.app.App
import com.hojayega.app.agent.CallPhase
import com.hojayega.app.agent.FutureCall
import com.hojayega.app.tasks.Calls

/** "Tomorrow's you" is calling: rings, also over the lock screen, then shows the conversation. */
class CallActivity : ComponentActivity() {
    private var ringing by mutableStateOf(true)
    private var ringtone: Ringtone? = null
    private val handler = Handler(Looper.getMainLooper())
    private val missed = Runnable { finish() }
    private var taskId = 0
    /** Set once the app is being opened, so that the call changing underneath does not close this screen first. */
    private var leaving = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
            val thanks = call?.phase == CallPhase.THANKS
            // Grey until the to-do is done, then blue.
            val top by animateColorAsState(if (thanks) Color(0xFF1565C0) else Color(0xFF3A3D42), tween(1_500), label = "top")
            val bottom by animateColorAsState(if (thanks) Color(0xFF0B2A52) else Color(0xFF111214), tween(1_500), label = "bottom")
            HoJayegaTheme(true) {
                Column(
                    Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(top, bottom))).safeDrawingPadding().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("कल वाला आप", color = Color.White, style = MaterialTheme.typography.displaySmall, textAlign = TextAlign.Center)
                    Text(
                        if (app.settings.voiceId != null) "Tomorrow's you · AI voice cloned from yours" else "Tomorrow's you · AI, standard voice",
                        color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
                    )
                    Text(call?.title ?: task?.text.orEmpty(), Modifier.padding(top = 20.dp), Color.White, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                        Arrangement.Center, Alignment.CenterHorizontally,
                    ) {
                        if (ringing) Text("calling…", color = Color.White, style = MaterialTheme.typography.titleLarge)
                        else {
                            val mood = when {
                                state.hearing != null -> Mood.LISTENING
                                voice != null -> Mood.SPEAKING
                                else -> Mood.THINKING
                            }
                            VoiceOrb(mood, { if (state.hearing != null) app.mic.level.value else voice ?: 0f }, Modifier.size(180.dp)) {
                                app.assistant.finishListening()
                            }
                            Text(call?.line.orEmpty(), Modifier.padding(top = 16.dp), Color.White, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                            Text(state.hearing.orEmpty(), Modifier.padding(top = 12.dp), Color.White.copy(alpha = 0.7f), textAlign = TextAlign.Center)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                        if (ringing) {
                            CallButton("Decline", Color(0xFFC62828)) { finish() }
                            CallButton("Answer", Color(0xFF2E7D32)) { answer() }
                        } else if (!thanks) {
                            CallButton("Hang up", Color(0xFFC62828)) { app.assistant.hangUp(); finish() }
                            CallButton("अच्छा, कर दो", Color(0xFF2E7D32)) { app.assistant.doItNow(call?.task ?: taskId); openApp() }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        silence()
        val app = App.of(this)
        val phase = app.assistant.ui.value.call?.phase
        if (isFinishing && !ringing && (phase == CallPhase.TALKING || phase == CallPhase.LISTENING)) app.assistant.hangUp()
        super.onDestroy()
    }

    @Composable
    private fun CallButton(label: String, color: Color, onClick: () -> Unit) =
        Button(onClick, Modifier.height(56.dp), colors = ButtonDefaults.buttonColors(color, Color.White)) { Text(label) }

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
        if (mode == AudioManager.RINGER_MODE_NORMAL) {
            ringtone = RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))?.apply {
                isLooping = true
                play()
            }
        }
        if (mode != AudioManager.RINGER_MODE_SILENT) {
            getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 700), 0))
        }
        handler.postDelayed(missed, 30_000)
    }

    private fun silence() {
        handler.removeCallbacks(missed)
        ringtone?.stop()
        getSystemService(Vibrator::class.java).cancel()
    }

    companion object {
        private const val TASK = "task"
        private const val LIVE = "live"

        /** [taskId] 0 picks the to-do put off most. [live] skips the ringing, for a call already going on. */
        fun intent(context: Context, taskId: Int = 0, live: Boolean = false): Intent =
            Intent(context, CallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(TASK, taskId).putExtra(LIVE, live)
    }
}
