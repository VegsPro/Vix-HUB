package com.vixhub.ms

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class AgentMemoryEntry(
    val id: String,
    val type: String,
    val title: String,
    val content: String,
    val createdAt: Long
)

/** Bounded, project-isolated memory. API credentials are never intentionally stored here. */
object AgentMemoryStore {
    private const val MAX_ENTRIES = 60
    private const val MAX_CONTENT = 1200
    private const val MAX_CONTEXT = 6000

    private fun key(project: String): String =
        "agent_memory_" + project.replace(Regex("[^A-Za-z0-9_]"), "_").take(48)

    private fun clean(value: String, limit: Int): String {
        var result = value
            .replace(Regex("(?i)Bearer\\s+[A-Za-z0-9._~+/-]+=*"), "Bearer [REDACTED]")
            .replace(Regex("(?i)(ghp_|github_pat_|sk-|AIza)[A-Za-z0-9_\\-]{12,}"), "[REDACTED_TOKEN]")
            .replace(
                Regex("(?i)(api[_-]?key|access[_-]?token|client[_-]?secret|password)\\s*[:=]\\s*[\"']?[^\\s,\"']+"),
                "\${'
            )
        if (result.length > limit) result = result.take(limit)
        return result.trim()
    }

    fun load(prefs: SharedPreferences, project: String): List<AgentMemoryEntry> {
        if (project.isBlank()) return emptyList()
        val raw = prefs.getString(key(project), null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val title = clean(item.optString("title"), 100)
                val body = clean(item.optString("content"), MAX_CONTENT)
                if (title.isBlank() || body.isBlank()) null else AgentMemoryEntry(
                    item.optString("id").ifBlank { UUID.randomUUID().toString() },
                    item.optString("type", "note").take(24),
                    title,
                    body,
                    item.optLong("createdAt", System.currentTimeMillis())
                )
            }.takeLast(MAX_ENTRIES)
        }.getOrDefault(emptyList())
    }

    fun add(
        prefs: SharedPreferences,
        project: String,
        type: String,
        title: String,
        content: String
    ): AgentMemoryEntry? {
        if (project.isBlank()) return null
        val safeTitle = clean(title, 100)
        val safeContent = clean(content, MAX_CONTENT)
        if (safeTitle.isBlank() || safeContent.isBlank()) return null
        val entry = AgentMemoryEntry(
            UUID.randomUUID().toString(),
            type.take(24).ifBlank { "note" },
            safeTitle,
            safeContent,
            System.currentTimeMillis()
        )
        val updated = (load(prefs, project) + entry).takeLast(MAX_ENTRIES)
        persist(prefs, project, updated)
        return entry
    }

    fun remove(prefs: SharedPreferences, project: String, id: String) {
        if (project.isBlank()) return
        persist(prefs, project, load(prefs, project).filterNot { it.id == id })
    }

    fun clear(prefs: SharedPreferences, project: String) {
        if (project.isNotBlank()) prefs.edit().remove(key(project)).apply()
    }

    fun context(prefs: SharedPreferences, project: String): String {
        val entries = load(prefs, project).takeLast(20)
        if (entries.isEmpty()) return "Память проекта пока пуста."
        val rendered = entries.joinToString("\n") {
            "[${it.type}] ${it.title}: ${it.content}"
        }
        return if (rendered.length <= MAX_CONTEXT) rendered else rendered.takeLast(MAX_CONTEXT)
    }

    private fun persist(prefs: SharedPreferences, project: String, entries: List<AgentMemoryEntry>) {
        val array = JSONArray()
        entries.takeLast(MAX_ENTRIES).forEach { entry ->
            array.put(JSONObject()
                .put("id", entry.id)
                .put("type", entry.type)
                .put("title", clean(entry.title, 100))
                .put("content", clean(entry.content, MAX_CONTENT))
                .put("createdAt", entry.createdAt))
        }
        prefs.edit().putString(key(project), array.toString()).apply()
    }
}
 }1=[REDACTED]"
            )
        if (result.length > limit) result = result.take(limit)
        return result.trim()
    }

    fun load(prefs: SharedPreferences, project: String): List<AgentMemoryEntry> {
        if (project.isBlank()) return emptyList()
        val raw = prefs.getString(key(project), null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val title = clean(item.optString("title"), 100)
                val body = clean(item.optString("content"), MAX_CONTENT)
                if (title.isBlank() || body.isBlank()) null else AgentMemoryEntry(
                    item.optString("id").ifBlank { UUID.randomUUID().toString() },
                    item.optString("type", "note").take(24),
                    title,
                    body,
                    item.optLong("createdAt", System.currentTimeMillis())
                )
            }.takeLast(MAX_ENTRIES)
        }.getOrDefault(emptyList())
    }

    fun add(
        prefs: SharedPreferences,
        project: String,
        type: String,
        title: String,
        content: String
    ): AgentMemoryEntry? {
        if (project.isBlank()) return null
        val safeTitle = clean(title, 100)
        val safeContent = clean(content, MAX_CONTENT)
        if (safeTitle.isBlank() || safeContent.isBlank()) return null
        val entry = AgentMemoryEntry(
            UUID.randomUUID().toString(),
            type.take(24).ifBlank { "note" },
            safeTitle,
            safeContent,
            System.currentTimeMillis()
        )
        val updated = (load(prefs, project) + entry).takeLast(MAX_ENTRIES)
        persist(prefs, project, updated)
        return entry
    }

    fun remove(prefs: SharedPreferences, project: String, id: String) {
        if (project.isBlank()) return
        persist(prefs, project, load(prefs, project).filterNot { it.id == id })
    }

    fun clear(prefs: SharedPreferences, project: String) {
        if (project.isNotBlank()) prefs.edit().remove(key(project)).apply()
    }

    fun context(prefs: SharedPreferences, project: String): String {
        val entries = load(prefs, project).takeLast(20)
        if (entries.isEmpty()) return "Память проекта пока пуста."
        val rendered = entries.joinToString("\\n") {
            "[${it.type}] ${it.title}: ${it.content}"
        }
        return if (rendered.length <= MAX_CONTEXT) rendered else rendered.takeLast(MAX_CONTEXT)
    }

    private fun persist(prefs: SharedPreferences, project: String, entries: List<AgentMemoryEntry>) {
        val array = JSONArray()
        entries.takeLast(MAX_ENTRIES).forEach { entry ->
            array.put(JSONObject()
                .put("id", entry.id)
                .put("type", entry.type)
                .put("title", clean(entry.title, 100))
                .put("content", clean(entry.content, MAX_CONTENT))
                .put("createdAt", entry.createdAt))
        }
        prefs.edit().putString(key(project), array.toString()).apply()
    }
}
