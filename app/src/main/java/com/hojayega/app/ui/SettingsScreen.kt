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
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.hojayega.app.App
import com.hojayega.app.R
import com.hojayega.app.ThemeMode
import com.hojayega.app.phone.PhoneControlService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.horizontalScroll
import com.hojayega.app.sarvam.Language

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

    val theme by app.settings.theme.collectAsState()
    val allowed = tick.let { neededPermissions.all { context.has(it) } }
    val controlled = tick.let { PhoneControlService.instance != null }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(14.dp)) {
        Section(R.drawable.ic_palette, "Appearance") {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(ThemeMode.SYSTEM to "Auto", ThemeMode.LIGHT to "Light", ThemeMode.DARK to "Dark").forEachIndexed { i, (mode, name) ->
                    SegmentedButton(theme == mode, { app.settings.setTheme(mode) }, SegmentedButtonDefaults.itemShape(i, 3), icon = {}) { Text(name) }
                }
            }
        }

        Section(R.drawable.ic_key_round, "Sarvam API key", saved) {
            Note(if (saved) "A key is saved on this phone, encrypted." else "Create a key at indus.sarvam.ai/key-management and paste it here.")
            OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), label = { Text(if (saved) "Replace key" else "API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ app.settings.apiKey = key; key = ""; saved = true }, enabled = key.isNotBlank()) { Text("Save key") }
                OutlinedButton({
                    checking = true
                    scope.launch { try { checkSarvam(context) { results = it } } finally { checking = false } }
                }, enabled = saved && !checking) { Text(if (checking) "Testing…" else "Test connection") }
            }
            results.forEach { Status(it.name + (it.error?.let { e -> ": $e" } ?: ""), it.error == null, failed = it.error != null) }
        }

        Section(R.drawable.ic_shield_check, "Permissions", allowed) {
            tick.let {
                Status("Microphone", context.has(RECORD_AUDIO))
                Status("Contacts, to find people you name", context.has(READ_CONTACTS))
                Status("Phone, to place calls you approve", context.has(CALL_PHONE))
                if (Build.VERSION.SDK_INT >= 33) Status("Notifications, for reminders", context.has(POST_NOTIFICATIONS))
            }
            if (!allowed) Button({ permissions.launch(neededPermissions.toTypedArray()) }) { Text("Allow") }
        }

        Section(R.drawable.ic_hand, "Phone control", controlled) {
            Status("Ho Jayega in Accessibility settings", controlled)
            Note("This lets the agent read the screen and tap for you. It works only while a task is running, and the screen text for that task is sent to Sarvam. If the switch is greyed out, open App info, tap the three dots and choose \"Allow restricted settings\".")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ context.startActivity(Intent(ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("Accessibility") }
                OutlinedButton({ context.startActivity(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }) { Text("App info") }
            }
        }

        WakeSection(tick.let { context.has(RECORD_AUDIO) }, controlled)

        FutureSection()

        Section(R.drawable.ic_volume_2, "Voice and contacts") {
            Row(Modifier.fillMaxWidth().toggleable(speak, role = Role.Switch) { speak = it; app.settings.speakReplies = it }, verticalAlignment = Alignment.CenterVertically) {
                Text("Speak replies aloud", Modifier.weight(1f))
                Switch(speak, null)
            }
            Note("Reply language")
            var language by remember { mutableStateOf(app.settings.language) }
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                (listOf(null) + Language.entries).forEach { option ->
                    FilterChip(language == option, { language = option; app.settings.language = option }, { Text(option?.label ?: "Auto") })
                }
            }
            OutlinedTextField(country, { value -> country = value.filter(Char::isDigit).take(3); if (country.isNotEmpty()) app.settings.countryCode = country },
                label = { Text("Country code for contacts saved without one") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        TextButton(app.assistant::clear, Modifier.align(Alignment.CenterHorizontally)) { Text("Clear conversation") }
    }
}

private val neededPermissions = buildList {
    add(RECORD_AUDIO); add(READ_CONTACTS); add(CALL_PHONE)
    if (Build.VERSION.SDK_INT >= 33) add(POST_NOTIFICATIONS)
}

@Composable
fun Section(@DrawableRes icon: Int, title: String, ready: Boolean = false, content: @Composable ColumnScope.() -> Unit) =
    Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.large, MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(18.dp), Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LucideIcon(icon, null, Modifier.size(22.dp), MaterialTheme.colorScheme.primary)
                Text(title, Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.titleMedium)
                if (ready) LucideIcon(R.drawable.ic_circle_check, "Ready", Modifier.size(22.dp), MaterialTheme.colorScheme.tertiary)
            }
            content()
        }
    }

@Composable
fun Note(text: String) = Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)

@Composable
private fun Status(text: String, ok: Boolean, failed: Boolean = false) = Row {
    val colors = MaterialTheme.colorScheme
    LucideIcon(
        if (ok) R.drawable.ic_circle_check else if (failed) R.drawable.ic_circle_alert else R.drawable.ic_circle,
        if (ok) "Ready" else if (failed) "Failed" else "Not allowed yet", Modifier.padding(top = 2.dp).size(18.dp),
        if (ok) colors.tertiary else if (failed) colors.error else colors.outline,
    )
    Text(text, Modifier.padding(start = 10.dp), if (failed) colors.error else colors.onSurface, style = MaterialTheme.typography.bodyMedium)
}

private fun Context.has(permission: String) = checkSelfPermission(permission) == PERMISSION_GRANTED
