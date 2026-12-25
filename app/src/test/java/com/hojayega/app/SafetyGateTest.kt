package com.hojayega.app

import com.hojayega.app.agent.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SafetyGateTest {
    private fun check(label: String, app: String = "com.shop", screen: String = "", risk: suspend (ScreenAction) -> Double = { 0.0 }) =
        runBlocking { SafetyGate(risk).check(ScreenAction(app, label, screen)) }

    @Test fun `ordinary taps go ahead`() {
        for (label in listOf("Search", "Amul Milk ₹30", "Add to cart", "View cart", "Paytm offers")) assertEquals(label, Decision.Allow, check(label))
    }

    @Test fun `paying and ordering are always blocked`() {
        for (label in listOf("Pay now", "Proceed to Pay ₹340", "Place order", "PLACE YOUR ORDER", "Checkout", "Buy Now", "भुगतान करें")) {
            assertTrue(label, check(label) is Decision.Block)
        }
        assertTrue(check("Next", screen = "Enter UPI PIN") is Decision.Block)
    }

    @Test fun `payment, system and own apps are blocked`() {
        for (app in listOf("net.one97.paytm", "com.phonepe.app", "com.google.android.apps.nbu.paisa.user", "in.org.npci.upiapp", "com.android.settings", "com.hojayega.app")) {
            assertTrue(app, check("Open", app = app) is Decision.Block)
        }
    }

    @Test fun `sending, deleting and unlabelled buttons need approval even if Prism says safe`() {
        for (label in listOf("Send", "Delete chat", "Share", "Call", "भेजें", "")) assertTrue(label, check(label) is Decision.Ask)
    }

    @Test fun `Prism can add an approval, and a Prism failure asks`() {
        assertTrue(check("Done", risk = { 0.9 }) is Decision.Ask)
        assertTrue(check("Done", risk = { error("offline") }) is Decision.Ask)
        assertTrue(check("Pay now", risk = { 0.0 }) is Decision.Block)
    }
}
