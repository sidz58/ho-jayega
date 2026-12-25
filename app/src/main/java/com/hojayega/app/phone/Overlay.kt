package com.hojayega.app.phone

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.hojayega.app.App
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/** The Stop button and approval card that float above other apps while a task runs. */
class Overlay(private val service: AccessibilityService) {
    private val windows = service.getSystemService(WindowManager::class.java)
    private val density = service.resources.displayMetrics.density
    private val dark get() = App.of(service).settings.isDark
    private var stopButton: Button? = null
    private var card: View? = null

    suspend fun showStop(onStop: () -> Unit) = withContext(Dispatchers.Main) {
        if (stopButton != null) return@withContext
        val button = Button(service).apply {
            text = "■ Stop"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = rounded(BRAND, 24)
            setOnClickListener { onStop() }
        }
        windows.addView(button, params(LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply { y = dp(48); x = dp(12) })
        stopButton = button
    }

    fun hide() {
        listOfNotNull(stopButton, card).forEach { runCatching { windows.removeView(it) } }
        stopButton = null
        card = null
    }

    /** Shows [title] and [body] above the current app and waits for Yes or No. */
    suspend fun ask(title: String, body: String): Boolean = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            fun close(answer: Boolean?) {
                card?.let { runCatching { windows.removeView(it) } }
                card = null
                if (answer != null && cont.isActive) cont.resume(answer)
            }
            val view = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(if (dark) 0xFF1B2B41.toInt() else Color.WHITE, 24)
                elevation = dp(12).toFloat()
                setPadding(dp(20), dp(18), dp(20), dp(14))
                addView(label(title, 18f, bold = true))
                addView(label(body, 16f, bold = false).apply { setPadding(0, dp(8), 0, dp(12)) })
                addView(LinearLayout(service).apply {
                    addView(choice("No, stop", 0xFF4C5E73.toInt()) { close(false) }, weight())
                    addView(choice("Yes, do it", BRAND) { close(true) }, weight())
                })
            }
            windows.addView(view, params(LayoutParams.MATCH_PARENT, Gravity.BOTTOM).apply { y = dp(32) })
            card = view
            cont.invokeOnCancellation { view.post { close(null) } }
        }
    }

    private fun label(value: String, size: Float, bold: Boolean) = TextView(service).apply {
        text = value
        textSize = size
        maxLines = 12
        setTextColor(if (dark) 0xFFE3ECF6.toInt() else 0xFF122033.toInt())
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun choice(value: String, color: Int, onClick: () -> Unit) = Button(service).apply {
        text = value
        isAllCaps = false
        setTextColor(Color.WHITE)
        background = rounded(color, 26)
        filterTouchesWhenObscured = true // ignore taps if another app draws over this card
        setOnClickListener { onClick() }
    }

    private fun weight() = LinearLayout.LayoutParams(0, dp(52), 1f).apply { setMargins(dp(4), 0, dp(4), 0) }
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    private fun dp(value: Int) = (value * density).toInt()
    private fun params(width: Int, position: Int) = LayoutParams(
        width, LayoutParams.WRAP_CONTENT, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
    ).apply { gravity = position }

    private companion object { const val BRAND = 0xFF1F5FA8.toInt() }
}
