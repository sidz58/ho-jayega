package com.hojayega.app.agent

import kotlinx.coroutines.CancellationException

sealed interface Decision {
    data object Allow : Decision
    data class Ask(val reason: String) : Decision
    data class Block(val reason: String) : Decision
}

/** One tap, or one "type and press enter", inside another app. */
data class ScreenAction(val packageName: String, val label: String, val screenText: String)

/**
 * Decides whether a screen action may run. The fixed rules come first. Prism can only add an approval
 * step: it never overrides a rule, and if it fails the user is asked.
 */
class SafetyGate(private val risk: suspend (ScreenAction) -> Double) {

    suspend fun check(action: ScreenAction): Decision {
        blockedApp(action.packageName)?.let { return Decision.Block(it) }
        if (PAYMENT_SCREEN.containsMatchIn(action.screenText)) {
            return Decision.Block("This is a payment screen. The user must finish it themselves.")
        }
        if (PAY.containsMatchIn(action.label)) {
            return Decision.Block("'${action.label}' orders or pays. The user must do that step themselves.")
        }
        if (action.label.isBlank()) return Decision.Ask("This button has no label")
        // The word lists below only know English, Hindi and a little Marathi.
        if (action.label.any { it.isLetter() && it > '\u024F' && it !in '\u0900'..'\u097F' }) return Decision.Ask("This button is in a language the safety rules cannot read")
        if (SENSITIVE.containsMatchIn(action.label)) return Decision.Ask("This may send, share, delete or confirm something")
        val probability = try {
            risk(action)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Decision.Ask("The safety check is unavailable")
        }
        return if (probability < ASK_ABOVE) Decision.Allow else Decision.Ask("This may be hard to undo")
    }

    companion object {
        const val RISK_QUESTION =
            "An assistant is about to press the control in `label` in a phone app. Would that press itself " +
                "immediately send a message, make a call, spend money, place an order, delete data, share data, " +
                "or change an account? Opening pages, searching, choosing options and adding items to a cart do not count."
        private const val ASK_ABOVE = 0.5

        /** Why the agent may not operate this app, or null when it may. */
        fun blockedApp(packageName: String): String? {
            val name = packageName.lowercase()
            return when {
                name.startsWith("com.hojayega") -> "The agent cannot operate its own app."
                SYSTEM.any(name::contains) -> "The agent cannot change settings, permissions or installed apps."
                MONEY.any(name::contains) -> "The agent does not operate payment or banking apps. The user takes over here."
                else -> null
            }
        }

        private val MONEY = listOf(
            "bank", "upi", "paytm", "phonepe", "paisa", "wallet", "spay", "dreamplug", "mobikwik", "freecharge",
            "com.sbi", "yono", "hdfc", "icici", "axis.mobile", "kotak", "paypal", "revolut", "zerodha", "groww",
        )
        private val SYSTEM = listOf("com.android.settings", "packageinstaller", "permissioncontroller", "com.android.vending", "com.android.systemui")

        private val PAY = Regex(
            "\\b(pay|buy now|order now|check ?out|(place|confirm|complete) (your )?(order|payment|booking|purchase))\\b|भुगतान|पेमेंट",
            RegexOption.IGNORE_CASE,
        )
        private val SENSITIVE = Regex(
            "\\b(send|call|delete|remove|share|post|publish|submit|confirm|transfer|book|accept|allow|install|unsubscribe|log ?out|sign ?out|block|report)\\b|भेजें|भेजो|पाठवा|हटवा|कॉल|हटाएं|मिटाएं|शेयर|साझा",
            RegexOption.IGNORE_CASE,
        )
        private val PAYMENT_SCREEN = Regex("\\b(upi pin|enter pin|cvv|card number|one[- ]time password)\\b", RegexOption.IGNORE_CASE)
    }
}
