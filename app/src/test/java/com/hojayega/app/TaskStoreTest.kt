package com.hojayega.app

import com.hojayega.app.phone.Contacts
import com.hojayega.app.tasks.TaskStore
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDateTime

class TaskStoreTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun `survives a restart and sorts by due date`() {
        val file = folder.root.resolve("tasks.json")
        val store = TaskStore(file)
        store.add("no date", null, "voice")
        store.add("later", LocalDateTime.of(2027, 1, 5, 9, 0), "bill")
        val soon = store.add("sooner", LocalDateTime.of(2026, 12, 28, 9, 0), "voice")
        assertEquals(listOf("sooner", "later", "no date"), TaskStore(file).pending().map { it.text })
        store.setDone(soon.id, true)
        store.delete(1)
        assertEquals(listOf("later"), TaskStore(file).pending().map { it.text })
        assertNull(store.setDone(99, true))
    }

    @Test fun `postponing moves a to-do and counts it, also for lists saved by older versions`() {
        val file = folder.root.resolve("tasks.json").apply { writeText("""[{"id":7,"text":"gym","due":"2026-12-20T09:00"}]""") }
        val store = TaskStore(file)
        assertEquals(0, store.pending().single().postponed)
        repeat(2) { store.postpone(7, LocalDateTime.of(2026, 12, 28 + it, 9, 0)) }
        val gym = TaskStore(file).pending().single()
        assertEquals("2026-12-29T09:00" to 2, gym.due to gym.postponed)
        assertNull(store.postpone(99, LocalDateTime.now()))
    }

    @Test fun `a damaged file is kept aside`() {
        val file = folder.root.resolve("tasks.json").apply { writeText("{broken") }
        assertTrue(TaskStore(file).pending().isEmpty())
        assertEquals("{broken", folder.root.resolve("tasks.json.broken").readText())
    }

    @Test fun `builds whatsapp numbers`() {
        assertEquals("919876543210", Contacts.internationalNumber("98765 43210", "91"))
        assertEquals("919876543210", Contacts.internationalNumber("09876543210", "91"))
        assertEquals("4915112345678", Contacts.internationalNumber("+49 151 12345678", "91"))
        assertEquals("4915112345678", Contacts.internationalNumber("004915112345678", "91"))
    }
}
