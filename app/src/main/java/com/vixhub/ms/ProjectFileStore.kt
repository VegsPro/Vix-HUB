package com.vixhub.ms

import java.io.File

data class ProjectEntry(val name: String, val relativePath: String, val directory: Boolean, val size: Long)

class ProjectFileStore(private val filesDir: File) {
    private val projectsRoot = File(filesDir, "projects").apply { mkdirs() }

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

    fun read(project: String, relative: String): String {
        val file = safeChild(project, relative)
        require(file.isFile) { "Файл не найден" }
        require(file.length() <= 2L * 1024 * 1024) { "Файл больше 2 МБ, открытие в редакторе ограничено" }
        return file.readText(Charsets.UTF_8)
    }

    fun write(project: String, relative: String, content: String) {
        val file = safeChild(project, relative)
        require(file.name.isNotBlank() && file.name != "." && file.name != "..") { "Некорректное имя файла" }
        file.parentFile?.mkdirs()
        file.writeText(content, Charsets.UTF_8)
    }

    fun createFolder(project: String, relative: String) {
        val folder = safeChild(project, relative)
        require(folder.mkdirs() || folder.isDirectory) { "Не удалось создать папку" }
    }
}
