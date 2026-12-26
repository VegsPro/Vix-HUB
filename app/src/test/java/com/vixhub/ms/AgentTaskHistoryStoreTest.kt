package com.vixhub.ms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class AgentTaskHistoryStoreTest {
    @Test
    fun historySurvivesReloadAndUpdatesTheSameWorkItem() {
        val root = Files.createTempDirectory("vix-history").toFile()
        try {
            AgentTaskHistoryStore.upsert(root, "demo", AgentTaskHistoryEntry(
                id = "work-1",
                task = "Create a screen",
                status = "running",
                stage = "Coder работает",
                events = listOf(AgentRunEvent("Coder", "Готовлю файлы"))
            ))
            AgentTaskHistoryStore.upsert(root, "demo", AgentTaskHistoryEntry(
                id = "work-1",
                task = "Create a screen",
                status = "completed",
                stage = "Готово",
                result = "Экран подготовлен",
                pendingChanges = listOf(AgentFileChange(
                    path = "src/Main.kt",
                    content = "fun main() = Unit",
                    originalContent = "",
                    existedAtProposal = false,
                    baselineCaptured = true
                )),
                pendingCommands = listOf(AgentCommandProposal("pwd", "Проверить корень проекта"))
            ))
            val loaded = AgentTaskHistoryStore.list(root, "demo")
            assertEquals(1, loaded.size)
            assertEquals("completed", loaded.single().status)
            assertEquals("Экран подготовлен", loaded.single().result)
            assertEquals("src/Main.kt", loaded.single().pendingChanges.single().path)
            assertEquals("pwd", loaded.single().pendingCommands.single().command)
            assertTrue(AgentTaskHistoryStore.list(root, "other").isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun historyRedactsCredentialsAndCanRemoveEntries() {
        val root = Files.createTempDirectory("vix-history-secret").toFile()
        try {
            AgentTaskHistoryStore.upsert(root, "demo", AgentTaskHistoryEntry(
                id = "work-2",
                task = "Use api_key=super-secret-value",
                status = "failed",
                error = "Authorization: Bearer abcdefghijklmnopqrstuvwxyz"
            ))
            val loaded = AgentTaskHistoryStore.list(root, "demo").single()
            assertFalse(loaded.task.contains("super-secret-value"))
            assertFalse(loaded.error.contains("abcdefghijklmnopqrstuvwxyz"))
            AgentTaskHistoryStore.remove(root, "demo", "work-2")
            assertTrue(AgentTaskHistoryStore.list(root, "demo").isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun historyIsBoundedToThirtyMostRecentEntries() {
        val root = Files.createTempDirectory("vix-history-limit").toFile()
        try {
            repeat(35) { index ->
                AgentTaskHistoryStore.upsert(root, "demo", AgentTaskHistoryEntry(
                    id = "work-$index",
                    task = "Task $index",
                    status = "completed",
                    createdAt = index.toLong(),
                    updatedAt = index.toLong()
                ))
            }
            val loaded = AgentTaskHistoryStore.list(root, "demo")
            assertEquals(30, loaded.size)
            assertTrue(loaded.none { it.id == "work-0" })
        } finally {
            root.deleteRecursively()
        }
    }
}
