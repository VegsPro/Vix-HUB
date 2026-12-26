package com.vixhub.ms

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/**
 * Vix storage API adapter based on the previous VixHub client routes.
 * No server credential is embedded in the application.
 */
object VixCloudClient {
    private const val FIREBASE_CONFIG = "https://vix-hub-3caca-default-rtdb.firebaseio.com/base_url.json"
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    data class Group(val name: String, val protected: Boolean)
    data class RemoteFile(val name: String, val size: Long?)

    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private suspend fun request(url: String, token: String, method: String = "GET", headers: Map<String, String> = emptyMap()): String =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder().url(url)
            if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
            headers.forEach { (name, value) -> builder.header(name, value) }
            when (method) {
                "DELETE" -> builder.delete()
                else -> builder.get()
            }
            http.newCall(builder.build()).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) error("HTTP ${response.code}: ${body.take(300)}")
                body
            }
        }

    suspend fun resolveBaseUrl(): String = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(FIREBASE_CONFIG).get().build()).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("Не удалось получить адрес Vix API: HTTP ${response.code}")
            raw.trim().trim('"').trimEnd('/').takeIf { it.startsWith("https://") }
                ?: error("Сервер вернул некорректный адрес API")
        }
    }

    suspend fun health(baseUrl: String): String {
        val raw = request("${baseUrl.trimEnd('/')}/health", "")
        return runCatching { JSONObject(raw).optString("status", "Сервер отвечает") }.getOrDefault("Сервер отвечает")
    }

    suspend fun groups(baseUrl: String, token: String): List<Group> {
        val raw = request("${baseUrl.trimEnd('/')}/groups", token)
        val arr = when {
            raw.trim().startsWith("[") -> JSONArray(raw)
            else -> JSONObject(raw).optJSONArray("groups") ?: JSONArray()
        }
        return (0 until arr.length()).mapNotNull { i ->
            val item = arr.opt(i)
            when (item) {
                is JSONObject -> item.optString("name").ifBlank { item.optString("id") }
                    .takeIf { it.isNotBlank() }?.let { Group(it, item.optBoolean("protected")) }
                is String -> item.takeIf { it.isNotBlank() }?.let { Group(it, false) }
                else -> null
            }
        }.sortedBy { it.name.lowercase() }
    }

    suspend fun files(baseUrl: String, token: String, folder: String, folderKey: String = ""): List<RemoteFile> {
        val url = "${baseUrl.trimEnd('/')}/list/${enc(folder)}"
        val raw = request(url, token, headers = folderHeaders(folderKey))
        val arr = when {
            raw.trim().startsWith("[") -> JSONArray(raw)
            else -> JSONObject(raw).optJSONArray("files")
                ?: JSONObject(raw).optJSONArray("data") ?: JSONArray()
        }
        return (0 until arr.length()).mapNotNull { i ->
            when (val item = arr.opt(i)) {
                is JSONObject -> item.optString("name").ifBlank { item.optString("filename") }
                    .takeIf { it.isNotBlank() && it != ".meta.json" }
                    ?.let { RemoteFile(it, if (item.has("size")) item.optLong("size") else null) }
                is String -> item.takeIf { it.isNotBlank() && it != ".meta.json" }?.let { RemoteFile(it, null) }
                else -> null
            }
        }.sortedBy { it.name.lowercase() }
    }

    private fun folderHeaders(folderKey: String): Map<String, String> =
        if (folderKey.isBlank()) emptyMap() else mapOf("X-Folder-Key" to folderKey)

    suspend fun downloadBytes(
        baseUrl: String,
        token: String,
        folder: String,
        name: String,
        folderKey: String = ""
    ): ByteArray = withContext(Dispatchers.IO) {
        val keyQuery = if (folderKey.isBlank()) "" else "?key=${enc(folderKey)}"
        val url = "${baseUrl.trimEnd('/')}/download/${enc(folder)}/${enc(name)}$keyQuery"
        val builder = Request.Builder().url(url).get()
        if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
        folderHeaders(folderKey).forEach { (header, value) -> builder.header(header, value) }
        http.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                val message = response.body?.string().orEmpty().take(500)
                error("HTTP ${response.code}: $message")
            }
            response.body?.bytes() ?: ByteArray(0)
        }
    }

    suspend fun downloadText(
        baseUrl: String, token: String, folder: String, name: String, folderKey: String = ""
    ): String = downloadBytes(baseUrl, token, folder, name, folderKey).toString(Charsets.UTF_8)

    suspend fun deleteFile(
        baseUrl: String, token: String, folder: String, name: String, folderKey: String = ""
    ) {
        val url = "${baseUrl.trimEnd('/')}/download/${enc(folder)}/${enc(name)}"
        val builder = Request.Builder().url(url).delete()
        if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
        folderHeaders(folderKey).forEach { (header, value) -> builder.header(header, value) }
        http.newCall(builder.build()).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("HTTP ${response.code}: ${body.take(500)}")
        }
    }
}
