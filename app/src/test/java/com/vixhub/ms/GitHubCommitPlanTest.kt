package com.vixhub.ms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubCommitPlanTest {
    @Test
    fun acceptsMultipleSafeFilesInOneCommit() {
        val files = listOf(
            GitHubCommitFile("src/Main.kt", "class Main"),
            GitHubCommitFile("README.md", "Project notes", "abc123")
        )
        GitHubRepoClient.validateCommitFiles(files)
        assertEquals(2, files.size)
    }

    @Test
    fun rejectsEmptyDuplicateAndTraversalPaths() {
        assertTrue(runCatching { GitHubRepoClient.validateCommitFiles(emptyList()) }.isFailure)
        assertTrue(runCatching {
            GitHubRepoClient.validateCommitFiles(
                listOf(GitHubCommitFile("same.txt", "a"), GitHubCommitFile("same.txt", "b"))
            )
        }.isFailure)
        assertTrue(runCatching {
            GitHubRepoClient.validateCommitFiles(listOf(GitHubCommitFile("../outside.txt", "x")))
        }.isFailure)
        assertTrue(runCatching {
            GitHubRepoClient.validateCommitFiles(listOf(GitHubCommitFile("/absolute.txt", "x")))
        }.isFailure)
        assertTrue(runCatching {
            GitHubRepoClient.validateCommitFiles(listOf(GitHubCommitFile(".env", "API_KEY=secret")))
        }.isFailure)
        assertTrue(runCatching {
            GitHubRepoClient.validateCommitFiles(listOf(GitHubCommitFile("secrets/token.json", "secret")))
        }.isFailure)
        assertTrue(runCatching {
            GitHubRepoClient.validateCommitFiles(listOf(GitHubCommitFile("dir\\\\file.txt", "x")))
        }.isFailure)
        assertTrue(runCatching {
            GitHubRepoClient.validateCommitFiles(listOf(GitHubCommitFile("bad\nname.txt", "x")))
        }.isFailure)
    }

    @Test
    fun rejectsOversizedFilesAndMoreThanFortyFiles() {
        assertTrue(runCatching {
            GitHubRepoClient.validateCommitFiles(
                listOf(GitHubCommitFile("large.txt", "x".repeat(256 * 1024 + 1)))
            )
        }.isFailure)
        val tooMany = (1..41).map { GitHubCommitFile("file-$it.txt", "ok") }
        assertTrue(runCatching { GitHubRepoClient.validateCommitFiles(tooMany) }.isFailure)
    }
}
