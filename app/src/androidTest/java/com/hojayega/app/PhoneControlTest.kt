package com.hojayega.app

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.UiAutomation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hojayega.app.agent.*
import com.hojayega.app.phone.PhoneControlService
import com.hojayega.app.tasks.ReminderReceiver
import com.hojayega.app.tasks.Reminders
import com.hojayega.app.tasks.TaskStore
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Runs the real tools against real apps, with scripted model replies in place of Sarvam.
 * Made for an emulator with Google apps.
 */
@RunWith(AndroidJUnit4::class)
class PhoneControlTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    // The default UiAutomation connection switches accessibility services off, including ours.
    private val automation: UiAutomation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val file = File(context.cacheDir, "test-tasks.json")
    private val store by lazy { TaskStore(file) }
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val asked = mutableListOf<String>()
    private var answer = false
    private val tools by lazy {
        PhoneTools(context, store, SafetyGate { 0.0 }, { "91" }, { title, _ -> asked += title; answer }, {})
    }

    @Before fun start(): Unit = runBlocking {
        if (PhoneControlService.instance == null) {
            // Starting a test force-stops the app, and Android then switches its accessibility service off.
            val ours = "com.hojayega.app/com.hojayega.app.phone.PhoneControlService"
            val others = shell("settings get secure enabled_accessibility_services").trim().split(':').filter { '/' in it && it != ours }
            // It also marks the service as crashed until it is switched off and on again.
            if (others.isEmpty()) shell("settings delete secure enabled_accessibility_services")
            else shell("settings put secure enabled_accessibility_services ${others.joinToString(":")}")
            delay(500)
            shell("settings put secure enabled_accessibility_services ${(others + ours).joinToString(":")}")
            shell("settings put secure accessibility_enabled 1")
        }
        withTimeoutOrNull(10_000) { while (PhoneControlService.instance == null) delay(100) }
        assertNotNull("Phone control did not start", PhoneControlService.instance)
    }

    @After fun finish() { file.delete(); shell("input keyevent KEYCODE_HOME") }

    private fun shell(command: String) =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes().decodeToString() }

    private fun run(name: String, vararg args: Pair<String, Any>) = runBlocking {
        tools.run(name, buildJsonObject {
            args.forEach { (k, v) -> put(k, when (v) { is Int -> JsonPrimitive(v); is Boolean -> JsonPrimitive(v); else -> JsonPrimitive("$v") }) }
        })
    }

    private fun idOf(screen: String, label: String) =
        Regex("\\[(\\d+)] \\w+ \"[^\"]*$label[^\"]*\"").find(screen)?.groupValues?.get(1)?.toInt() ?: error("no '$label' in:\n$screen")

    @Test fun opensAnAppAndTapsInsideIt() {
        val clock = run("open_app", "name" to "clock")
        assertTrue(clock, "com.google.android.deskclock" in clock)
        // The clock reopens on its last tab, and the open tab is not a button, so visit two others.
        val timer = run("tap", "id" to idOf(clock, if ("\"Timer" in clock) "Timer" else "Alarm"))
        val stopwatch = if ("\"Stopwatch" in timer) run("tap", "id" to idOf(timer, "Stopwatch")) else timer
        assertTrue(stopwatch, "00:00" in stopwatch || "- 00" in stopwatch)
    }

    @Test fun typesIntoAnotherApp() {
        shell("pm grant com.google.android.contacts android.permission.POST_NOTIFICATIONS") // no first-run prompt
        shell("am force-stop com.google.android.contacts") // or it reopens on its last page
        val contacts = run("open_app", "name" to "Contacts")
        val search = run("tap", "id" to idOf(contacts, "Search"))
        val input = Regex("\\[(\\d+)] input").find(search)?.groupValues?.get(1)?.toInt() ?: error("no input in:\n$search")
        val typed = run("type_text", "id" to input, "text" to "मम्मी")
        assertTrue(typed, "मम्मी" in typed)
    }

    @Test fun setsAnAlarmForTheRightDay() {
        // Alarms from earlier runs stay in the clock, so choose a time just before the next one.
        val existing = alarms.nextAlarmClock?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it.triggerTime), ZoneId.systemDefault()) }
        val at = minOf(LocalDateTime.now().plusMinutes(90), existing?.minusMinutes(1) ?: LocalDateTime.MAX)
        val result = run("set_alarm", "hour" to at.hour, "minute" to at.minute, "date" to at.toLocalDate(), "label" to "Test")
        assertTrue(result, "rings on" in result)
        runBlocking { delay(2_500) }
        val next = alarms.nextAlarmClock?.triggerTime ?: error("no alarm was set")
        val set = Instant.ofEpochMilli(next).atZone(ZoneId.systemDefault())
        assertEquals(at.hour to at.minute, set.hour to set.minute)
        assertTrue(run("set_alarm", "hour" to 6, "minute" to 0, "date" to at.toLocalDate().plusDays(5)).startsWith("Error"))
    }

    @Test fun refusesToOperateSystemSettings() {
        context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        runBlocking { PhoneControlService.instance!!.waitForPackage("com.android.settings") }
        assertTrue(run("read_screen").startsWith("Blocked"))
        assertTrue(run("scroll", "direction" to "down").startsWith("Error"))
    }

    @Test fun deletingNeedsApproval() {
        val id = store.add("doodh", null, "voice").id
        assertTrue("said no" in run("delete_task", "id" to id))
        assertEquals(1, store.pending().size)
        answer = true
        run("delete_task", "id" to id)
        assertTrue(store.pending().isEmpty())
        assertEquals(2, asked.size)
    }

    @Test fun floatingCardWaitsForTheUser() = runBlocking {
        val overlay = PhoneControlService.instance!!.overlay
        overlay.showStop {}
        for ((button, expected) in listOf("Yes, do it" to true, "No, stop" to false)) {
            val reply = async(Dispatchers.Default) { overlay.ask("Send WhatsApp to Mummy?", "मैं late हो जाऊँगा") }
            delay(1_200)
            File(context.getExternalFilesDir(null), "approval.png").outputStream().use { automation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
            press(button)
            assertEquals(expected, withTimeout(5_000) { reply.await() })
        }
        withContext(Dispatchers.Main) { overlay.hide() }
    }

    @Test fun reminderShowsANotification() {
        val app = App.of(context)
        val task = app.tasks.add("bijli ka bill", null, "bill")
        try {
            ReminderReceiver().onReceive(context, Intent().putExtra(Reminders.EXTRA_TASK, task.id))
            runBlocking { delay(500) }
            assertTrue(context.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == task.id })
        } finally {
            app.tasks.delete(task.id)
        }
    }

    @Test fun wholeLoopWorksWithScriptedReplies() = runBlocking {
        val replies = ArrayDeque(listOf(
            call("open_app", """{"name":"Clock"}"""),
            call("add_task", """{"text":"doodh lana","due":"2027-01-05T09:00"}"""),
            buildJsonObject { put("content", "हो गया") },
        ))
        assertEquals("हो गया", AgentLoop({ _, _ -> replies.removeFirst() }, tools, Tools.specs).run("system", "doodh"))
        assertEquals("doodh lana", store.pending().single().text)
        Reminders.cancel(context, store.pending().single().id)
    }

    private fun call(name: String, args: String) = buildJsonObject {
        put("content", "")
        putJsonArray("tool_calls") { addJsonObject { put("id", "1"); put("type", "function"); putJsonObject("function") { put("name", name); put("arguments", args) } } }
    }

    private fun press(label: String) {
        automation.serviceInfo = automation.serviceInfo.apply { flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        val button = automation.windows.filter { it.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
            .firstNotNullOfOrNull { it.root?.findAccessibilityNodeInfosByText(label)?.firstOrNull() } ?: error("'$label' is not on screen")
        val at = Rect().also(button::getBoundsInScreen)
        shell("input tap ${at.centerX()} ${at.centerY()}")
    }
}
