package com.hojayega.app.phone

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Reads the current screen and performs taps, typing and scrolling. It does nothing unless a task asks it to. */
class PhoneControlService : AccessibilityService() {
    @Volatile private var lastChange = 0L
    private val scope = MainScope()
    lateinit var overlay: Overlay
        private set

    override fun onServiceConnected() {
        overlay = Overlay(this)
        running.value = this
        scope.launch { Bubble(this@PhoneControlService).run() }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.packageName != packageName) lastChange = SystemClock.uptimeMillis()
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) running.value = null
        scope.cancel()
        if (::overlay.isInitialized) overlay.hide()
        super.onDestroy()
    }

    fun currentPackage(): String = rootInActiveWindow?.packageName?.toString().orEmpty()

    /** The current screen, or null when Android will not share it. */
    fun readScreen(): Screen? {
        val root = rootInActiveWindow ?: return null
        val budget = intArrayOf(1_500)
        return ScreenReader.read(root.packageName?.toString().orEmpty(), copy(root, budget, 0))
    }

    /** Waits until the screen has stopped changing, up to [maxMillis]. */
    suspend fun settle(maxMillis: Long = 3_000) {
        val end = SystemClock.uptimeMillis() + maxMillis
        delay(500)
        while (SystemClock.uptimeMillis() < end && SystemClock.uptimeMillis() - lastChange < 400) delay(100)
    }

    suspend fun waitForPackage(target: String, maxMillis: Long = 12_000): Boolean {
        val end = SystemClock.uptimeMillis() + maxMillis
        while (SystemClock.uptimeMillis() < end) {
            if (currentPackage() == target) return true
            delay(150)
        }
        return false
    }

    /** True when [element] is still on screen with the same label it had when it was read. */
    fun isCurrent(element: Element): Boolean {
        val node = element.node.ref as? AccessibilityNodeInfo ?: return false
        return node.refresh() && node.isVisibleToUser &&
            ScreenReader.labelOf(copy(node, intArrayOf(200), 0)) == element.label
    }

    suspend fun tap(element: Element): Boolean {
        val node = element.node.ref as? AccessibilityNodeInfo ?: return false
        if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        val bounds = Rect().also(node::getBoundsInScreen)
        return !bounds.isEmpty && gesture(Path().apply { moveTo(bounds.exactCenterX(), bounds.exactCenterY()) }, 60)
    }

    suspend fun type(element: Element, text: String, submit: Boolean): Boolean {
        val node = element.node.ref as? AccessibilityNodeInfo ?: return false
        if (node.isPassword) return false
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
        if (!submit) return true
        delay(300)
        node.refresh()
        return node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    suspend fun scroll(down: Boolean): Boolean {
        val screen = resources.displayMetrics
        val x = screen.widthPixels / 2f
        val high = screen.heightPixels * 0.35f
        val low = screen.heightPixels * 0.7f
        return gesture(Path().apply { moveTo(x, if (down) low else high); lineTo(x, if (down) high else low) }, 350)
    }

    /** Finds a visible node by its view id, such as WhatsApp's send button. */
    fun findByViewId(viewId: String): AccessibilityNodeInfo? =
        rootInActiveWindow?.findAccessibilityNodeInfosByViewId(viewId)?.firstOrNull { it.isVisibleToUser }

    private suspend fun gesture(path: Path, millis: Long): Boolean = suspendCancellableCoroutine { cont ->
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, millis)).build()
        val sent = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(description: GestureDescription?) { if (cont.isActive) cont.resume(true) }
            override fun onCancelled(description: GestureDescription?) { if (cont.isActive) cont.resume(false) }
        }, null)
        if (!sent && cont.isActive) cont.resume(false)
    }

    private fun copy(node: AccessibilityNodeInfo, budget: IntArray, depth: Int): UiNode {
        budget[0]--
        val children = if (node.isPassword || depth > 45) emptyList() else buildList {
            for (i in 0 until node.childCount) {
                if (budget[0] <= 0) break
                node.getChild(i)?.let { add(copy(it, budget, depth + 1)) }
            }
        }
        return UiNode(
            text = if (node.isPassword) "" else node.text?.toString().orEmpty(),
            description = node.contentDescription?.toString().orEmpty(),
            hint = node.hintText?.toString().orEmpty(),
            className = node.className?.toString().orEmpty(),
            clickable = node.isClickable && node.isEnabled,
            editable = node.isEditable && node.isEnabled,
            scrollable = node.isScrollable,
            password = node.isPassword,
            visible = node.isVisibleToUser,
            checked = if (node.isCheckable) node.isChecked else null,
            children = children,
            ref = node,
        )
    }

    companion object {
        /** The running service, or null while the user has it switched off. */
        val running = MutableStateFlow<PhoneControlService?>(null)
        val instance get() = running.value
    }
}
