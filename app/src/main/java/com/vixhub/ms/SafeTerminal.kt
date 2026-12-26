package com.vixhub.ms

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.TimeUnit

data class TerminalResult(val command: String, val exitCode: Int, val output: String, val timedOut: Boolean = false)

object SafeTerminalPolicy {
    private val forbidden = Regex("""[;&|<>\x24\x60\n\r]""")

    fun parse(command: String): List<String> {
        val raw = command.trim()
        require(raw.isNotBlank()) { "Введи команду." }
        require(raw.length <= 500) { "Команда слишком длинная." }
        require(!forbidden.containsMatchIn(raw)) {
            "Операторы shell, подстановки и перенаправления запрещены. Введи одну команду без цепочек."
        }
        val tokens = Regex("""[^\"'\\s]+|"[^\"']*"|'[^']*'""").findAll(raw).map {
            it.value.removeSurrounding("\"").removeSurrounding("'")
        }.toList()
        require(tokens.isNotEmpty()) { "Пустая команда." }
        val executable = tokens.first()
        val args = tokens.drop(1)
        require(executable in setOf("pwd", "ls", "cat", "wc", "git")) {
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
            "git" -> {
                require(args.isNotEmpty() && args.first() in setOf("status", "diff", "log")) {
                    "Для Git разрешены только status, diff и log."
                }
                require(args.drop(1).all { it in setOf("--stat", "--oneline", "--name-only", "-5", "-10") }) {
                    "Дополнительные аргументы Git не разрешены."
                }
            }
        }
        return tokens
    }

    private fun safeRelativePath(value: String): Boolean {
        if (value.isBlank() || value.startsWith("/") || value.startsWith("-") ||
            value.contains(":") || value.contains("\\") || value.contains("~")) return false
        val parts = value.split("/")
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
                val resolved = java.io.File(root, relative).canonicalFile
                require(resolved.toPath().startsWith(root.toPath())) {
                    "Путь через символическую ссылку выходит за пределы проекта."
                }
            }
            withTimeout(timeoutMs + 1_000) {
                val outputFile = java.io.File.createTempFile("vix-terminal-", ".log")
                val process = ProcessBuilder(args).directory(root).redirectErrorStream(true)
                    .redirectOutput(outputFile).start()
                try {
                    val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
                    if (!finished) {
                        process.destroy()
                        if (!process.waitFor(300, TimeUnit.MILLISECONDS)) process.destroyForcibly()
                        TerminalResult(command, -1, "Команда остановлена: превышено ограничение " + (timeoutMs / 1000) + " сек.", true)
                    } else {
                        val bytes = outputFile.inputStream().use { it.readNBytes(32 * 1024 + 1) }
                        val output = String(bytes, Charsets.UTF_8).let {
                            if (bytes.size > 32 * 1024) it.take(32 * 1024) + "\n… вывод обрезан (32 КБ)" else it
                        }
                        TerminalResult(command, process.exitValue(), output.ifBlank { "(нет вывода)" })
                    }
                } finally {
                    if (process.isAlive) process.destroyForcibly()
                    outputFile.delete()
                }
            }
        }
}
