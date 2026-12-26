package com.vixhub.ms

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class GitHubRepositoryInfo(
    val fullName: String,
    val defaultBranch: String,
    val isPrivate: Boolean
)

data class GitHubTreeEntry(val path: String, val size: Long, val sha: String)
data class GitHubCommitFile(val path: String, val content: String, val expectedSha: String? = null)
data class GitHubCommitResult(val commitSha: String, val fileShas: Map<String, String>)
private data class GitHubRemoteTreeEntry(val type: String, val mode: String, val sha: String)

object GitHubRepoClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    private fun validateRepo(fullName: String): String {
        val value = fullName.trim()
        require(Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$").matches(value)) {
            "Укажи репозиторий в формате owner/repository"
        }
        return value
    }

    private fun enc(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private suspend fun request(
        url: String,
        token: String,
        method: String = "GET",
        payload: JSONObject? = null
    ): JSONObject = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "VixHub-Android")
        if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
        when (method) {
            "GET" -> builder.get()
            "PUT", "POST", "PATCH" -> {
                val body = (payload ?: JSONObject()).toString()
                    .toRequestBody("application/json; charset=utf-8".toMediaType())
                when (method) {
                    "PUT" -> builder.put(body)
                    "POST" -> builder.post(body)
                    else -> builder.patch(body)
                }
            }
            else -> error("Неподдерживаемый метод GitHub API: $method")
        }

        suspendCancellableCoroutine { continuation ->
            val call = http.newCall(builder.build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    try {
                        val json = response.use {
                            val raw = it.body?.string().orEmpty()
                            if (!it.isSuccessful) error("GitHub HTTP ${it.code}: ${raw.take(500)}")
                            if (raw.isBlank()) JSONObject() else JSONObject(raw)
                        }
                        if (continuation.isActive) continuation.resume(json)
                    } catch (e: Throwable) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                }
            })
        }
    }

    suspend fun repository(fullName: String, token: String): GitHubRepositoryInfo {
        val repo = validateRepo(fullName)
        val json = request("https://api.github.com/repos/$repo", token)
        return GitHubRepositoryInfo(
            fullName = json.optString("full_name", repo),
            defaultBranch = json.optString("default_branch", "main"),
            isPrivate = json.optBoolean("private", false)
        )
    }

    suspend fun tree(fullName: String, branch: String, token: String): List<GitHubTreeEntry> {
        val repo = validateRepo(fullName)
        require(branch.isNotBlank()) { "Укажи ветку репозитория" }
        val json = request("https://api.github.com/repos/$repo/git/trees/${enc(branch)}?recursive=1", token)
        require(!json.optBoolean("truncated")) { "GitHub вернул неполное дерево репозитория. Сузь проект или выбери другую ветку." }
        val entries = json.optJSONArray("tree") ?: org.json.JSONArray()
        return (0 until entries.length()).mapNotNull { index ->
            val item = entries.optJSONObject(index) ?: return@mapNotNull null
            if (item.optString("type") != "blob") return@mapNotNull null
            val path = item.optString("path")
            if (path.isBlank() || path.startsWith("/") || path.split('/').any { it.isBlank() || it == "." || it == ".." }) return@mapNotNull null
            GitHubTreeEntry(path, item.optLong("size"), item.optString("sha"))
        }
    }

    suspend fun readTextFile(fullName: String, branch: String, path: String, token: String): String {
        val repo = validateRepo(fullName)
        require(path.isNotBlank() && !path.startsWith("/") && path.split('/').none { it.isBlank() || it == "." || it == ".." }) {
            "Некорректный путь файла"
        }
        val encodedPath = path.split('/').joinToString("/") { enc(it) }
        val json = request("https://api.github.com/repos/$repo/contents/$encodedPath?ref=${enc(branch)}", token)
        require(json.optString("encoding") == "base64") { "GitHub вернул неподдерживаемый формат файла: $path" }
        val encoded = json.optString("content").replace("\n", "")
        val bytes = Base64.decode(encoded, Base64.DEFAULT)
        require(bytes.size <= 256 * 1024) { "Файл слишком большой для редактора: $path" }
        require(bytes.none { it == 0.toByte() }) { "Бинарный файл пропущен: $path" }
        return String(bytes, Charsets.UTF_8)
    }

    suspend fun commitTextFiles(
        fullName: String,
        branch: String,
        files: List<GitHubCommitFile>,
        token: String,
        message: String
    ): GitHubCommitResult = withContext(Dispatchers.IO) {
        require(token.isNotBlank()) { "Для записи в GitHub нужен Personal Access Token" }
        require(branch.isNotBlank()) { "Укажи ветку репозитория" }
        validateCommitFiles(files)
        val repo = validateRepo(fullName)

        val ref = request("https://api.github.com/repos/$repo/git/ref/heads/${enc(branch)}", token)
        val baseCommitSha = ref.optJSONObject("object")?.optString("sha").orEmpty()
        require(baseCommitSha.isNotBlank()) { "Не удалось получить текущий commit ветки." }
        val baseCommit = request("https://api.github.com/repos/$repo/git/commits/$baseCommitSha", token)
        val baseTreeSha = baseCommit.optJSONObject("tree")?.optString("sha").orEmpty()
        require(baseTreeSha.isNotBlank()) { "Не удалось получить дерево текущего commit." }
        val tree = request("https://api.github.com/repos/$repo/git/trees/$baseTreeSha?recursive=1", token)
        require(!tree.optBoolean("truncated")) { "GitHub вернул неполное дерево. Измени размер репозитория или повтори позже." }
        val entries = tree.optJSONArray("tree") ?: org.json.JSONArray()
        val remoteEntries = buildMap<String, GitHubRemoteTreeEntry> {
            for (index in 0 until entries.length()) {
                val item = entries.optJSONObject(index) ?: continue
                val path = item.optString("path")
                val type = item.optString("type")
                val mode = item.optString("mode")
                val sha = item.optString("sha")
                if (path.isNotBlank() && sha.isNotBlank()) {
                    put(path, GitHubRemoteTreeEntry(type, mode, sha))
                }
            }
        }

        files.forEach { file ->
            val remote = remoteEntries[file.path]
            if (remote != null) {
                require(remote.type == "blob") { "Нельзя перезаписать специальный Git-объект: ${file.path}" }
                require(remote.mode == "100644" || remote.mode == "100755") {
                    "Нельзя перезаписать символическую ссылку или файл с неподдерживаемыми правами: ${file.path}"
                }
            }
            val actualSha = remote?.sha
            when {
                file.expectedSha == null && actualSha != null ->
                    error("Файл уже существует в GitHub, но его версия не была синхронизирована: ${file.path}. Сначала загрузи репозиторий.")
                file.expectedSha != null && actualSha != file.expectedSha ->
                    error("Файл изменился в GitHub после синхронизации: ${file.path}. Синхронизируй репозиторий заново.")
            }
        }

        val blobShas = linkedMapOf<String, String>()
        files.forEach { file ->
            val blob = request(
                "https://api.github.com/repos/$repo/git/blobs",
                token,
                "POST",
                JSONObject().put("content", file.content).put("encoding", "utf-8")
            )
            val sha = blob.optString("sha")
            require(sha.isNotBlank()) { "GitHub не вернул SHA для файла ${file.path}" }
            blobShas[file.path] = sha
        }

        val treeEntries = org.json.JSONArray()
        files.forEach { file ->
            treeEntries.put(
                JSONObject()
                    .put("path", file.path)
                    .put("mode", remoteEntries[file.path]?.mode ?: "100644")
                    .put("type", "blob")
                    .put("sha", blobShas.getValue(file.path))
            )
        }
        val newTree = request(
            "https://api.github.com/repos/$repo/git/trees",
            token,
            "POST",
            JSONObject().put("base_tree", baseTreeSha).put("tree", treeEntries)
        )
        val newTreeSha = newTree.optString("sha")
        require(newTreeSha.isNotBlank()) { "GitHub не создал новое дерево." }

        val newCommit = request(
            "https://api.github.com/repos/$repo/git/commits",
            token,
            "POST",
            JSONObject()
                .put("message", message.trim().ifBlank { "VixHub: reviewed multi-file update" }.take(200))
                .put("tree", newTreeSha)
                .put("parents", org.json.JSONArray().put(baseCommitSha))
        )
        val commitSha = newCommit.optString("sha")
        require(commitSha.isNotBlank()) { "GitHub не создал commit." }

        request(
            "https://api.github.com/repos/$repo/git/refs/heads/${enc(branch)}",
            token,
            "PATCH",
            JSONObject().put("sha", commitSha).put("force", false)
        )
        GitHubCommitResult(commitSha, blobShas)
    }

    internal fun validateCommitFiles(files: List<GitHubCommitFile>) {
        require(files.isNotEmpty()) { "Выбери хотя бы один файл для commit." }
        require(files.size <= 40) { "За один commit можно отправить не больше 40 файлов." }
        require(files.map { it.path }.distinct().size == files.size) { "В списке есть повторяющиеся пути." }
        files.forEach { file ->
            require(file.path.isNotBlank() && !file.path.startsWith("/") &&
                file.path.split('/').none { it.isBlank() || it == "." || it == ".." } && !ProjectFileStore.isSensitivePath(file.path)) {
                "Некорректный путь файла: ${file.path}"
            }
            require(file.content.toByteArray(Charsets.UTF_8).size <= 256 * 1024) {
                "Файл больше 256 КБ: ${file.path}"
            }
        }
    }

    suspend fun commitTextFile(
        fullName: String,
        branch: String,
        path: String,
        content: String,
        token: String,
        message: String,
        expectedSha: String? = null
    ): String {
        require(token.isNotBlank()) { "Для записи в GitHub нужен Personal Access Token" }
        require(branch.isNotBlank()) { "Укажи ветку репозитория" }
        require(path.isNotBlank() && !path.startsWith("/") && path.split('/').none { it.isBlank() || it == "." || it == ".." }) { "Некорректный путь файла" }
        require(content.toByteArray(Charsets.UTF_8).size <= 256 * 1024) { "Файл больше 256 КБ" }
        val repo = validateRepo(fullName)
        val encodedPath = path.split('/').joinToString("/") { enc(it) }
        val url = "https://api.github.com/repos/$repo/contents/$encodedPath"
        val existing = runCatching { request("$url?ref=${enc(branch)}", token) }.getOrNull()
        val actualSha = existing?.optString("sha")?.takeIf { it.isNotBlank() }
        if (expectedSha == null && actualSha != null) {
            error("Файл уже существует в GitHub, но его версия не была синхронизирована: $path. Сначала загрузи репозиторий.")
        }
        if (expectedSha != null && actualSha != expectedSha) {
            error("Файл изменился в GitHub после синхронизации: $path. Синхронизируй репозиторий заново.")
        }
        val payload = JSONObject()
            .put("message", message.take(200))
            .put("content", Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
            .put("branch", branch)
        expectedSha?.let { payload.put("sha", it) }
        val result = request(url, token, "PUT", payload)
        return result.optJSONObject("content")?.optString("sha").orEmpty()
    }

    fun isTextCandidate(path: String): Boolean {
        val lower = path.lowercase()
        val name = path.substringAfterLast('/')
        if (lower.split('/').any { it in setOf(".git", "build", "node_modules", ".gradle") }) return false
        if (name in setOf("local.properties", "keystore.properties", "gradle.properties", "google-services.json", ".npmrc", ".pypirc", ".netrc", ".git-credentials", "id_rsa", "id_ed25519") ||
            lower.endsWith(".keystore") || lower.endsWith(".jks") || lower.endsWith(".pem") ||
            lower.endsWith(".p12") || lower.endsWith(".pfx") || name.startsWith(".env") ||
            lower.contains("secret") || lower.contains("credential") || lower.contains("token") ||
            lower.contains("api_key") || lower.contains("apikey") || lower.contains("service-account")) return false
        val ext = path.substringAfterLast('.', "").lowercase()
        return ext in setOf(
            "kt", "kts", "java", "xml", "json", "md", "txt", "yml", "yaml", "gradle",
            "properties", "toml", "js", "ts", "tsx", "jsx", "css", "html", "py", "sh",
            "sql", "csv", "svg", "pro", "gitignore"
        ) || name in setOf("Dockerfile", "Makefile", ".gitignore")
    }
}
