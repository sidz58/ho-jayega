package com.hojayega.app.agent

import android.Manifest.permission.CALL_PHONE
import android.Manifest.permission.READ_CONTACTS
import android.accessibilityservice.AccessibilityService
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.view.accessibility.AccessibilityNodeInfo
import com.hojayega.app.phone.*
import com.hojayega.app.sarvam.text
import com.hojayega.app.tasks.Reminders
import com.hojayega.app.tasks.TaskStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Carries out the model's tool calls on the phone. Approval is enforced here, not left to the model. */
class PhoneTools(
    private val context: Context,
    private val store: TaskStore,
    private val gate: SafetyGate,
    private val countryCode: () -> String,
    private val approve: suspend (title: String, body: String) -> Boolean,
    private val onStep: (String) -> Unit,
) : ToolRunner {
    private var screen: Screen? = null

    override suspend fun run(name: String, args: JsonObject): String = try {
        execute(name, args)
    } catch (e: CancellationException) {
        throw e
    } catch (e: ActivityNotFoundException) {
        "Error: this phone has no app that can do that."
    } catch (e: Exception) {
        "Error: ${e.message ?: e.javaClass.simpleName}"
    }

    private suspend fun execute(name: String, args: JsonObject): String = when (name) {
        "add_task" -> addTask(args)
        "list_tasks" -> describe(store)
        "complete_task" -> store.setDone(args.int("id"), true)?.let {
            Reminders.cancel(context, it.id)
            step("Done: ${it.text}")
            "Marked as done: ${it.text}"
        } ?: "Error: no to-do has that id."
        "reschedule_task" -> reschedule(args)
        "delete_task" -> deleteTask(args.int("id"))
        "set_alarm" -> setAlarm(args)
        "set_timer" -> {
            val seconds = args.int("seconds")
            require(seconds in 1..86_400) { "seconds must be between 1 and 86400" }
            launch(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds).putExtra(AlarmClock.EXTRA_SKIP_UI, true))
            step("Timer: $seconds seconds")
            "The timer request was sent to the clock app."
        }
        "create_event" -> createEvent(args)
        "find_contact" -> findContact(args)
        "send_whatsapp" -> sendWhatsApp(args)
        "call_contact" -> call(args)
        "open_app" -> openApp(args.text("name"))
        "read_screen" -> { step("Reading the screen"); look(control()) }
        "tap" -> tap(args.int("id"))
        "type_text" -> type(args)
        "scroll" -> {
            val up = args.text("direction").lowercase() == "up"
            val service = operable()
            step(if (up) "Scrolling up" else "Scrolling down")
            service.scroll(down = !up)
            service.settle()
            look(service)
        }
        "go_back" -> {
            val service = operable()
            step("Going back")
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            service.settle()
            look(service)
        }
        else -> "Error: there is no tool called $name."
    }

    // To-dos, alarms and calendar

    private fun addTask(args: JsonObject): String {
        val text = args.text("text").ifBlank { return "Error: the to-do has no text." }
        val due = args.text("due").takeIf { it.isNotBlank() }?.let { LocalDateTime.parse(it.take(16)) }
        val task = store.add(text, due, args.text("source").ifBlank { "voice" })
        Reminders.schedule(context, task)
        step("To-do: ${task.text}")
        return "Saved to-do ${task.id}: ${task.text}" + (due?.let { ", due $it. A reminder is set." } ?: ".")
    }

    private fun reschedule(args: JsonObject): String {
        val due = LocalDateTime.parse(args.text("due").take(16))
        if (!due.isAfter(LocalDateTime.now())) return "Error: $due is in the past."
        val task = store.postpone(args.int("id"), due) ?: return "Error: no to-do has that id."
        Reminders.schedule(context, task)
        step("${task.text}: ${due.format(WHEN)}")
        return "Moved to $due: ${task.text}. A reminder is set."
    }

    private suspend fun deleteTask(id: Int): String {
        val task = store.tasks.value.firstOrNull { it.id == id } ?: return "Error: no to-do has that id."
        if (!approve("Delete this to-do?", task.text)) return DECLINED
        store.delete(id)
        Reminders.cancel(context, id)
        return "Deleted: ${task.text}"
    }

    private fun setAlarm(args: JsonObject): String {
        val time = LocalTime.of(args.int("hour"), args.int("minute"))
        val now = LocalDateTime.now()
        val rings = now.toLocalDate().atTime(time).let { if (it.isAfter(now)) it else it.plusDays(1) }
        val wanted = LocalDate.parse(args.text("date"))
        if (rings.toLocalDate() != wanted) {
            return "Error: an alarm for $time would ring on ${rings.toLocalDate()}, not $wanted. Use add_task with a due time instead."
        }
        launch(
            Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, time.hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, time.minute)
                .putExtra(AlarmClock.EXTRA_MESSAGE, args.text("label").ifBlank { "Ho Jayega" })
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true),
        )
        step("Alarm: $time")
        return "The alarm request was sent to the clock app. It rings on $rings."
    }

    private fun createEvent(args: JsonObject): String {
        val start = LocalDateTime.parse(args.text("start").take(16)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val minutes = args["minutes"]?.jsonPrimitive?.intOrNull?.coerceIn(5, 1_440) ?: 60
        launch(
            Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, args.text("title"))
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start + minutes * 60_000L),
        )
        step("Calendar: ${args.text("title")}")
        return "The calendar is open with the event filled in. It is not saved until the user presses Save."
    }

    // People

    private fun findContact(args: JsonObject): String {
        if (!granted(READ_CONTACTS)) return "Error: contacts permission is off. The user can allow it in Ho Jayega's Settings tab."
        val names = (args["names"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()
        step("Looking for ${names.firstOrNull().orEmpty()}")
        val found = Contacts.search(context, names)
        if (found.isEmpty()) return "No contact matches. Try other spellings once, then ask the user."
        // The model only needs the last digits to tell numbers apart, so the full number stays on the phone.
        return found.joinToString("\n") { "id ${it.id}: ${it.name}, number ending ${it.number.filter(Char::isDigit).takeLast(3)}" }
    }

    private fun contact(args: JsonObject): Contact {
        check(granted(READ_CONTACTS)) { "contacts permission is off" }
        return Contacts.byId(context, args.text("contact_id")) ?: error("no contact has that id, use find_contact first")
    }

    private suspend fun call(args: JsonObject): String {
        val person = contact(args)
        if (!approve("Call ${person.name}?", person.number)) return DECLINED
        val uri = Uri.fromParts("tel", person.number, null)
        step("Calling ${person.name}")
        if (granted(CALL_PHONE)) {
            launch(Intent(Intent.ACTION_CALL, uri))
            return "The call to ${person.name} has started."
        }
        launch(Intent(Intent.ACTION_DIAL, uri))
        return "The dialler is open with the number. The user must press Call."
    }

    private suspend fun sendWhatsApp(args: JsonObject): String {
        val person = contact(args)
        val message = args.text("message").ifBlank { return "Error: the message is empty." }
        val app = listOf("com.whatsapp", "com.whatsapp.w4b")
            .firstOrNull { context.packageManager.getLaunchIntentForPackage(it) != null }
            ?: return "Error: WhatsApp is not installed."
        if (!approve("Send WhatsApp to ${person.name}?", "$message\n\nTo: ${person.number}")) return DECLINED

        val number = Contacts.internationalNumber(person.number, countryCode())
        step("WhatsApp to ${person.name}")
        launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$number?text=${Uri.encode(message)}")).setPackage(app))

        val drafted = "The message is typed in WhatsApp but NOT sent. The user must press Send."
        val service = PhoneControlService.instance ?: return drafted
        service.waitForPackage(app)
        repeat(20) {
            delay(400)
            val entry = service.findByViewId("$app:id/entry")
            val send = service.findByViewId("$app:id/send")
            // Press Send only if the box still holds exactly the text the user approved.
            if (entry?.text?.toString()?.trim() == message.trim() && send != null) {
                if (!send.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return drafted
                delay(800)
                val left = service.findByViewId("$app:id/entry")?.text?.toString()?.trim()
                return if (left == message.trim()) drafted else "Sent to ${person.name}."
            }
        }
        return drafted
    }

    // Other apps

    private suspend fun openApp(name: String): String {
        val wanted = name.simple().ifEmpty { return "Error: which app?" }
        val packages = context.packageManager
        val apps = packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.loadLabel(packages).toString() to it.activityInfo.packageName }
        val (label, target) = apps.firstOrNull { it.first.simple() == wanted }
            ?: apps.filter { wanted in it.first.simple() }.minByOrNull { it.first.length }
            ?: return "Error: no installed app is called $name."
        step("Opening $label")
        launch(packages.getLaunchIntentForPackage(target) ?: return "Error: $label cannot be opened.")
        SafetyGate.blockedApp(target)?.let { return "$label is open. $it Stop here and hand over to the user." }
        val service = PhoneControlService.instance ?: return "$label is open, but phone control is off, so you cannot act inside it. $TURN_ON"
        val opened = service.waitForPackage(target)
        service.settle()
        return (if (opened) "" else "$label has not come to the front yet. The screen below may belong to another app, so check before tapping.\n") + look(service)
    }

    private suspend fun tap(id: Int): String {
        val service = operable()
        val element = screen?.find(id) ?: return "Error: there is no element $id. Use the newest screen.\n${look(service)}"
        refuse(element.label, "Tap '${element.label.ifEmpty { "a button with no label" }}'?")?.let { return it }
        // The user may have taken a moment to approve, so check that the button is still the same one.
        if (!service.isCurrent(element)) return "The screen changed before the tap, so nothing was pressed.\n${look(service)}"
        step("Tapping ${element.label.ifEmpty { "a button" }.take(40)}")
        val pressed = service.tap(element)
        service.settle()
        return (if (pressed) "" else "Error: the tap did not work.\n") + look(service)
    }

    private suspend fun type(args: JsonObject): String {
        val service = operable()
        val element = screen?.find(args.int("id")) ?: return "Error: that element does not exist. Use the newest screen.\n${look(service)}"
        if (element.role != "input") return "Error: element ${element.id} is not an input. Tap it first if it opens a search box."
        val text = args.text("text")
        val submit = args["submit"]?.jsonPrimitive?.booleanOrNull ?: false
        if (submit) {
            refuse("Press enter in '${element.label.ifEmpty { "text box" }}' with the text '$text'", "Submit this text?\n$text")?.let { return it }
        }
        if (!service.isCurrent(element)) return "The screen changed, so nothing was typed.\n${look(service)}"
        step("Typing ${text.take(40)}")
        val typed = service.type(element, text, submit)
        service.settle()
        return (if (typed) "" else "Error: typing or pressing enter did not work.\n") + look(service)
    }

    /** Null when the action may go ahead, otherwise the reason to give the model. */
    private suspend fun refuse(label: String, question: String): String? {
        val current = screen ?: return "Error: read the screen first."
        return when (val decision = gate.check(ScreenAction(current.packageName, label, current.lines.joinToString("\n")))) {
            Decision.Allow -> null
            is Decision.Block -> "Blocked: ${decision.reason}"
            is Decision.Ask -> if (approve(question, "${decision.reason}.\nApp: ${appName(current.packageName)}")) null else DECLINED
        }
    }

    private suspend fun look(service: PhoneControlService): String {
        // A slow app can be in front for a few seconds before it has anything to read.
        var current = service.readScreen()
        repeat(12) {
            if (current?.lines.isNullOrEmpty()) { delay(400); current = service.readScreen() }
        }
        val screen = current ?: return "Error: Android hides this screen from the agent. It is probably a permission prompt or a secure page. Ask the user to deal with it and then try again."
        SafetyGate.blockedApp(screen.packageName)?.let { this.screen = null; return "Blocked: $it" }
        this.screen = screen
        return "${AgentLoop.SCREEN_TAG}\n${screen.render()}\n</screen>"
    }

    private fun control() = PhoneControlService.instance ?: error("phone control is off. $TURN_ON")

    /** Phone control, but only while an app the agent is allowed to operate is in front. */
    private fun operable(): PhoneControlService {
        val service = control()
        SafetyGate.blockedApp(service.currentPackage())?.let { error(it) }
        return service
    }

    private fun launch(intent: Intent) {
        // Android lets a running accessibility service open screens while our own app is in the background.
        (PhoneControlService.instance ?: context).startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun appName(packageName: String) = runCatching {
        val packages = context.packageManager
        packages.getApplicationLabel(packages.getApplicationInfo(packageName, 0)).toString()
    }.getOrDefault(packageName)

    private fun granted(permission: String) = context.checkSelfPermission(permission) == PERMISSION_GRANTED
    private fun step(text: String) = onStep(text)
    private fun String.simple() = lowercase().filter(Char::isLetterOrDigit)
    private fun JsonObject.int(key: String): Int =
        (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt() ?: throw IllegalArgumentException("$key must be a number")

    companion object {
        private val WHEN = DateTimeFormatter.ofPattern("d MMM, h:mm a")
        const val DECLINED = "The user said no. Do not try this again."
        private const val TURN_ON = "The user can switch it on in Ho Jayega's Settings tab."

        fun describe(store: TaskStore): String =
            store.pending().joinToString("\n") { "id ${it.id}: ${it.text}" + (it.due?.let { d -> " (due $d)" } ?: "") }
                .ifEmpty { "None" }
    }
}
