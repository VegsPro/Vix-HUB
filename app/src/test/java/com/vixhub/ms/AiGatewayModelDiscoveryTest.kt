package com.vixhub.ms

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class AiGatewayModelDiscoveryTest {
    @Test
    fun parsesOpenAiCompatibleAndAnthropicModelIds() {
        val json = JSONObject("""{"data":[{"id":"z-model"},{"id":"a-model"},{"id":"a-model"},{"id":""}]}""")
        assertEquals(
            listOf("a-model", "z-model"),
            AiGateway.parseModelIds("OpenAI-compatible", json)
        )
        assertEquals(
            listOf("a-model", "z-model"),
            AiGateway.parseModelIds("Anthropic", json)
        )
    }

    @Test
    fun filtersGeminiModelsByGenerationCapabilityAndRemovesPrefix() {
        val json = JSONObject(
            """{"models":[
                {"name":"models/gemini-pro","supportedGenerationMethods":["generateContent"]},
                {"name":"models/embedding-001","supportedGenerationMethods":["embedContent"]},
                {"name":"models/gemini-flash","supportedGenerationMethods":["streamGenerateContent"]}
            ]}"""
        )
        assertEquals(
            listOf("gemini-flash", "gemini-pro"),
            AiGateway.parseModelIds("Google Gemini", json)
        )
    }

    @Test
    fun limitsModelListToOneHundredDistinctEntries() {
        val data = (1..130).joinToString(",") { """{"id":"model-$it"}""" }
        val parsed = AiGateway.parseModelIds("OpenAI", JSONObject("""{"data":[$data]}"""))
        assertEquals(100, parsed.size)
    }
}
