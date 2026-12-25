package com.hojayega.app

import android.app.Application
import android.content.Context
import com.hojayega.app.agent.Assistant
import com.hojayega.app.sarvam.SarvamClient
import com.hojayega.app.tasks.Reminders
import com.hojayega.app.tasks.TaskStore
import java.io.File

class App : Application() {
    val settings by lazy { Settings(this) }
    /** Tests replace this with a client that talks to a fake server. */
    var sarvam = SarvamClient({ settings.apiKey })
    val tasks by lazy { TaskStore(File(filesDir, "tasks.json")) }
    val assistant by lazy { Assistant(this) }

    override fun onCreate() {
        super.onCreate()
        Reminders.scheduleDaily(this)
    }

    companion object {
        fun of(context: Context) = context.applicationContext as App
    }
}
