package com.vixhub.ms

import java.io.File

data class ProjectEntry(val name: String, val relativePath: String, val directory: Boolean, val size: Long)
data class ProjectRollbackRecord(val id: String, val path: String, val createdAt: Long)
data class ProjectApprovedChange(val path: String, val expectedOriginal: String, val expectedExisted: Boolean, val newContent: String)

class ProjectFileStore(private val filesDir: File) {
    companion object {
        fun isSensitivePath(relative: String): Boolean {
            val lower = relative.replace('\\', '/').lowercase()
            val name = lower.substringAfterLast('/')
            return name in setOf(
                "local.properties", "keystore.properties", "gradle.properties",
                "google-services.json", ".npmrc", ".pypirc", ".netrc",
                ".git-credentials", "id_rsa", "id_ed25519"
            ) || name.startsWith(".env") ||
                lower.startsWith("secrets/") || lower.contains("/secrets/") ||
                lower.contains("secret") || lower.contains("credential") ||
                lower.contains("token") || lower.contains("api_key") ||
                lower.contains("apikey") || lower.contains("service-account") ||
                lower.endsWith(".keystore") || lower.endsWith(".jks") ||
                lower.endsWith(".pem") || lower.endsWith(".p12") ||
                lower.endsWith(".pfx") || lower.endsWith(".p8") ||
                lower.endsWith(".ppk")
        }
    }
    private val projectsRoot = File(filesDir, "projects").apply { mkdirs() }
    private val rollbackRoot = File(filesDir, "rollbacks").apply { mkdirs() }

    private fun safeProject(name: String): File {
        val safe = name.trim().replace(Regex("[^A-Za-z0-9._ -]"), "_").take(64)
        require(safe.isNotBlank() && safe != "." && safe != "..") { "Некорректное имя проекта" }
        return File(projectsRoot, safe).canonicalFile.also {
            require(it.toPath().startsWith(projectsRoot.canonicalFile.toPath())) { "Недопустимый путь" }
        }
    }

    private fun safeChild(project: String, relative: String): File {
        val root = safeProject(project)
        val child = File(root, relative.trimStart('/')).canonicalFile
        require(child.toPath().startsWith(root.toPath())) { "Путь выходит за пределы проекта" }
        return child
    }

    fun projectDirectory(name: String): File = safeProject(name).also { it.mkdirs() }

    fun ensureProject(name: String) { safeProject(name).mkdirs() }

    fun list(project: String, directory: String = ""): List<ProjectEntry> {
        val folder = safeChild(project, directory)
        if (!folder.exists()) folder.mkdirs()
        require(folder.isDirectory) { "Это не папка" }
        return folder.listFiles().orEmpty().filterNot { it.name.startsWith(".") }
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            .map { child ->
                val relative = if (directory.isBlank()) child.name else "${directory.trim('/')}/${child.name}"
                ProjectEntry(child.name, relative, child.isDirectory, if (child.isFile) child.length() else 0L)
            }
    }

    fun exists(project: String, relative: String): Boolean = safeChild(project, relative).isFile

    fun snapshot(project: String, maxFiles: Int = 24, maxChars: Int = 48 * 1024): String {
        val root = safeProject(project)
        if (!root.exists()) return "Локальный проект пока пуст."
        val ignoredDirectories = setOf(".git", "build", "node_modules", ".gradle", ".idea", "dist", "out")
        val allowedExtensions = setOf("kt", "kts", "java", "xml", "json", "md", "txt", "yml", "yaml",
            "toml", "js", "ts", "tsx", "jsx", "css", "html", "py", "sh", "sql", "csv", "gradle")
        val output = StringBuilder()
        var count = 0
        fun visit(folder: File, relativeFolder: String, depth: Int) {
            if (depth > 5 || count >= maxFiles || output.length >= maxChars) return
            folder.listFiles().orEmpty().sortedBy { it.name.lowercase() }.forEach { child ->
                if (count >= maxFiles || output.length >= maxChars) return@forEach
                if (child.name.startsWith(".") && child.name !in setOf(".gitignore", ".github", ".vscode")) return@forEach
                val relative = if (relativeFolder.isBlank()) child.name else "$relativeFolder/${child.name}"
                if (child.isDirectory) {
                    if (child.name !in ignoredDirectories) runCatching { visit(safeChild(project, relative), relative, depth + 1) }
                } else {
                    val ext = child.name.substringAfterLast('.', "").lowercase()
                    if (isSensitivePath(relative) || ext !in allowedExtensions || child.length() > 12 * 1024) return@forEach
                    val text = runCatching { safeChild(project, relative).readText(Charsets.UTF_8) }.getOrNull() ?: return@forEach
                    val remaining = maxChars - output.length
                    if (remaining <= 0) return@forEach
                    val sanitized = text
                        .replace(Regex("""(?i)(api[_-]?key|access[_-]?token|refresh[_-]?token|client[_-]?secret|password|secret|authorization)(\s*[=:]\s*["']?)[^\s"',}]+"""), "$1$2[REDACTED]")
                        .replace(Regex("""(?i)Bearer\s+[A-Za-z0-9._~+/-]+=*"""), "Bearer [REDACTED]")
                        .replace(Regex("""\b(ghp_|github_pat_|sk-|AIza)[A-Za-z0-9_-]{10,}"""), "[REDACTED]")
                    output.append("\n\n--- FILE: ").append(relative).append(" ---\n")
                        .append(sanitized.take(remaining.coerceAtMost(12 * 1024)))
                    count++
                }
            }
        }
        visit(root, "", 0)
        return output.toString().ifBlank { "Текстовые файлы проекта не найдены или исключены из контекста." }
    }

    fun read(project: String, relative: String): String {
        val file = safeChild(project, relative)
        require(file.isFile) { "Файл не найден" }
        require(file.length() <= 2L * 1024 * 1024) { "Файл больше 2 МБ, открытие в редакторе ограничено" }
        return file.readText(Charsets.UTF_8)
    }

    fun readBytes(project: String, relative: String): ByteArray {
        val file = safeChild(project, relative)
        require(file.isFile) { "Файл не найден" }
        require(file.length() <= 12L * 1024 * 1024) { "Файл больше 12 МБ, предпросмотр ограничен" }
        return file.readBytes()
    }

    fun write(project: String, relative: String, content: String) {
        val file = safeChild(project, relative)
        require(file.name.isNotBlank() && file.name != "." && file.name != "..") { "Некорректное имя файла" }
        file.parentFile?.mkdirs()
        file.writeText(content, Charsets.UTF_8)
    }

    private fun writeAtomically(target: File, content: String) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, ".vixhub-${java.util.UUID.randomUUID()}.tmp")
        try {
            temp.writeText(content, Charsets.UTF_8)
            if (target.exists() && !target.delete()) error("Не удалось заменить файл")
            if (!temp.renameTo(target)) {
                target.writeText(content, Charsets.UTF_8)
                temp.delete()
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    /**
     * Applies a user-approved version only if the file still matches the
     * exact baseline captured when the agent produced its proposal.
     * A private app-internal backup is created before the write.
     */
    fun applyWithRollback(
        project: String,
        relative: String,
        expectedOriginal: String,
        expectedExisted: Boolean,
        newContent: String
    ): String {
        require(!isSensitivePath(relative)) { "Изменения секретных и служебных файлов запрещены" }
        require(newContent.length <= 256 * 1024) { "Изменение больше 256 КБ" }
        val target = safeChild(project, relative)
        val existsNow = target.isFile
        require(existsNow == expectedExisted) { "Файл ${relative} изменился после создания предложения. Обнови предложение." }
        val current = if (existsNow) read(project, relative) else ""
        require(current == expectedOriginal) { "Файл ${relative} изменился после создания предложения. Обнови предложение." }

        val projectName = safeProject(project).name
        val projectRollbackRoot = File(rollbackRoot, projectName).canonicalFile
        require(projectRollbackRoot.toPath().startsWith(rollbackRoot.canonicalFile.toPath())) { "Недопустимый путь резервной копии" }
        val id = java.util.UUID.randomUUID().toString()
        val backup = File(projectRollbackRoot, id)
        require(backup.mkdirs()) { "Не удалось создать точку отката" }
        try {
            File(backup, "path").writeText(relative, Charsets.UTF_8)
            File(backup, "existed").writeText(existsNow.toString(), Charsets.UTF_8)
            File(backup, "createdAt").writeText(System.currentTimeMillis().toString(), Charsets.UTF_8)
            File(backup, "original").writeText(current, Charsets.UTF_8)
            writeAtomically(target, newContent)
        } catch (error: Throwable) {
            backup.deleteRecursively()
            throw error
        }
        return id
    }

    /** Validates every file before changing any of them and restores earlier writes on failure. */
    fun applyBatchWithRollback(project: String, changes: List<ProjectApprovedChange>): List<String> {
        require(changes.isNotEmpty()) { "Нет выбранных изменений" }
        require(changes.size <= 40) { "За один раз можно применить не более 40 файлов" }
        require(changes.map { it.path }.distinct().size == changes.size) { "В пакете есть повторяющиеся пути" }
        data class Prepared(val change: ProjectApprovedChange, val target: File, val existed: Boolean, val current: String)
        val prepared = changes.map { change ->
            require(!isSensitivePath(change.path)) { "Изменения секретных и служебных файлов запрещены: ${change.path}" }
            require(change.newContent.length <= 256 * 1024) { "Изменение ${change.path} больше 256 КБ" }
            val target = safeChild(project, change.path)
            val existsNow = target.isFile
            require(existsNow == change.expectedExisted) { "Файл ${change.path} изменился после создания предложения. Обнови предложение." }
            val current = if (existsNow) read(project, change.path) else ""
            require(current == change.expectedOriginal) { "Файл ${change.path} изменился после создания предложения. Обнови предложение." }
            Prepared(change, target, existsNow, current)
        }
        val projectName = safeProject(project).name
        val projectRollbackRoot = File(rollbackRoot, projectName).canonicalFile
        require(projectRollbackRoot.toPath().startsWith(rollbackRoot.canonicalFile.toPath())) { "Недопустимый путь резервной копии" }
        projectRollbackRoot.mkdirs()
        val records = mutableListOf<Pair<String, File>>()
        try {
            prepared.forEach { item ->
                val id = java.util.UUID.randomUUID().toString()
                val backup = File(projectRollbackRoot, id)
                require(backup.mkdirs()) { "Не удалось создать точку отката для ${item.change.path}" }
                records += id to backup
                File(backup, "path").writeText(item.change.path, Charsets.UTF_8)
                File(backup, "existed").writeText(item.existed.toString(), Charsets.UTF_8)
                File(backup, "createdAt").writeText(System.currentTimeMillis().toString(), Charsets.UTF_8)
                File(backup, "original").writeText(item.current, Charsets.UTF_8)
            }
            prepared.forEach { item -> writeAtomically(item.target, item.change.newContent) }
            return records.map { it.first }
        } catch (error: Throwable) {
            prepared.forEach { item -> runCatching { if (item.existed) writeAtomically(item.target, item.current) else if (item.target.exists()) item.target.delete() } }
            records.forEach { it.second.deleteRecursively() }
            throw error
        }
    }
    fun rollbackRecords(project: String): List<ProjectRollbackRecord> {
        val projectName = safeProject(project).name
        val folder = File(rollbackRoot, projectName)
        if (!folder.isDirectory) return emptyList()
        return folder.listFiles().orEmpty().filter { it.isDirectory && it.name.matches(Regex("[0-9a-fA-F-]{36}")) }
            .mapNotNull { dir ->
                runCatching {
                    ProjectRollbackRecord(
                        dir.name,
                        File(dir, "path").readText(Charsets.UTF_8),
                        File(dir, "createdAt").readText(Charsets.UTF_8).toLong()
                    )
                }.getOrNull()
            }.sortedByDescending { it.createdAt }
    }

    /** Restores one backup and consumes that rollback record. */
    fun rollback(project: String, id: String) {
        require(id.matches(Regex("[0-9a-fA-F-]{36}"))) { "Некорректный ID отката" }
        val projectName = safeProject(project).name
        val folder = File(File(rollbackRoot, projectName), id).canonicalFile
        val expectedRoot = File(rollbackRoot, projectName).canonicalFile
        require(folder.toPath().startsWith(expectedRoot.toPath()) && folder.isDirectory) { "Точка отката не найдена" }
        val relative = File(folder, "path").readText(Charsets.UTF_8)
        val existed = File(folder, "existed").readText(Charsets.UTF_8).toBooleanStrict()
        val original = File(folder, "original").readText(Charsets.UTF_8)
        val target = safeChild(project, relative)
        if (existed) writeAtomically(target, original) else {
            if (target.exists() && !target.delete()) error("Не удалось удалить созданный файл")
        }
        folder.deleteRecursively()
    }

    fun createFolder(project: String, relative: String) {
        val folder = safeChild(project, relative)
        require(folder.mkdirs() || folder.isDirectory) { "Не удалось создать папку" }
    }
}
