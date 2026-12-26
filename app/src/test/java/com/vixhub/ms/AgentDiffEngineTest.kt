package com.vixhub.ms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentDiffEngineTest {
    @Test
    fun createsSeparateHunksForIndependentChanges() {
        val original = "alpha\nbeta\ngamma\ndelta"
        val proposed = "alpha\nBETA\ngamma\nDELTA"
        val hunks = AgentDiffEngine.diff(original, proposed)
        assertEquals(2, hunks.size)
        assertEquals(listOf("beta"), hunks[0].originalLines)
        assertEquals(listOf("BETA"), hunks[0].proposedLines)
        assertEquals(listOf("delta"), hunks[1].originalLines)
        assertEquals(listOf("DELTA"), hunks[1].proposedLines)
    }

    @Test
    fun appliesOnlyAcceptedHunks() {
        val original = "one\ntwo\nthree\nfour"
        val proposed = "ONE\ntwo\nTHREE\nfour"
        val hunks = AgentDiffEngine.diff(original, proposed)
        val merged = AgentDiffEngine.merge(original, hunks, setOf(hunks.first().id))
        assertEquals("ONE\ntwo\nthree\nfour", merged)
    }

    @Test
    fun rejectsMergeWhenOriginalHunkNoLongerMatches() {
        val original = "one\ntwo"
        val hunks = AgentDiffEngine.diff(original, "one\nTWO")
        val failed = runCatching { AgentDiffEngine.merge("one\nchanged", hunks, setOf(0)) }
        assertTrue(failed.isFailure)
    }

    @Test
    fun noAcceptedHunksLeavesOriginalUntouched() {
        val original = "one\ntwo"
        val hunks = AgentDiffEngine.diff(original, "ONE\nTWO")
        assertEquals(original, AgentDiffEngine.merge(original, hunks, emptySet()))
    }
}
