package com.vixhub.ms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.nio.file.Files

class ProjectFileStoreTest {
    @Test
    fun writesAndReadsProjectFiles() {
        val root = Files.createTempDirectory("vixhub-workspace").toFile()
        try {
            val store = ProjectFileStore(root)
            store.ensureProject("demo")
            store.write("demo", "src/Main.kt", "fun main() = Unit")
            assertEquals("fun main() = Unit", store.read("demo", "src/Main.kt"))
            assertEquals("Main.kt", store.list("demo", "src").single().name)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rejectsParentDirectoryTraversal() {
        val root = Files.createTempDirectory("vixhub-traversal").toFile()
        try {
            val store = ProjectFileStore(root)
            store.ensureProject("demo")
            val escaped = runCatching { store.write("demo", "../outside.txt", "unsafe") }
            assertFalse("Traversal path must be rejected", escaped.isSuccess)
            assertFalse(root.resolve("outside.txt").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun snapshotRedactsCredentialsAndSkipsLocalSecrets() {
        val root = Files.createTempDirectory("vixhub-snapshot").toFile()
        try {
            val store = ProjectFileStore(root)
            store.ensureProject("demo")
            store.write("demo", "src/Config.kt", "val apiKey = \"ghp_exampleSecretToken123456789\"")
            store.write("demo", "local.properties", "sdk.dir=/private/path")
            val snapshot = store.snapshot("demo")
            assertFalse(snapshot.contains("ghp_exampleSecretToken123456789"))
            assertFalse(snapshot.contains("/private/path"))
            assertEquals(true, snapshot.contains("[REDACTED]"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun createsFoldersAndListsDirectoriesBeforeFiles() {
        val root = Files.createTempDirectory("vixhub-listing").toFile()
        try {
            val store = ProjectFileStore(root)
            store.ensureProject("demo")
            store.write("demo", "z.txt", "z")
            store.createFolder("demo", "src")
            val entries = store.list("demo")
            assertEquals(listOf("src", "z.txt"), entries.map { it.name })
            assertEquals(true, entries.first().directory)
        } finally {
            root.deleteRecursively()
        }
    }
    @Test
    fun appliesApprovedChangeAndCanRollbackExistingFile() {
        val root = Files.createTempDirectory("vixhub-rollback-existing").toFile()
        try {
            val store = ProjectFileStore(root)
            store.write("demo", "src/Main.kt", "old content")
            val rollbackId = store.applyWithRollback("demo", "src/Main.kt", "old content", true, "new content")
            assertEquals("new content", store.read("demo", "src/Main.kt"))
            assertEquals(1, store.rollbackRecords("demo").size)
            store.rollback("demo", rollbackId)
            assertEquals("old content", store.read("demo", "src/Main.kt"))
            assertEquals(0, store.rollbackRecords("demo").size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rollbackRemovesFileCreatedByAgent() {
        val root = Files.createTempDirectory("vixhub-rollback-new").toFile()
        try {
            val store = ProjectFileStore(root)
            val rollbackId = store.applyWithRollback("demo", "created.txt", "", false, "new file")
            assertEquals("new file", store.read("demo", "created.txt"))
            store.rollback("demo", rollbackId)
            assertFalse(store.exists("demo", "created.txt"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun refusesToApplyWhenFileChangedAfterProposal() {
        val root = Files.createTempDirectory("vixhub-stale-proposal").toFile()
        try {
            val store = ProjectFileStore(root)
            store.write("demo", "file.txt", "original")
            store.write("demo", "file.txt", "changed externally")
            val result = runCatching {
                store.applyWithRollback("demo", "file.txt", "original", true, "agent version")
            }
            assertFalse(result.isSuccess)
            assertEquals("changed externally", store.read("demo", "file.txt"))
            assertEquals(0, store.rollbackRecords("demo").size)
        } finally {
            root.deleteRecursively()
        }
    }


    @Test
    fun appliesMultipleFilesAsOneBatchAndCreatesRollbackForEach() {
        val root = Files.createTempDirectory("vixhub-batch-apply").toFile()
        try {
            val store = ProjectFileStore(root)
            store.write("demo", "a.txt", "old-a")
            val ids = store.applyBatchWithRollback("demo", listOf(
                ProjectApprovedChange("a.txt", "old-a", true, "new-a"),
                ProjectApprovedChange("b.txt", "", false, "new-b")
            ))
            assertEquals(2, ids.size)
            assertEquals("new-a", store.read("demo", "a.txt"))
            assertEquals("new-b", store.read("demo", "b.txt"))
            ids.forEach { store.rollback("demo", it) }
            assertEquals("old-a", store.read("demo", "a.txt"))
            assertFalse(store.exists("demo", "b.txt"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun batchPreflightPreventsPartialApplyWhenOneFileIsStale() {
        val root = Files.createTempDirectory("vixhub-batch-stale").toFile()
        try {
            val store = ProjectFileStore(root)
            store.write("demo", "a.txt", "old-a")
            store.write("demo", "b.txt", "changed-outside")
            val result = runCatching {
                store.applyBatchWithRollback("demo", listOf(
                    ProjectApprovedChange("a.txt", "old-a", true, "new-a"),
                    ProjectApprovedChange("b.txt", "old-b", true, "new-b")
                ))
            }
            assertFalse(result.isSuccess)
            assertEquals("old-a", store.read("demo", "a.txt"))
            assertEquals("changed-outside", store.read("demo", "b.txt"))
            assertEquals(0, store.rollbackRecords("demo").size)
        } finally {
            root.deleteRecursively()
        }
    }
    @Test
    fun identifiesSecretAndSigningPaths() {
        assertEquals(true, ProjectFileStore.isSensitivePath(".env"))
        assertEquals(true, ProjectFileStore.isSensitivePath(".env.production"))
        assertEquals(true, ProjectFileStore.isSensitivePath("secrets/service.json"))
        assertEquals(true, ProjectFileStore.isSensitivePath("app/local.properties"))
        assertEquals(true, ProjectFileStore.isSensitivePath("keys/release.p12"))
        assertEquals(false, ProjectFileStore.isSensitivePath("src/Main.kt"))
        assertEquals(false, ProjectFileStore.isSensitivePath("README.md"))
    }

}
