package com.vixhub.ms

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object AiGateway {
    // Model providers may need a long cold-start / queue time before the first token.
    // readTimeout is the maximum idle gap between streamed bytes; callTimeout bounds the
    // complete request. Keep these generous so slow reasoning models are not cut off at 100s.
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.MINUTES)
        .writeTimeout(2, TimeUnit.MINUTES)
        .callTimeout(8, TimeUnit.MINUTES)
        .build()

    suspend fun chat(
        provider: String,
        baseUrl: String,
        model: String,
        apiKey: String,
        prompt: String,
        onChunk: ((String) -> Unit)? = null
    ): String = withContext(Dispatchers.IO) {
        require(model.isNotBlank()) { "Не указана модель" }
        when {
            provider.contains("anthropic", true) ->
                if (onChunk == null) anthropic(baseUrl, model, apiKey, prompt)
                else anthropicStream(baseUrl, model, apiKey, prompt, onChunk)
            provider.contains("gemini", true) || provider.contains("google", true) ->
                if (onChunk == null) gemini(baseUrl, model, apiKey, prompt)
                else geminiStream(baseUrl, model, apiKey, prompt, onChunk)
            else ->
                if (onChunk == null) openAiCompatible(baseUrl, model, apiKey, prompt)
                else openAiCompatibleStream(baseUrl, model, apiKey, prompt, onChunk)
        }
    }

    suspend fun listModels(provider: String, baseUrl: String, apiKey: String): List<String> =
        withContext(Dispatchers.IO) {
            val json = when {
                provider.contains("anthropic", true) -> {
                    require(apiKey.isNotBlank()) { "Для Anthropic нужен API key" }
                    val root = if (baseUrl.isBlank()) "https://api.anthropic.com" else baseUrl.trimEnd('/')
                    validateEndpoint(root)
                    executeGet("$root/v1/models", mapOf(
                        "x-api-key" to apiKey,
                        "anthropic-version" to "2023-06-01"
                    ))
                }
                provider.contains("gemini", true) || provider.contains("google", true) -> {
                    require(apiKey.isNotBlank()) { "Для Gemini нужен API key" }
                    val root = if (baseUrl.isBlank()) "https://generativelanguage.googleapis.com" else baseUrl.trimEnd('/')
                    validateEndpoint(root)
                    executeGet("$root/v1beta/models", mapOf("x-goog-api-key" to apiKey))
                }
                else -> {
                    validateEndpoint(baseUrl)
                    val headers = if (apiKey.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer $apiKey")
                    executeGet(baseUrl.trimEnd('/') + "/models", headers)
                }
            }
            parseModelIds(provider, json)
        }

    internal fun parseModelIds(provider: String, json: JSONObject): List<String> {
        val gemini = provider.contains("gemini", true) || provider.contains("google", true)
        val items = if (gemini) json.optJSONArray("models") else json.optJSONArray("data")
        val ids = (0 until (items?.length() ?: 0)).mapNotNull { index ->
            val item = items?.optJSONObject(index) ?: return@mapNotNull null
            if (gemini) {
                val methods = item.optJSONArray("supportedGenerationMethods") ?: JSONArray()
                val canGenerate = (0 until methods.length()).any {
                    methods.optString(it) == "generateContent" ||
                        methods.optString(it) == "streamGenerateContent"
                }
                if (!canGenerate) return@mapNotNull null
                item.optString("name").removePrefix("models/").takeIf { it.isNotBlank() }
            } else {
                item.optString("id").takeIf { it.isNotBlank() }
            }
        }
        return ids.distinct().sorted().take(100)
    }

    private suspend fun executeGet(url: String, headers: Map<String, String> = emptyMap()): JSONObject {
        val request = Request.Builder().url(url).get()
            .header("Accept", "application/json")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    try {
                        val json = response.use {
                            val raw = it.body?.string().orEmpty()
                            if (!it.isSuccessful) error("HTTP ${it.code}: ${raw.take(500)}")
                            JSONObject(raw)
                        }
                        if (continuation.isActive) continuation.resume(json)
                    } catch (error: Throwable) {
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
                }
            })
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

    private suspend fun execute(
        url: String,
        body: JSONObject,
        headers: Map<String, String> = emptyMap()
    ): JSONObject {
        val request = Request.Builder().url(url)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .header("Content-Type", "application/json")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    try {
                        val json = response.use {
                            val raw = it.body?.string().orEmpty()
                            if (!it.isSuccessful) error("HTTP ${it.code}: ${raw.take(500)}")
                            JSONObject(raw)
                        }
                        if (continuation.isActive) continuation.resume(json)
                    } catch (e: Throwable) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                }
            })
        }
    }

    internal fun extractStreamText(provider: String, data: String): String {
        if (data.isBlank() || data == "[DONE]") return ""
        return runCatching {
            val json = JSONObject(data)
            when (provider) {
                "anthropic" -> {
                    val delta = json.optJSONObject("delta") ?: return@runCatching ""
                    if (delta.optString("type") == "text_delta") delta.optString("text") else ""
                }
                "gemini" -> {
                    val candidates = json.optJSONArray("candidates") ?: JSONArray()
                    buildString {
                        for (i in 0 until candidates.length()) {
                            val parts = candidates.optJSONObject(i)?.optJSONObject("content")
                                ?.optJSONArray("parts") ?: continue
                            for (j in 0 until parts.length()) {
                                val text = parts.optJSONObject(j)?.optString("text").orEmpty()
                                if (text.isNotBlank()) append(text)
                            }
                        }
                    }
                }
                else -> {
                    val choices = json.optJSONArray("choices") ?: JSONArray()
                    val delta = choices.optJSONObject(0)?.optJSONObject("delta") ?: return@runCatching ""
                    when (val content = delta.opt("content")) {
                        is String -> content
                        is JSONArray -> buildString {
                            for (i in 0 until content.length()) {
                                val text = content.optJSONObject(i)?.optString("text").orEmpty()
                                if (text.isNotBlank()) append(text)
                            }
                        }
                        else -> ""
                    }
                }
            }
        }.getOrDefault("")
    }

    private suspend fun executeStream(
        url: String,
        body: JSONObject,
        headers: Map<String, String>,
        provider: String,
        onChunk: (String) -> Unit
    ): String {
        val request = Request.Builder().url(url)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()

        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    val result = StringBuilder()
                    try {
                        response.use {
                            val responseBody = it.body ?: error("Провайдер вернул пустое тело ответа.")
                            if (!it.isSuccessful) {
                                error("HTTP ${it.code}: ${responseBody.string().take(500)}")
                            }
                            val source = responseBody.source()
                            while (!source.exhausted()) {
                                val line = source.readUtf8Line() ?: break
                                if (!line.startsWith("data:")) continue
                                val chunk = extractStreamText(provider, line.removePrefix("data:").trim())
                                if (chunk.isNotEmpty()) {
                                    result.append(chunk)
                                    if (continuation.isActive) onChunk(chunk)
                                }
                            }
                        }
                        if (continuation.isActive) {
                            continuation.resume(result.toString().ifBlank { "Провайдер вернул пустой ответ." })
                        }
                    } catch (e: Throwable) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                }
            })
        }
    }

    private suspend fun openAiCompatible(baseUrl: String, model: String, apiKey: String, prompt: String): String {
        validateEndpoint(baseUrl)
        val body = JSONObject().put("model", model)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
            .put("stream", false)
        val headers = if (apiKey.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer $apiKey")
        return execute(baseUrl.trimEnd('/') + "/chat/completions", body, headers)
            .optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content")
            ?.takeIf { it.isNotBlank() } ?: "Провайдер вернул пустой ответ."
    }

    private suspend fun openAiCompatibleStream(
        baseUrl: String, model: String, apiKey: String, prompt: String, onChunk: (String) -> Unit
    ): String {
        validateEndpoint(baseUrl)
        val body = JSONObject().put("model", model)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
            .put("stream", true)
        val headers = if (apiKey.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer $apiKey")
        return executeStream(baseUrl.trimEnd('/') + "/chat/completions", body, headers, "openai", onChunk)
    }

    private suspend fun anthropic(baseUrl: String, model: String, apiKey: String, prompt: String): String {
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

    private suspend fun anthropicStream(
        baseUrl: String, model: String, apiKey: String, prompt: String, onChunk: (String) -> Unit
    ): String {
        require(apiKey.isNotBlank()) { "Для Anthropic нужен API key" }
        val root = if (baseUrl.isBlank()) "https://api.anthropic.com" else baseUrl.trimEnd('/')
        validateEndpoint(root)
        val body = JSONObject().put("model", model).put("max_tokens", 2048)
            .put("stream", true)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
        return executeStream("$root/v1/messages", body,
            mapOf("x-api-key" to apiKey, "anthropic-version" to "2023-06-01"), "anthropic", onChunk)
    }

    private suspend fun gemini(baseUrl: String, model: String, apiKey: String, prompt: String): String {
        require(apiKey.isNotBlank()) { "Для Gemini нужен API key" }
        val root = if (baseUrl.isBlank()) "https://generativelanguage.googleapis.com" else baseUrl.trimEnd('/')
        validateEndpoint(root)
        val safeModel = URLEncoder.encode(model, "UTF-8")
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user")
            .put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
        val json = execute("$root/v1beta/models/$safeModel:generateContent", body, mapOf("x-goog-api-key" to apiKey))
        val candidates = json.optJSONArray("candidates") ?: JSONArray()
        val parts = candidates.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
        return (0 until parts.length()).mapNotNull { parts.optJSONObject(it)?.optString("text") }
            .filter { it.isNotBlank() }.joinToString("\n").ifBlank { "Gemini вернул пустой ответ." }
    }

    private suspend fun geminiStream(
        baseUrl: String, model: String, apiKey: String, prompt: String, onChunk: (String) -> Unit
    ): String {
        require(apiKey.isNotBlank()) { "Для Gemini нужен API key" }
        val root = if (baseUrl.isBlank()) "https://generativelanguage.googleapis.com" else baseUrl.trimEnd('/')
        validateEndpoint(root)
        val safeModel = URLEncoder.encode(model, "UTF-8")
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user")
            .put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
        return executeStream("$root/v1beta/models/$safeModel:streamGenerateContent?alt=sse", body,
            mapOf("x-goog-api-key" to apiKey), "gemini", onChunk)
    }
}
