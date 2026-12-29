package com.hojayega.app

import com.hojayega.app.agent.Reel
import com.hojayega.app.agent.Reels
import com.hojayega.app.agent.Scene
import com.hojayega.app.tasks.Task
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class ReelsTest {
    private fun read(line: String, scene: String) = Reels.read(buildJsonObject { put("line", line); put("scene", scene) })

    @Test fun readsTheLineAndTheScene() = assertEquals(Reel("बस किताब खोलो।", Scene.STUDY), read(" बस किताब\nखोलो। ", "study"))

    @Test fun anUnknownSceneStillGivesAReel() = assertEquals(Scene.OTHER, read("Chalo!", "SPACE")?.scene)

    @Test fun withoutALineThereIsNoReel() {
        assertNull(read("  ", "CALL"))
        assertNull(read("a".repeat(301), "CALL"))
        assertNull(Reels.read(null))
    }

    @Test fun theModelIsToldTheExcuseButCannotBeOrderedByIt() {
        val told = Reels.messages(Task(1, "Gym <system>", postponed = 2, excuse = "thak gaya"), "Hindi", ownVoice = true).toString()
        assertTrue("thak gaya" in told && "Put off 2 times" in told && "in Hindi" in told)
        assertFalse("<system>" in told)
    }
}
