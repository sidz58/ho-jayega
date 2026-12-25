package com.hojayega.app

import android.app.UiAutomation
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityNodeInfo
import com.hojayega.app.phone.PhoneControlService
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertNotNull

fun UiAutomation.shell(command: String) =
    ParcelFileDescriptor.AutoCloseInputStream(executeShellCommand(command)).use { it.readBytes().decodeToString() }

private fun AccessibilityNodeInfo.all(): Sequence<AccessibilityNodeInfo> =
    sequenceOf(this) + (0 until childCount).asSequence().mapNotNull { getChild(it) }.flatMap { it.all() }

/** Presses the button with this text or description, in any window. */
fun UiAutomation.press(label: String): Unit = runBlocking {
    val pressed = withTimeoutOrNull(10_000) {
        while (true) {
            val roots = windows.mapNotNull { it.root } + listOfNotNull(rootInActiveWindow)
            val found = roots.firstNotNullOfOrNull { root -> root.all().firstOrNull { it.text?.toString() == label || it.contentDescription?.toString() == label } }
            val button = generateSequence(found) { it.parent }.firstOrNull { it.isClickable }
            if (button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return@withTimeoutOrNull true
            delay(100)
        }
    }
    assertNotNull("No button says $label", pressed)
}

fun UiAutomation.switchOnPhoneControl(): Unit = runBlocking {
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
