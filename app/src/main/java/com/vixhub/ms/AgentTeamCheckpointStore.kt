package com.vixhub.ms

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal data class AgentCheckpointOutput(
    val agentId: String,
    val content: String
)

internal data class AgentTeamCheckpoint(
    val project: String,
    val task: String,
    val runId: String,
    val workId: String = "",
    val plan: String = "",
    val outputs: List<AgentCheckpointOutput> = emptyList(),
    val completedSpecialistIds: List<String> = emptyList(),
    val proposedChanges: List<AgentFileChange> = emptyList(),
    val proposedCommands: List<AgentCommandProposal> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis()
)

internal object AgentTeamCheckpointStore {
    private const val VERSION = 1

    private fun file(root: File, project: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(project.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(File(root, "agent-checkpoints"), "$digest.json")
    }

    fun save(root: File, checkpoint: AgentTeamCheckpoint) {
        require(checkpoint.project.isNotBlank())
        require(checkpoint.task.toByteArray(Charsets.UTF_8).size <= 8 * 1024)
        val outputs = JSONArray()
        checkpoint.outputs.takeLast(12).forEach {
            outputs.put(JSONObject().put("agentId", it.agentId).put("content", it.content.take(40_000)))
        }
        val changes = JSONArray()
        checkpoint.proposedChanges.take(40).forEach {
            changes.put(JSONObject()
                .put("path", it.path)
                .put("content", it.content.take(256 * 1024))
                .put("originalContent", it.originalContent.take(256 * 1024))
                .put("existedAtProposal", it.existedAtProposal)
                .put("baselineCaptured", it.baselineCaptured))
        }
        val commands = JSONArray()
        checkpoint.proposedCommands.take(10).forEach {
            commands.put(JSONObject().put("command", it.command.take(500)).put("purpose", it.purpose.take(500)))
        }
        val json = JSONObject()
            .put("version", VERSION)
            .put("project", checkpoint.project)
            .put("task", checkpoint.task)
            .put("runId", checkpoint.runId)
            .put("workId", checkpoint.workId)
            .put("plan", checkpoint.plan.take(40_000))
            .put("outputs", outputs)
            .put("completedSpecialistIds", JSONArray(checkpoint.completedSpecialistIds.distinct().take(20)))
            .put("proposedChanges", changes)
            .put("proposedCommands", commands)
            .put("updatedAt", checkpoint.updatedAt)

        val target = file(root, checkpoint.project)
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, target.name + ".tmp")
        FileOutputStream(temp).use { stream ->
            stream.write(json.toString().toByteArray(Charsets.UTF_8))
            stream.fd.sync()
        }
        runCatching {
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        }.getOrElse {
            temp.delete()
            throw IllegalStateException("Не удалось сохранить контрольную точку задачи.", it)
        }
    }

    fun load(root: File, project: String, task: String, workId: String? = null): AgentTeamCheckpoint? {
        val target = file(root, project)
        if (!target.isFile) return null
        return runCatching {
            val json = JSONObject(target.readText(Charsets.UTF_8))
            require(json.optInt("version") == VERSION)
            require(json.optString("project") == project)
            require(json.optString("task") == task)
            val storedWorkId = json.optString("workId")
            if (workId != null && storedWorkId != workId) return@runCatching null
            val outputsJson = json.optJSONArray("outputs") ?: JSONArray()
            val outputs = (0 until outputsJson.length()).mapNotNull { index ->
                val item = outputsJson.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("agentId")
                if (id.isBlank()) null else AgentCheckpointOutput(id, item.optString("content"))
            }
            val changesJson = json.optJSONArray("proposedChanges") ?: JSONArray()
            val changes = (0 until changesJson.length()).mapNotNull { index ->
                val item = changesJson.optJSONObject(index) ?: return@mapNotNull null
                val path = item.optString("path")
                if (path.isBlank()) null else AgentFileChange(
                    path = path,
                    content = item.optString("content"),
                    originalContent = item.optString("originalContent"),
                    existedAtProposal = item.optBoolean("existedAtProposal"),
                    baselineCaptured = item.optBoolean("baselineCaptured")
                )
            }
            val commandsJson = json.optJSONArray("proposedCommands") ?: JSONArray()
            val commands = (0 until commandsJson.length()).mapNotNull { index ->
                val item = commandsJson.optJSONObject(index) ?: return@mapNotNull null
                val command = item.optString("command")
                if (command.isBlank()) null else AgentCommandProposal(command, item.optString("purpose"))
            }
            AgentTeamCheckpoint(
                project = project,
                task = task,
                runId = json.optString("runId").takeIf { it.isNotBlank() } ?: return@runCatching null,
                workId = storedWorkId,
                plan = json.optString("plan"),
                outputs = outputs,
                completedSpecialistIds = (0 until (json.optJSONArray("completedSpecialistIds")?.length() ?: 0))
                    .mapNotNull { json.optJSONArray("completedSpecialistIds")?.optString(it) },
                proposedChanges = changes,
                proposedCommands = commands,
                updatedAt = json.optLong("updatedAt")
            )
        }.getOrNull()
    }

    fun clear(root: File, project: String) {
        file(root, project).delete()
    }
}
