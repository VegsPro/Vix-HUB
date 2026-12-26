package com.vixhub.ms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentMemoryParserTest {
    @Test
    fun extractsStructuredMemoryAndRemovesBlockFromAnswer() {
        val response = """Итог задачи.
VIXHUB_MEMORY_JSON
{"entries":[{"type":"decision","title":"API","content":"Используем REST"}]}
Конец."""
        val (answer, entries) = AgentMemoryParser.extract(response)
        assertEquals("Итог задачи.\n\nКонец.", answer)
        assertEquals(1, entries.size)
        assertEquals("decision", entries.single().type)
        assertEquals("API", entries.single().title)
        assertEquals("Используем REST", entries.single().content)
    }

    @Test
    fun handlesBracesAndEscapedQuotesInsideJsonStrings() {
        val response = """Answer
VIXHUB_MEMORY_JSON {"entries":[{"type":"finding","title":"Parser","content":"Text with } brace and \\"quote\\""}]}"""
        val (answer, entries) = AgentMemoryParser.extract(response)
        assertEquals("Answer", answer)
        assertEquals(1, entries.size)
        assertTrue(entries.single().content.contains("}"))
    }

    @Test
    fun rejectsUnsupportedTypesAndEmptyFields() {
        val response = """VIXHUB_MEMORY_JSON {"entries":[
            {"type":"token","title":"Secret","content":"value"},
            {"type":"risk","title":"","content":"missing title"},
            {"type":"risk","title":"Valid","content":"Keep"}
        ]}"""
        val entries = AgentMemoryParser.extract(response).second
        assertEquals(1, entries.size)
        assertEquals("Valid", entries.single().title)
    }

    @Test
    fun boundsEntryCountAndFieldLengths() {
        val entries = (1..7).joinToString(",") {
            """{"type":"finding","title":"TTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTTT","content":"CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC"}"""
        }
        val parsed = AgentMemoryParser.extract("""VIXHUB_MEMORY_JSON {"entries":[$entries]}""").second
        assertEquals(5, parsed.size)
        assertEquals(100, parsed.first().title.length)
        assertEquals(800, parsed.first().content.length)
    }

    @Test
    fun leavesAnswerIntactWhenMarkerIsMissingOrJsonIsUnclosed() {
        assertEquals("plain answer", AgentMemoryParser.extract("plain answer").first)
        val malformed = "answer\nVIXHUB_MEMORY_JSON {\"entries\":["
        assertEquals("answer", AgentMemoryParser.extract(malformed).first)
        assertTrue(AgentMemoryParser.extract(malformed).second.isEmpty())
    }
}
