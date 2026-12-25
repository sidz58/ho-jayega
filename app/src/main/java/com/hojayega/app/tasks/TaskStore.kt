package com.hojayega.app.tasks

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDateTime

@Serializable
data class Task(
    val id: Int,
    val text: String,
    /** Local date and time, such as 2026-12-28T09:00, or null when there is no deadline. */
    val due: String? = null,
    val source: String = "voice",
    val done: Boolean = false,
) {
    val dueAt: LocalDateTime? get() = due?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
}

/** The to-do list, kept in one small JSON file. */
class TaskStore(private val file: File) {
    private val state = MutableStateFlow(load())
    val tasks: StateFlow<List<Task>> = state

    fun pending(): List<Task> = state.value.filterNot { it.done }.sortedBy { it.dueAt ?: LocalDateTime.MAX }

    @Synchronized
    fun add(text: String, due: LocalDateTime?, source: String): Task {
        val task = Task((state.value.maxOfOrNull { it.id } ?: 0) + 1, text.trim(), due?.toString(), source)
        save(state.value + task)
        return task
    }

    @Synchronized
    fun setDone(id: Int, done: Boolean): Task? {
        val task = state.value.firstOrNull { it.id == id }?.copy(done = done) ?: return null
        save(state.value.map { if (it.id == id) task else it })
        return task
    }

    @Synchronized
    fun delete(id: Int): Boolean {
        if (state.value.none { it.id == id }) return false
        save(state.value.filterNot { it.id == id })
        return true
    }

    private fun save(tasks: List<Task>) {
        val temp = File(file.path + ".tmp")
        temp.writeText(Json.encodeToString(tasks))
        if (!temp.renameTo(file)) { temp.copyTo(file, overwrite = true); temp.delete() }
        state.value = tasks
    }

    private fun load(): List<Task> {
        if (!file.exists()) return emptyList()
        return try {
            Json { ignoreUnknownKeys = true }.decodeFromString(file.readText())
        } catch (e: Exception) {
            file.copyTo(File(file.path + ".broken"), overwrite = true) // keep the unreadable copy
            emptyList()
        }
    }
}
