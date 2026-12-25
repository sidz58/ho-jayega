package com.hojayega.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import com.hojayega.app.App
import com.hojayega.app.R
import com.hojayega.app.ThemeMode
import com.hojayega.app.audio.ListeningService
import com.hojayega.app.tasks.Reminders

private class Tab(val name: String, val label: String, val icon: Int)
private val tabs = listOf(
    Tab("Ho Jayega", "Home", R.drawable.ic_house),
    Tab("To-dos", "To-dos", R.drawable.ic_list_todo),
    Tab("Settings", "Settings", R.drawable.ic_settings),
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
class MainActivity : ComponentActivity() {
    private var tab by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tab = savedInstanceState?.getInt("tab") ?: if (App.of(this).settings.apiKey.isEmpty()) 2 else 0
        if (savedInstanceState == null) receive(intent)
        setContent {
            val settings = App.of(this).settings
            val dark = settings.theme.collectAsState().value.isDark()
            DisposableEffect(dark) {
                val bars = SystemBarStyle.auto(0, 0) { dark }
                enableEdgeToEdge(bars, bars)
                onDispose {}
            }
            // The wake-up name can be said on any tab and "Nipta do" starts on another, but both appear on this one.
            val state by App.of(this).assistant.ui.collectAsState()
            val listening = state.hearing != null
            val round = state.round != null
            LaunchedEffect(listening, round) { if (listening || round) tab = 0 }
            HoJayegaTheme(dark) {
                Scaffold(
                    topBar = {
                        TopAppBar(
                            { Text(tabs[tab].name, style = MaterialTheme.typography.titleLarge) },
                            actions = {
                                IconButton({ settings.setTheme(if (dark) ThemeMode.LIGHT else ThemeMode.DARK) }) {
                                    if (dark) LucideIcon(R.drawable.ic_sun, "Switch to light mode") else LucideIcon(R.drawable.ic_moon, "Switch to dark mode")
                                }
                            },
                        )
                    },
                    bottomBar = {
                        if (!WindowInsets.isImeVisible) NavigationBar {
                            tabs.forEachIndexed { i, it -> NavigationBarItem(tab == i, { tab = i }, { LucideIcon(it.icon) }, label = { Text(it.label) }) }
                        }
                    },
                ) { padding ->
                    Box(Modifier.padding(padding).consumeWindowInsets(padding).imePadding().fillMaxSize()) {
                        when (tab) {
                            0 -> HomeScreen()
                            1 -> TasksScreen()
                            else -> SettingsScreen()
                        }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
    }

    override fun onStart() {
        super.onStart()
        App.of(this).visible.value = true
    }

    override fun onResume() {
        super.onResume()
        ListeningService.startIfOn(this)
    }

    override fun onStop() {
        super.onStop()
        App.of(this).visible.value = false
        if (!isChangingConfigurations) App.of(this).assistant.cancelListening()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    private fun receive(intent: Intent) {
        // Opening the app from the recents screen repeats its last intent, which has been dealt with.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (intent.component?.className == NIPTA_DO) App.of(this).assistant.niptaDo(intent.getIntExtra(Reminders.EXTRA_TASK, 0).takeIf { it != 0 })
        else receiveShare(intent)
    }

    /** Shared text only waits on screen. Nothing runs until the user says what to do with it. */
    private fun receiveShare(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        tab = 0
        val assistant = App.of(this).assistant
        val file = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        if (file != null && file.scheme == "content") assistant.readDocument(file)
        else intent.getStringExtra(Intent.EXTRA_TEXT)?.let(assistant::share)
    }

    companion object {
        /** The other name of this screen in the manifest. Only this app can open it, and doing so starts "Nipta do". */
        const val NIPTA_DO = "com.hojayega.app.ui.NiptaDo"
    }
}
