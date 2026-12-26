package com.vixhub.ms

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

data class TerminalResult(val command: String, val exitCode: Int, val output: String, val timedOut: Boolean = false)

object SafeTerminalPolicy {
    private val forbidden = charArrayOf(';', '&', '|', '<', '>', '$', '`', '\\', '\'', '"', '\n', '\r')

    fun parse(command: String): List<String> {
        val raw = command.trim()
        require(raw.isNotBlank()) { "Введи команду." }
        require(raw.length <= 500) { "Команда слишком длинная." }
        require(raw.none { it in forbidden }) { "Shell-операторы, кавычки и подстановки запрещены." }
        val tokens = raw.split(Regex("\\s+")).filter { it.isNotBlank() }
        val executable = tokens.firstOrNull() ?: error("Пустая команда.")
        val args = tokens.drop(1)
        require(executable in setOf("pwd", "ls", "cat", "wc")) {
            "Команда '$executable' пока не разрешена."
        }
        when (executable) {
            "pwd" -> require(args.isEmpty()) { "pwd запускается без аргументов." }
            "ls" -> require(args.all { it in setOf("-a", "-l", "-la", "-al") || safeRelativePath(it) }) {
                "ls принимает только относительные пути и флаги -a/-l."
            }
            "cat" -> {
                require(args.isNotEmpty()) { "Укажи относительный путь к файлу." }
                require(args.all { safeRelativePath(it) }) { "cat разрешён только для файлов внутри проекта." }
            }
            "wc" -> {
                require(args.isNotEmpty()) { "Укажи относительный путь к файлу." }
                require(args.all { it in setOf("-l", "-w", "-c") || safeRelativePath(it) }) {
                    "wc разрешён только для файлов внутри проекта."
                }
            }
        }
        return tokens
    }

    private fun safeRelativePath(value: String): Boolean {
        if (value.isBlank() || value.startsWith("/") || value.startsWith("-") ||
            value.contains(":") || value.contains("~")) return false
        val parts = value.split('/')
        return parts.none { it.isBlank() || it == "." || it == ".." }
    }
}

class SafeTerminal(private val projectStore: ProjectFileStore) {
    suspend fun execute(project: String, command: String, timeoutMs: Long = 15_000): TerminalResult =
        withContext(Dispatchers.IO) {
            val args = SafeTerminalPolicy.parse(command)
            val root = projectStore.projectDirectory(project).canonicalFile
            require(root.isDirectory) { "Папка проекта не найдена." }
            val pathArgs = when (args.first()) {
                "cat", "wc" -> args.drop(1).filterNot { it in setOf("-l", "-w", "-c") }
                "ls" -> args.drop(1).filterNot { it in setOf("-a", "-l", "-la", "-al") }
                else -> emptyList()
            }
            pathArgs.forEach { relative ->
                val resolved = File(root, relative).canonicalFile
                require(resolved.toPath().startsWith(root.toPath())) {
                    "Путь через символическую ссылку выходит за пределы проекта."
                }
            }
            withTimeout(timeoutMs + 1_000) {
                val captured = ByteArrayOutputStream()
                val process = ProcessBuilder(args).directory(root).redirectErrorStream(true).start()
                val reader = Thread {
                    process.inputStream.use { input ->
                        val buffer = ByteArray(4096)
                        var kept = 0
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            val remaining = 32 * 1024 - kept
                            if (remaining > 0) {
                                val take = minOf(count, remaining)
                                captured.write(buffer, 0, take)
                                kept += take
                            }
                        }
                    }
                }.apply { isDaemon = true; start() }
                try {
                    val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
                    if (!finished) {
                        process.destroy()
                        if (!process.waitFor(300, TimeUnit.MILLISECONDS)) process.destroyForcibly()
                        TerminalResult(command, -1, "Команда остановлена: превышено ограничение " + (timeoutMs / 1000) + " сек.", true)
                    } else {
                        reader.join(500)
                        val output = captured.toString(Charsets.UTF_8.name()) +
                            if (captured.size() >= 32 * 1024) "\\n… вывод обрезан (32 КБ)" else ""
                        TerminalResult(command, process.exitValue(), output.ifBlank { "(нет вывода)" })
                    }
                } finally {
                    if (process.isAlive) process.destroyForcibly()
                    reader.interrupt()
                }
            }
        }
}
