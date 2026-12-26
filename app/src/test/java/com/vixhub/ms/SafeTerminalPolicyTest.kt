package com.vixhub.ms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeTerminalPolicyTest {
    @Test
    fun acceptsOnlyExplicitReadOnlyCommands() {
        assertEquals(listOf("pwd"), SafeTerminalPolicy.parse("pwd"))
        assertEquals(listOf("cat", "src/Main.kt"), SafeTerminalPolicy.parse("cat src/Main.kt"))
        assertEquals(listOf("ls", "-la", "src"), SafeTerminalPolicy.parse("ls -la src"))
    }

    @Test
    fun rejectsShellOperatorsAndCommandChaining() {
        listOf("pwd; rm -rf .", "cat file | sh", "cat file > out", "pwd && ls", "cat $(id)").forEach {
            assertFalse("Must reject: " + it, runCatching { SafeTerminalPolicy.parse(it) }.isSuccess)
        }
    }

    @Test
    fun rejectsUnknownAndDangerousCommands() {
        listOf("sh", "bash", "rm file", "python script.py", "git status").forEach {
            assertFalse("Must reject: " + it, runCatching { SafeTerminalPolicy.parse(it) }.isSuccess)
        }
    }

    @Test
    fun rejectsAbsoluteAndTraversalPaths() {
        listOf("cat /etc/passwd", "cat ../secret", "cat src/../../secret", "wc -l ~/file").forEach {
            assertFalse("Must reject: " + it, runCatching { SafeTerminalPolicy.parse(it) }.isSuccess)
        }
        assertTrue(runCatching { SafeTerminalPolicy.parse("cat src/main.kt") }.isSuccess)
    }
}
