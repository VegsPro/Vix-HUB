package com.vixhub.ms

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object AiGateway {
    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(100, TimeUnit.SECONDS).build()

    suspend fun chat(provider: String, baseUrl: String, model: String, apiKey: String, prompt: String): String =
        withContext(Dispatchers.IO) {
            require(model.isNotBlank()) { "Не указана модель" }
            when {
                provider.contains("anthropic", true) -> anthropic(baseUrl, model, apiKey, prompt)
                provider.contains("gemini", true) || provider.contains("google", true) -> gemini(baseUrl, model, apiKey, prompt)
                else -> openAiCompatible(baseUrl, model, apiKey, prompt)
            }
        }

    private fun validateEndpoint(value: String) {
        val uri = runCatching { java.net.URI(value) }.getOrNull()
        val host = uri?.host.orEmpty()
        val localHost = host == "localhost" || host == "127.0.0.1" ||
            host.startsWith("10.") || host.startsWith("192.168.") ||
            Regex("^172\\.(1[6-9]|2[0-9]|3[01])\\..*").matches(host)
        require(value.startsWith("https://") || (value.startsWith("http://") && localHost)) {
            "Используй HTTPS или локальный адрес в частной сети"
        }
    }

    private fun execute(url: String, body: JSONObject, headers: Map<String, String> = emptyMap()): JSONObject {
        val request = Request.Builder().url(url)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .header("Content-Type", "application/json")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("HTTP ${response.code}: ${raw.take(500)}")
            return JSONObject(raw)
        }
    }

    private fun openAiCompatible(baseUrl: String, model: String, apiKey: String, prompt: String): String {
        validateEndpoint(baseUrl)
        val body = JSONObject().put("model", model)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
            .put("stream", false)
        val headers = if (apiKey.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer $apiKey")
        return execute(baseUrl.trimEnd('/') + "/chat/completions", body, headers)
            .optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content")
            ?.takeIf { it.isNotBlank() } ?: "Провайдер вернул пустой ответ."
    }

    private fun anthropic(baseUrl: String, model: String, apiKey: String, prompt: String): String {
        require(apiKey.isNotBlank()) { "Для Anthropic нужен API key" }
        val root = if (baseUrl.isBlank()) "https://api.anthropic.com" else baseUrl.trimEnd('/')
        validateEndpoint(root)
        val body = JSONObject().put("model", model).put("max_tokens", 2048)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
        val json = execute("$root/v1/messages", body, mapOf("x-api-key" to apiKey, "anthropic-version" to "2023-06-01"))
        val content = json.optJSONArray("content") ?: JSONArray()
        return (0 until content.length()).mapNotNull { content.optJSONObject(it)?.optString("text") }
            .filter { it.isNotBlank() }.joinToString("\n").ifBlank { "Anthropic вернул пустой ответ." }
    }

    private fun gemini(baseUrl: String, model: String, apiKey: String, prompt: String): String {
        require(apiKey.isNotBlank()) { "Для Gemini нужен API key" }
        val root = if (baseUrl.isBlank()) "https://generativelanguage.googleapis.com" else baseUrl.trimEnd('/')
        validateEndpoint(root)
        val safeModel = URLEncoder.encode(model, "UTF-8")
        val safeKey = URLEncoder.encode(apiKey, "UTF-8")
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user")
            .put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
        val json = execute("$root/v1beta/models/$safeModel:generateContent?key=$safeKey", body)
        val candidates = json.optJSONArray("candidates") ?: JSONArray()
        val parts = candidates.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
        return (0 until parts.length()).mapNotNull { parts.optJSONObject(it)?.optString("text") }
            .filter { it.isNotBlank() }.joinToString("\n").ifBlank { "Gemini вернул пустой ответ." }
    }
}
