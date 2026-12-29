package com.hojayega.app

import android.app.Application
import android.content.Context
import com.hojayega.app.agent.Assistant
import com.hojayega.app.agent.Reels
import com.hojayega.app.audio.Mic
import com.hojayega.app.audio.Recorder
import com.hojayega.app.audio.WakeName
import com.hojayega.app.audio.WakeWord
import com.hojayega.app.sarvam.SarvamClient
import com.hojayega.app.tasks.Reminders
import com.hojayega.app.tasks.TaskStore
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

class App : Application() {
    val settings by lazy { Settings(this) }
    /** Tests replace this with a client that talks to a fake server. */
    var sarvam = SarvamClient({ settings.apiKey })
    /** Tests replace this with canned speech. */
    var mic: Mic = Recorder()
    /** Waits for the wake-up name, and calls back each time it is heard. Tests replace this with a pretend voice. */
    var wake: suspend (WakeName, onHeard: () -> Unit) -> Unit = { name, onHeard ->
        WakeWord(this).listen(Recorder(), name, settings.wakeSounds(name), onHeard)
    }
    /** True while the app itself is on screen. */
    val visible = MutableStateFlow(false)
    /** True while the call screen is showing, so that the floating button stays off it. */
    val onCallScreen = MutableStateFlow(false)
    /** True while Settings is teaching or testing the name, so that saying it does not wake the app. */
    val wakeTest = MutableStateFlow(false)
    val tasks by lazy { TaskStore(File(filesDir, "tasks.json")) }
    val assistant by lazy { Assistant(this) }
    val reels by lazy { Reels(this) }

    override fun onCreate() {
        super.onCreate()
        Reminders.scheduleDaily(this)
    }

    companion object {
        fun of(context: Context) = context.applicationContext as App
    }
}
