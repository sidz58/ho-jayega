package com.hojayega.app.audio

import android.Manifest.permission.RECORD_AUDIO
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import com.hojayega.app.App
import com.hojayega.app.R
import com.hojayega.app.phone.PhoneControlService
import com.hojayega.app.ui.MainActivity
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/**
 * Waits for the wake-up name while the switch in Settings is on, also behind other apps. It lets go of the microphone
 * while the phone is locked, during calls, and while the assistant itself is listening, working or speaking.
 */
class ListeningService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val app by lazy { App.of(this) }
    private val phoneFree = MutableStateFlow(false)
    private var modeListener: AudioManager.OnModeChangedListener? = null
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = checkPhone()
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == TURN_OFF) app.settings.setWakeOn(false)
        return START_NOT_STICKY // Android does not let a restarted service use the microphone until the app is opened
    }

    override fun onCreate() {
        super.onCreate()
        try {
            startForeground(NOTIFICATION, notification(app.settings.wakeName.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: RuntimeException) { // the app went to the background just before this
            Log.w("ListeningService", "Android refused the microphone", e)
            stopSelf()
            return
        }
        registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
        })
        if (Build.VERSION.SDK_INT >= 31) modeListener = AudioManager.OnModeChangedListener { checkPhone() }
            .also { getSystemService(AudioManager::class.java).addOnModeChangedListener(mainExecutor, it) }
        checkPhone()

        scope.launch { app.settings.wakeOn.first { !it }; stopSelf() }
        scope.launch {
            app.settings.wakeName.collect { getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(it)) }
        }
        scope.launch {
            val assistantFree = combine(app.assistant.ui, app.assistant.voice) { state, voice -> 
                state.busy == null && state.hearing == null && state.round == null && state.call == null && voice == null
            }
            // Without phone control there is no bubble, so listening behind other apps would show nothing.
            val visible = combine(app.visible, PhoneControlService.running) { inApp, control -> inApp || control != null }
            combine(assistantFree, visible, phoneFree, app.wakeTest, app.settings.wakeName) { free, seen, phone, test, name ->
                name.takeIf { free && seen && phone && !test }
            }.distinctUntilChanged().collectLatest { name -> if (name != null) listen(name) }
        }
    }

    private suspend fun listen(name: WakeName) {
        delay(500) // the end of a spoken reply should not wake it
        while (true) {
            try {
                app.wake(name) {
                    getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK))
                    app.assistant.listen(woken = true)
                }
            } catch (e: IllegalStateException) {
                if (e is CancellationException) throw e
                Log.w("ListeningService", "The microphone is busy", e)
            }
            delay(2_000)
        }
    }

    private fun checkPhone() {
        val inCall = getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL
        val awake = getSystemService(PowerManager::class.java).isInteractive && !getSystemService(KeyguardManager::class.java).isKeyguardLocked
        phoneFree.value = awake && !inCall
    }

    private fun notification(name: WakeName): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("listening", "Listening for the wake-up name", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val off = PendingIntent.getService(this, 0, Intent(this, ListeningService::class.java).setAction(TURN_OFF), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "listening").setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("Say \"${name.phrase}\"").setContentText("The name is recognised on this phone.")
            .setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Turn off", off).build()).build()
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { unregisterReceiver(screen) }
        if (Build.VERSION.SDK_INT >= 31) modeListener?.let { getSystemService(AudioManager::class.java).removeOnModeChangedListener(it) }
        super.onDestroy()
    }

    companion object {
        private const val TURN_OFF = "off"
        private const val NOTIFICATION = Int.MAX_VALUE // to-do reminders use the low numbers

        /** Call this while the app is on screen. Android refuses the microphone otherwise. */
        fun startIfOn(context: Context) {
            if (App.of(context).settings.wakeOn.value && context.checkSelfPermission(RECORD_AUDIO) == PERMISSION_GRANTED) {
                context.startForegroundService(Intent(context, ListeningService::class.java))
            }
        }
    }
}
