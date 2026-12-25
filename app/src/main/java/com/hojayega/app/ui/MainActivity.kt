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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import com.hojayega.app.App

class MainActivity : ComponentActivity() {
    private var tab by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.light(0, 0), SystemBarStyle.dark(0))
        tab = savedInstanceState?.getInt("tab") ?: if (App.of(this).settings.apiKey.isEmpty()) 2 else 0
        if (savedInstanceState == null) receiveShare(intent)
        setContent {
            HoJayegaTheme {
                Scaffold(topBar = {
                    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(4.dp)) {
                        listOf("Ho Jayega", "To-dos", "Settings").forEachIndexed { i, name ->
                            TextButton(
                                { tab = i }, Modifier.semantics { selected = tab == i },
                                colors = ButtonDefaults.textButtonColors(if (tab == i) Ink else Color.Transparent, if (tab == i) Color.White else Ink),
                            ) { Text(name) }
                        }
                    }
                }) { padding ->
                    Box(Modifier.padding(top = padding.calculateTopPadding()).imePadding().fillMaxSize()) {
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveShare(intent)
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
}
