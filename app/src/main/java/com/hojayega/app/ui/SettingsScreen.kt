package com.hojayega.app.ui

import android.Manifest.permission.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import android.os.Build
import android.provider.Settings.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.hojayega.app.App
import com.hojayega.app.phone.PhoneControlService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val app = App.of(context)
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(app.settings.apiKey.isNotEmpty()) }
    var country by remember { mutableStateOf(app.settings.countryCode) }
    var speak by remember { mutableStateOf(app.settings.speakReplies) }
    var results by remember { mutableStateOf(emptyList<CheckResult>()) }
    var checking by remember { mutableStateOf(false) }
    // Permissions change outside the app, so look again every second while this tab is open.
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1_000); tick++ } }
    val permissions = rememberLauncherForActivityResult(RequestMultiplePermissions()) { tick++ }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Heading("1. Sarvam API key")
        Text(if (saved) "A key is saved on this phone, encrypted." else "Create a key at indus.sarvam.ai/key-management and paste it here.")
        OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), label = { Text(if (saved) "Replace key" else "API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ app.settings.apiKey = key; key = ""; saved = true }, enabled = key.isNotBlank()) { Text("Save key") }
            OutlinedButton({
                checking = true
                scope.launch { try { checkSarvam(context) { results = it } } finally { checking = false } }
            }, enabled = saved && !checking) { Text(if (checking) "Testing…" else "Test connection") }
        }
        results.forEach { Text("${if (it.error == null) "✓" else "✗"} ${it.name}${it.error?.let { e -> ": $e" } ?: ""}", color = if (it.error == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error) }

        HorizontalDivider()
        Heading("2. Permissions")
        tick.let {
            Status("Microphone", context.has(RECORD_AUDIO))
            Status("Contacts, to find people you name", context.has(READ_CONTACTS))
            Status("Phone, to place calls you approve", context.has(CALL_PHONE))
            if (Build.VERSION.SDK_INT >= 33) Status("Notifications, for reminders", context.has(POST_NOTIFICATIONS))
        }
        Button({
            permissions.launch(buildList {
                add(RECORD_AUDIO); add(READ_CONTACTS); add(CALL_PHONE)
                if (Build.VERSION.SDK_INT >= 33) add(POST_NOTIFICATIONS)
            }.toTypedArray())
        }) { Text("Allow") }

        HorizontalDivider()
        Heading("3. Phone control")
        tick.let { Status("Ho Jayega in Accessibility settings", PhoneControlService.instance != null) }
        Text("This lets the agent read the screen and tap for you. It works only while a task is running, and the screen text for that task is sent to Sarvam. If the switch is greyed out, open App info, tap the three dots and choose \"Allow restricted settings\".")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ context.startActivity(Intent(ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("Accessibility") }
            OutlinedButton({ context.startActivity(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }) { Text("App info") }
        }

        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Speak replies aloud", Modifier.weight(1f))
            Switch(speak, { speak = it; app.settings.speakReplies = it })
        }
        OutlinedTextField(country, { value -> country = value.filter(Char::isDigit).take(3); if (country.isNotEmpty()) app.settings.countryCode = country },
            label = { Text("Country code for contacts saved without one") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        TextButton(app.assistant::clear) { Text("Clear conversation") }
    }
}

@Composable private fun Heading(text: String) = Text(text, style = MaterialTheme.typography.titleMedium)
@Composable private fun Status(text: String, ok: Boolean) = Text((if (ok) "✓ " else "○ ") + text)
private fun Context.has(permission: String) = checkSelfPermission(permission) == PERMISSION_GRANTED
