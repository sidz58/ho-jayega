package com.hojayega.app

import com.hojayega.app.audio.WakeName
import org.junit.Assert.*
import org.junit.Test

class WakeNameTest {
    /** Really learned from one voice. The first group woke the app hundreds of times in 40 minutes of ordinary Hindi speech. */
    private val everydayWords = setOf("HH IY1 R", "HH IY1 T ER0", "HH EY1 T AH0", "HH EY1 T ER0", "x iè x ie", "h ēi zh e")
    private val theName = setOf("h ēi j iě y a", "h ēi zh ì y a", "HH EY1 JH IY1 AH0")

    @Test fun learnsOnlySoundsThatAreLikeTheName() =
        assertEquals(theName, WakeName.JAYA.plausible(everydayWords + theName))

    @Test fun oneNameDoesNotLearnAnother() = assertTrue(WakeName.BUDDY.plausible(theName).isEmpty())

    @Test fun learnedSoundsNeedACloserMatch() {
        val keywords = WakeName.JAYA.keywords(everydayWords + theName).split('/')
        assertTrue("h ēi zh ì y a :1.0 #0.35 @NAME" in keywords)
        assertTrue("HH EY1 JH AY1 AH0 :2.0 #0.1 @NAME" in keywords)
        assertEquals("a built-in version is not listed twice", keywords.size, keywords.map { it.substringBefore(" :") }.toSet().size)
        assertFalse(keywords.any { it.startsWith("HH IY1") })
    }

    @Test fun everySoundIsOneTheDetectorKnows() {
        val known = java.io.File("src/main/assets/wake/tokens.txt").readLines().map { it.substringBefore(' ') }.toSet()
        for (name in WakeName.entries) for (keyword in name.keywords(emptySet()).split('/')) {
            keyword.substringBefore(" :").split(' ').forEach { assertTrue("$it in ${name.phrase}", it in known) }
        }
    }
}
