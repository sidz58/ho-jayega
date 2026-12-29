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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

private class Tab(val name: String, val label: String, val icon: Int)
private val tabs = listOf(
    Tab("Ho Jayega", "Home", R.drawable.ic_house),
    Tab("Jhalak", "Jhalak", R.drawable.ic_clapperboard),
    Tab("Settings", "Settings", R.drawable.ic_settings),
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
class MainActivity : ComponentActivity() {
    private var tab by mutableIntStateOf(0)
    /** Whether the Jhalak tab shows the plain list instead of the reels. */
    private var asList by mutableStateOf(false)
    /** True from "Do it" on a reel until that to-do is dealt with. Then the reels come back. */
    private var fromReel by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tab = savedInstanceState?.getInt("tab") ?: if (App.of(this).settings.apiKey.isEmpty()) 2 else 0
        asList = savedInstanceState?.getBoolean("asList") ?: false
        if (savedInstanceState == null) receive(intent)
        setContent {
            val settings = App.of(this).settings
            val dark = settings.theme.collectAsState().value.isDark()
            val reels = tab == 1 && !asList
            DisposableEffect(dark, reels) {
                // A reel reaches up behind the clock, and is dark in both themes.
                enableEdgeToEdge(SystemBarStyle.auto(0, 0) { dark || reels }, SystemBarStyle.auto(0, 0) { dark })
                onDispose {}
            }
            // The wake-up name can be said on any tab and "Nipta do" starts on another, but both appear on this one.
            val state by App.of(this).assistant.ui.collectAsState()
            val listening = state.hearing != null
            val round = state.round != null
            LaunchedEffect(listening, round) { if (listening || round) tab = 0 }
            val idle = state.busy == null && !listening && !round
            LaunchedEffect(idle, fromReel) {
                if (!fromReel || !idle) return@LaunchedEffect
                delay(2_500) // time to read how it went
                App.of(this@MainActivity).assistant.voice.first { it == null }
                fromReel = false
                tab = 1
            }
            HoJayegaTheme(dark) {
                Scaffold(
                    topBar = {
                        if (!reels) TopAppBar(
                            { Text(tabs[tab].name, style = MaterialTheme.typography.titleLarge) },
                            actions = {
                                if (tab == 1) IconButton({ asList = false }) { LucideIcon(R.drawable.ic_clapperboard, "Show as reels") }
                                IconButton({ settings.setTheme(if (dark) ThemeMode.LIGHT else ThemeMode.DARK) }) {
                                    if (dark) LucideIcon(R.drawable.ic_sun, "Switch to light mode") else LucideIcon(R.drawable.ic_moon, "Switch to dark mode")
                                }
                            },
                        )
                    },
                    bottomBar = {
                        if (!WindowInsets.isImeVisible) NavigationBar {
                            tabs.forEachIndexed { i, it -> NavigationBarItem(tab == i, { tab = i; fromReel = false }, { LucideIcon(it.icon) }, label = { Text(it.label) }) }
                        }
                    },
                ) { padding ->
                    val room = if (reels) PaddingValues(bottom = padding.calculateBottomPadding()) else padding
                    Box(Modifier.padding(room).consumeWindowInsets(room).imePadding().fillMaxSize()) {
                        when (tab) {
                            0 -> HomeScreen()
                            1 -> if (asList) TasksScreen() else JhalakScreen(
                                onList = { asList = true },
                                onDo = { id -> fromReel = true; App.of(this@MainActivity).assistant.niptaDo(id) },
                            )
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
        outState.putBoolean("asList", asList)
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
