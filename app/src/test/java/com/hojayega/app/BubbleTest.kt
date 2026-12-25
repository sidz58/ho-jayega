package com.hojayega.app

import com.hojayega.app.agent.AssistantState
import com.hojayega.app.agent.Line
import com.hojayega.app.agent.Who
import com.hojayega.app.phone.bubbleWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BubbleTest {
    private val asked = listOf(Line(Who.USER, "Doodh cart me daal do"))

    @Test fun showsTheWordsWhileListening() =
        assertEquals("Doodh cart", AssistantState(asked, hearing = "Doodh cart").bubbleWords())

    @Test fun shrinksWhileWorkingSoTheAppUnderneathIsVisible() =
        assertNull(AssistantState(asked + Line(Who.STEP, "Opened Blinkit"), busy = "Working on it").bubbleWords())

    @Test fun showsTheReplyWhileTheVoiceIsPrepared() =
        assertEquals("हो गया", AssistantState(asked + Line(Who.ASSISTANT, "हो गया"), busy = "Getting the voice ready").bubbleWords())
}
