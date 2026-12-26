package com.vixhub.ms

import org.junit.Assert.assertEquals
import org.junit.Test

class AiGatewayStreamParserTest {
    @Test
    fun decodesOpenAiCompatibleTextDelta() {
        val chunk = """{"choices":[{"delta":{"content":"Hello"}}]}"""
        assertEquals("Hello", AiGateway.extractStreamText("openai", chunk))
    }

    @Test
    fun decodesAnthropicTextDeltaOnly() {
        val chunk = """{"type":"content_block_delta","delta":{"type":"text_delta","text":"Hello"}}"""
        assertEquals("Hello", AiGateway.extractStreamText("anthropic", chunk))
        assertEquals("", AiGateway.extractStreamText("anthropic", """{"type":"message_start"}"""))
    }

    @Test
    fun decodesGeminiCandidateParts() {
        val chunk = """{"candidates":[{"content":{"parts":[{"text":"Hello"},{"text":" world"}]}}]}"""
        assertEquals("Hello world", AiGateway.extractStreamText("gemini", chunk))
    }

    @Test
    fun ignoresDoneAndMalformedEvents() {
        assertEquals("", AiGateway.extractStreamText("openai", "[DONE]"))
        assertEquals("", AiGateway.extractStreamText("openai", "not-json"))
    }
}
