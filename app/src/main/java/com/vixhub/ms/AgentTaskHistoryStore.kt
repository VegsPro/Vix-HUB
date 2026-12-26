package com.vixhub.ms

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

internal data class AgentTaskHistoryEntry(
    val id: String,
    val task: String,
    val status: String,
    val stage: String = "",
    val result: String = "",
    val error: String = "",
    val events: List<AgentRunEvent> = emptyList(),
    val pendingChanges: List<AgentFileChange> = emptyList(),
    val pendingCommands: List<AgentCommandProposal> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

internal object AgentTaskHistoryStore {
    private const val VERSION = 1
    private const val MAX_ENTRIES = 30
    private const val MAX_RESULT = 24_000
    private const val MAX_EVENTS = 80
    private const val MAX_PROPOSAL_BYTES_PER_TASK = 512 * 1024

    private fun file(root: File, project: String): File {
        require(project.isNotBlank())
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(project.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(File(root, "agent-history"), "$digest.json")
    }

    private fun clean(value: String, limit: Int): String = value
        .replace(Regex("""(?i)(authorization\s*[:=]\s*)(?:Bearer\s+)?[^\s"',}]+"""), "$1[REDACTED]")
        .replace(Regex("""(?i)(api[_-]?key|access[_-]?token|refresh[_-]?token|client[_-]?secret|password|secret)(\s*[=:]\s*["']?)[^\s"',}]+"""), "$1$2[REDACTED]")
        .replace(Regex("""(?i)Bearer\s+[A-Za-z0-9._~+/-]+=*"""), "Bearer [REDACTED]")
        .replace(Regex("""\b(ghp_|github_pat_|sk-|AIza)[A-Za-z0-9_-]{10,}"""), "[REDACTED]")
        .take(limit)

    fun list(root: File, project: String): List<AgentTaskHistoryEntry> {
        val target = file(root, project)
        if (!target.isFile) return emptyList()
        return runCatching {
            val json = JSONObject(target.readText(Charsets.UTF_8))
            require(json.optInt("version") == VERSION)
            val items = json.optJSONArray("entries") ?: JSONArray()
            (0 until items.length()).mapNotNull { index ->
                val item = items.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("id")
                val task = item.optString("task")
                if (id.isBlank() || task.isBlank()) return@mapNotNull null
                val eventArray = item.optJSONArray("events") ?: JSONArray()
                val events = (0 until minOf(eventArray.length(), MAX_EVENTS)).mapNotNull { eventIndex ->
                    val event = eventArray.optJSONObject(eventIndex) ?: return@mapNotNull null
                    AgentRunEvent(
                        clean(event.optString("agent"), 80),
                        clean(event.optString("message"), 500),
                        event.optLong("timestamp", 0L)
                    )
                }
                val changeArray = item.optJSONArray("pendingChanges") ?: JSONArray()
                val changes = (0 until minOf(changeArray.length(), 40)).mapNotNull { changeIndex ->
                    val change = changeArray.optJSONObject(changeIndex) ?: return@mapNotNull null
                    val path = change.optString("path")
                    val content = change.optString("content")
                    val original = change.optString("originalContent")
                    val parts = path.split('/')
                    if (path.isBlank() || path.startsWith('/') || path.length > 240 ||
                        path.any { it.isISOControl() || it == '\\' } ||
                        parts.any { it.isBlank() || it == "." || it == ".." } ||
                        ProjectFileStore.isSensitivePath(path) ||
                        content.length > 256 * 1024 || original.length > 256 * 1024) null
                    else AgentFileChange(
                        path, content, original,
                        change.optBoolean("existedAtProposal"),
                        change.optBoolean("baselineCaptured")
                    )
                }
                val commandArray = item.optJSONArray("pendingCommands") ?: JSONArray()
                val commands = (0 until minOf(commandArray.length(), 10)).mapNotNull { commandIndex ->
                    val command = commandArray.optJSONObject(commandIndex) ?: return@mapNotNull null
                    val value = command.optString("command")
                    val purpose = command.optString("purpose")
                    if (purpose.isBlank() || runCatching { SafeTerminalPolicy.parse(value) }.isFailure) null
                    else AgentCommandProposal(value, clean(purpose, 240))
                }
                AgentTaskHistoryEntry(
                    id = id,
                    task = clean(task, 8_000),
                    status = clean(item.optString("status"), 32),
                    stage = clean(item.optString("stage"), 300),
                    result = clean(item.optString("result"), MAX_RESULT),
                    error = clean(item.optString("error"), 1_000),
                    events = events,
                    pendingChanges = changes,
                    pendingCommands = commands,
                    createdAt = item.optLong("createdAt"),
                    updatedAt = item.optLong("updatedAt")
                )
            }.sortedByDescending { it.updatedAt }.take(MAX_ENTRIES)
        }.getOrDefault(emptyList())
    }

    fun upsert(root: File, project: String, entry: AgentTaskHistoryEntry) {
        val current = list(root, project).toMutableList()
        val index = current.indexOfFirst { it.id == entry.id }
        val previous = current.getOrNull(index)
        var proposalBytes = 0
        val safeChanges = entry.pendingChanges.take(40).filter { change ->
            val bytes = change.content.toByteArray(Charsets.UTF_8).size +
                change.originalContent.toByteArray(Charsets.UTF_8).size
            val allowed = change.path.isNotBlank() && !ProjectFileStore.isSensitivePath(change.path) &&
                change.path.none { it.isISOControl() || it == '\\' } &&
                change.path.length <= 240 && change.content.length <= 256 * 1024 &&
                change.originalContent.length <= 256 * 1024 &&
                proposalBytes + bytes <= MAX_PROPOSAL_BYTES_PER_TASK
            if (allowed) proposalBytes += bytes
            allowed
        }
        val safe = entry.copy(
            task = clean(entry.task, 8_000),
            status = clean(entry.status, 32),
            stage = clean(entry.stage, 300),
            result = clean(entry.result, MAX_RESULT),
            error = clean(entry.error, 1_000),
            events = entry.events.takeLast(MAX_EVENTS).map {
                it.copy(agent = clean(it.agent, 80), message = clean(it.message, 500))
            },
            pendingChanges = safeChanges,
            pendingCommands = entry.pendingCommands.take(10).filter {
                it.purpose.isNotBlank() && runCatching { SafeTerminalPolicy.parse(it.command) }.isSuccess
            },
            createdAt = previous?.createdAt ?: entry.createdAt,
            updatedAt = maxOf(System.currentTimeMillis(), (current.maxOfOrNull { it.updatedAt } ?: 0L) + 1L)
        )
        if (index >= 0) current[index] = safe else current.add(safe)
        write(root, project, current.sortedByDescending { it.updatedAt }.take(MAX_ENTRIES))
    }

    fun remove(root: File, project: String, id: String) {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,80}")))
        write(root, project, list(root, project).filterNot { it.id == id })
    }

    fun clear(root: File, project: String) {
        file(root, project).delete()
    }

    private fun write(root: File, project: String, entries: List<AgentTaskHistoryEntry>) {
        val array = JSONArray()
        entries.take(MAX_ENTRIES).forEach { entry ->
            val events = JSONArray()
            entry.events.takeLast(MAX_EVENTS).forEach { event ->
                events.put(JSONObject()
                    .put("agent", event.agent)
                    .put("message", event.message)
                    .put("timestamp", event.timestamp))
            }
            val changes = JSONArray()
            entry.pendingChanges.take(40).forEach { change ->
                changes.put(JSONObject()
                    .put("path", change.path)
                    .put("content", change.content)
                    .put("originalContent", change.originalContent)
                    .put("existedAtProposal", change.existedAtProposal)
                    .put("baselineCaptured", change.baselineCaptured))
            }
            val commands = JSONArray()
            entry.pendingCommands.take(10).forEach { command ->
                commands.put(JSONObject().put("command", command.command).put("purpose", command.purpose))
            }
            array.put(JSONObject()
                .put("id", entry.id)
                .put("task", entry.task)
                .put("status", entry.status)
                .put("stage", entry.stage)
                .put("result", entry.result)
                .put("error", entry.error)
                .put("events", events)
                .put("pendingChanges", changes)
                .put("pendingCommands", commands)
                .put("createdAt", entry.createdAt)
                .put("updatedAt", entry.updatedAt))
        }
        val target = file(root, project)
        check(target.parentFile?.mkdirs() == true || target.parentFile?.isDirectory == true)
        val temp = File(target.parentFile, target.name + ".tmp")
        FileOutputStream(temp).use { stream ->
            stream.write(JSONObject().put("version", VERSION).put("entries", array)
                .toString().toByteArray(Charsets.UTF_8))
            stream.fd.sync()
        }
        try {
            java.nio.file.Files.move(
                temp.toPath(), target.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING
            )
        } catch (error: Throwable) {
            temp.delete()
            throw error
        }
    }
}
