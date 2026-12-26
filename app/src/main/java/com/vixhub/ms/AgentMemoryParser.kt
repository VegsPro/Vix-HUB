package com.vixhub.ms

import org.json.JSONArray
import org.json.JSONObject

internal data class ParsedAgentMemory(
    val type: String,
    val title: String,
    val content: String
)

/** Extracts a bounded, structured memory block without leaking its JSON into the visible answer. */
internal object AgentMemoryParser {
    private const val MARKER = "VIXHUB_MEMORY_JSON"
    private val allowedTypes = setOf("decision", "finding", "architecture", "risk", "preference")

    fun extract(response: String): Pair<String, List<ParsedAgentMemory>> {
        val markerStart = response.indexOf(MARKER)
        if (markerStart < 0) return response.trim() to emptyList()

        val blockStart = response.indexOf('{', markerStart + MARKER.length)
        if (blockStart < 0) return response.substring(0, markerStart).trim() to emptyList()

        var depth = 0
        var inString = false
        var escaped = false
        var blockEnd = -1
        for (index in blockStart until response.length) {
            val char = response[index]
            if (inString) {
                when {
                    escaped -> escaped = false
                    char == '\\\\' -> escaped = true
                    char == '"' -> inString = false
                }
            } else {
                when (char) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            blockEnd = index
                            break
                        }
                    }
                }
            }
        }

        if (blockEnd < blockStart) return response.substring(0, markerStart).trim() to emptyList()

        val cleanResponse = (
            response.substring(0, markerStart) + response.substring(blockEnd + 1)
        ).trim()

        val entries = runCatching {
            val array = JSONObject(response.substring(blockStart, blockEnd + 1))
                .optJSONArray("entries") ?: JSONArray()
            (0 until minOf(array.length(), 5)).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val type = item.optString("type").lowercase()
                val title = item.optString("title").trim().take(100)
                val content = item.optString("content").trim().take(800)
                if (type !in allowedTypes || title.isBlank() || content.isBlank()) null
                else ParsedAgentMemory(type, title, content)
            }
        }.getOrDefault(emptyList())

        return cleanResponse to entries
    }
}
