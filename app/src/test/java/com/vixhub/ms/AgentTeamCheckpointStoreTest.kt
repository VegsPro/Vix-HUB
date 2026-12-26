package com.vixhub.ms

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AgentTeamCheckpointStoreTest {
    @Test
    fun roundTripsPlanOutputsAndPendingApprovals() {
        val root = Files.createTempDirectory("vixhub-checkpoint").toFile()
        val checkpoint = AgentTeamCheckpoint(
            project = "demo-project",
            task = "Add a settings screen",
            runId = "run-123",
            workId = "work-123",
            plan = "Boss plan",
            outputs = listOf(AgentCheckpointOutput("coder", "Coder output")),
            completedSpecialistIds = listOf("designer", "coder"),
            proposedChanges = listOf(
                AgentFileChange(
                    path = "src/Settings.kt",
                    content = "new source",
                    originalContent = "old source",
                    existedAtProposal = true,
                    baselineCaptured = true
                )
            ),
            proposedCommands = listOf(AgentCommandProposal("ls -la", "Inspect project"))
        )

        AgentTeamCheckpointStore.save(root, checkpoint)
        val restored = AgentTeamCheckpointStore.load(root, "demo-project", "Add a settings screen")

        assertNotNull(restored)
        assertEquals(checkpoint.project, restored!!.project)
        assertEquals(checkpoint.task, restored.task)
        assertEquals(checkpoint.runId, restored.runId)
        assertEquals(checkpoint.workId, restored.workId)
        assertEquals(checkpoint.plan, restored.plan)
        assertEquals(checkpoint.outputs, restored.outputs)
        assertEquals(checkpoint.completedSpecialistIds, restored.completedSpecialistIds)
        assertEquals(checkpoint.proposedChanges, restored.proposedChanges)
        assertEquals(checkpoint.proposedCommands, restored.proposedCommands)
    }

    @Test
    fun refusesCheckpointForAnotherTaskAndCanClearIt() {
        val root = Files.createTempDirectory("vixhub-checkpoint").toFile()
        AgentTeamCheckpointStore.save(
            root,
            AgentTeamCheckpoint(project = "demo", task = "first task", runId = "run-1")
        )

        assertNull(AgentTeamCheckpointStore.load(root, "demo", "different task"))
        assertNotNull(AgentTeamCheckpointStore.load(root, "demo", "first task"))
        assertNull(AgentTeamCheckpointStore.load(root, "demo", "first task", "another-work-id"))

        AgentTeamCheckpointStore.clear(root, "demo")
        assertNull(AgentTeamCheckpointStore.load(root, "demo", "first task"))
    }
    @Test
    fun atomicallyReplacesAnOlderCheckpoint() {
        val root = Files.createTempDirectory("vixhub-checkpoint-replace").toFile()
        val first = AgentTeamCheckpoint(project = "demo", task = "task", runId = "run-1", workId = "work-1", plan = "first")
        val second = first.copy(plan = "second", completedSpecialistIds = listOf("coder"))

        AgentTeamCheckpointStore.save(root, first)
        AgentTeamCheckpointStore.save(root, second)

        val restored = AgentTeamCheckpointStore.load(root, "demo", "task")
        assertNotNull(restored)
        assertEquals("second", restored!!.plan)
        assertEquals(listOf("coder"), restored.completedSpecialistIds)
    }

}
