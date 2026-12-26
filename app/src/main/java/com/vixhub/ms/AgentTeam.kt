package com.vixhub.ms

import android.content.SharedPreferences
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

data class AgentProfile(
    val id: String, val name: String, val role: String, val description: String,
    val provider: String = "", val model: String = "", val endpoint: String = "",
    val instructions: String = "", val enabled: Boolean = true
)

fun agentKeyAlias(project: String, agentId: String): String = "agent_" + project.replace(Regex("[^A-Za-z0-9_]"), "_").take(40) + "_" + agentId + "_api_key"

object AgentTeamStore {
    private fun key(project: String) = "agent_team_profiles_" + project.replace(Regex("[^A-Za-z0-9_]"), "_").take(48)
    fun defaults() = listOf(
        AgentProfile("boss", "Boss", "Coordinator", "Планирует задачу, распределяет работу и проверяет итог.",
            instructions = "Ты руководитель команды. Составь конкретный план и ожидаемый результат для каждого специалиста."),
        AgentProfile("designer", "Designer", "Design", "Проектирует UX, UI и архитектуру взаимодействия.",
            instructions = "Ты UX/UI-архитектор. Предлагай конкретные решения, состояния интерфейса и доступность."),
        AgentProfile("coder", "Coder", "Development", "Предлагает реализацию и технические решения.",
            instructions = "Ты ведущий Android/Kotlin разработчик. Учитывай архитектуру и не утверждай, что код изменён, если это только предложение."),
        AgentProfile("tester", "Tester", "Quality", "Проверяет решения, ищет риски и составляет план тестирования.",
            instructions = "Ты QA-инженер. Ищи ошибки, граничные случаи, регрессии и проблемы безопасности.")
    )
    fun load(prefs: SharedPreferences, project: String): List<AgentProfile> {
        val raw = prefs.getString(key(project), null) ?: return defaults()
        return runCatching {
            val a = JSONArray(raw)
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                val d = defaults().firstOrNull { it.id == o.optString("id") }
                AgentProfile(o.optString("id"), o.optString("name", d?.name ?: "Agent"),
                    o.optString("role", d?.role ?: "Custom"), o.optString("description", d?.description ?: ""),
                    o.optString("provider"), o.optString("model"), o.optString("endpoint"),
                    o.optString("instructions"), o.optBoolean("enabled", true))
            }.ifEmpty { defaults() }
        }.getOrDefault(defaults())
    }
    fun save(prefs: SharedPreferences, project: String, profiles: List<AgentProfile>) {
        val a = JSONArray()
        profiles.forEach { p -> a.put(JSONObject().put("id", p.id).put("name", p.name)
            .put("role", p.role).put("description", p.description).put("provider", p.provider)
            .put("model", p.model).put("endpoint", p.endpoint).put("instructions", p.instructions)
            .put("enabled", p.enabled)) }
        prefs.edit().putString(key(project), a.toString()).apply()
    }
}

data class AgentFileChange(
    val path: String,
    val content: String,
    val originalContent: String = "",
    val existedAtProposal: Boolean = false,
    val baselineCaptured: Boolean = false
)
data class AgentCommandProposal(val command: String, val purpose: String)
data class AgentRunEvent(val agent: String, val message: String, val timestamp: Long = System.currentTimeMillis())
data class AgentRunState(
    val running: Boolean = false, val project: String = "", val task: String = "",
    val stage: String = "Ожидание задачи", val events: List<AgentRunEvent> = emptyList(),
    val result: String = "", val error: String = "",
    val pendingChanges: List<AgentFileChange> = emptyList(),
    val pendingCommands: List<AgentCommandProposal> = emptyList(), val runId: String = ""
)

object AgentTeamRunner {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableStates = MutableStateFlow<Map<String, AgentRunState>>(emptyMap())
    val states: StateFlow<Map<String, AgentRunState>> = mutableStates
    private val activeJobs = mutableMapOf<String, Job>()

    @Synchronized
    private fun update(project: String, state: AgentRunState) {
        mutableStates.value = mutableStates.value + (project to state)
    }

    @Synchronized
    fun start(prefs: SharedPreferences, project: String, fileStore: ProjectFileStore, task: String, profiles: List<AgentProfile>,
        fallbackProvider: String, fallbackEndpoint: String, fallbackModel: String, fallbackKey: String) {
        if (task.isBlank()) return
        activeJobs[project]?.cancel()
        val runId = java.util.UUID.randomUUID().toString()
        update(project, AgentRunState(running = true, project = project, task = task, stage = "Запуск команды", runId = runId))
        activeJobs[project] = appScope.launch {
            val workspaceContext = fileStore.snapshot(project, maxFiles = 12, maxChars = 16 * 1024)
            val events = mutableListOf<AgentRunEvent>()
            fun log(agent: String, message: String) {
                events += AgentRunEvent(agent, message)
                val current = mutableStates.value[project] ?: return
                if (current.runId == runId) update(project, current.copy(events = events.toList(), stage = message))
            }
            suspend fun ask(p: AgentProfile, input: String): String {
                val model = p.model.ifBlank { fallbackModel }
                require(model.isNotBlank()) { "Укажи модель для ${p.name} или общую модель в настройках." }
                val key = SecretStore(prefs, agentKeyAlias(project, p.id)).read().ifBlank { fallbackKey }
                val codingContract = if (p.id == "coder") """
                    Если задача требует изменения файлов, в конце верни блок VIXHUB_FILES_JSON и валидный JSON вида:
                    {"files":[{"path":"relative/path","content":"полное содержимое файла"}]}
                    Не используй абсолютные пути, ../ или секреты. Если изменений нет, верни {"files":[]}.
                    Если для диагностики проекта полезны команды, дополнительно верни блок VIXHUB_COMMANDS_JSON:
                    {"commands":[{"command":"ls -la","purpose":"Посмотреть структуру проекта"}]}
                    Предлагай только одну безопасную команду чтения на элемент. Разрешены только pwd, ls, cat, wc.
                    Не запускай команды и не утверждай, что они выполнены. Максимум 10 предложений.
                """.trimIndent() else ""
                val prompt = "Ты агент VixHub. Имя: ${p.name}. Роль: ${p.role}.\nИнструкции: ${p.instructions}\n\nКонтекст локального проекта:\n$workspaceContext" + codingContract + "\n\n$input"
                return AiGateway.chat(p.provider.ifBlank { fallbackProvider },
                    p.endpoint.ifBlank { fallbackEndpoint }, model, key, prompt)
            }
            try {
                val boss = profiles.firstOrNull { it.id == "boss" && it.enabled }
                    ?: error("В команде должен быть включён Boss.")
                val specialists = profiles.filter { it.enabled && it.id != "boss" }
                require(specialists.isNotEmpty()) { "Добавь хотя бы одного специалиста." }
                log(boss.name, "Формирую план задачи…")
                val plan = ask(boss, "Проект: $project\nЗадача пользователя:\n$task\n\nСоставь план и сформулируй ожидаемый результат для каждого специалиста. Не утверждай, что можешь напрямую менять файлы или запускать тесты.")
                log(boss.name, "План готов. Передаю работу специалистам.")
                val outputs = mutableListOf<Pair<AgentProfile, String>>()
                var proposedChanges = emptyList<AgentFileChange>()
                var proposedCommands = emptyList<AgentCommandProposal>()
                specialists.forEach { specialist ->
                    currentCoroutineContext().ensureActive()
                    log(specialist.name, "Работаю над своей частью…")
                    val previous = outputs.joinToString("\n\n") { (agent, output) -> "Результат ${agent.name}:\n$output" }
                    val result = ask(specialist, "Проект: $project\nЗадача:\n$task\n\nПлан Boss:\n$plan\n\nРезультаты коллег:\n$previous\n\nВыполни свою часть. Явно укажи допущения.")
                    outputs += specialist to result
                    if (specialist.id == "coder") {
                        proposedChanges = parseFileChanges(result).mapNotNull { change ->
                            runCatching {
                                val existed = fileStore.exists(project, change.path)
                                val original = if (existed) fileStore.read(project, change.path) else ""
                                change.copy(originalContent = original, existedAtProposal = existed, baselineCaptured = true)
                            }.getOrNull()
                        }
                        proposedCommands = parseCommandProposals(result)
                    }
                    log(specialist.name, "Результат передан Boss.")
                }
                log(boss.name, "Проверяю результаты и собираю общий ответ…")
                val reports = outputs.joinToString("\n\n") { (agent, output) -> "=== ${agent.name} / ${agent.role} ===\n$output" }
                val final = ask(boss, "Задача:\n$task\n\nПлан:\n$plan\n\nОтчёты команды:\n$reports\n\nСобери итог, решения, риски и следующие шаги. Отдельно укажи, что файлы только предложены и ещё не применены, а запуск тестов не выполнялся.")
                val current = mutableStates.value[project]
                if (current?.runId == runId) update(project, current.copy(running = false, stage = "Команда завершила работу", result = final, pendingChanges = proposedChanges, pendingCommands = proposedCommands))
            } catch (cancelled: CancellationException) {
                val current = mutableStates.value[project]
                if (current?.runId == runId) update(project, current.copy(running = false, stage = "Задача остановлена"))
                throw cancelled
            } catch (e: Throwable) {
                val current = mutableStates.value[project]
                if (current?.runId == runId) update(project, current.copy(running = false, stage = "Ошибка команды", error = e.message ?: e::class.java.simpleName))
            } finally {
                val currentJob = currentCoroutineContext()[Job]
                synchronized(this@AgentTeamRunner) {
                    if (activeJobs[project] === currentJob) activeJobs.remove(project)
                }
            }
        }
    }

    @Synchronized
    fun stop(project: String) {
        activeJobs.remove(project)?.cancel()
    }
}
    private fun parseFileChanges(response: String): List<AgentFileChange> {
        val marker = "VIXHUB_FILES_JSON"
        val start = response.indexOf(marker)
        if (start < 0) return emptyList()
        var raw = response.substring(start + marker.length).trim()
        if (raw.startsWith("```")) {
            raw = raw.substringAfter('\n', raw).substringBeforeLast("```").trim()
        }
        val jsonStart = raw.indexOf('{')
        val jsonEnd = raw.lastIndexOf('}')
        if (jsonStart < 0 || jsonEnd <= jsonStart) return emptyList()
        return runCatching {
            val files = JSONObject(raw.substring(jsonStart, jsonEnd + 1)).optJSONArray("files") ?: JSONArray()
            (0 until minOf(files.length(), 20)).mapNotNull { index ->
                val item = files.optJSONObject(index) ?: return@mapNotNull null
                val path = item.optString("path").trim().replace('\\', '/')
                val content = item.optString("content")
                val parts = path.split('/')
                if (path.isBlank() || path.startsWith('/') || path.length > 240 ||
                    parts.any { it == ".." || it.isBlank() } || content.length > 256 * 1024) null
                else AgentFileChange(path, content)
            }
        }.getOrDefault(emptyList())
    }



private fun parseCommandProposals(response: String): List<AgentCommandProposal> {
    val marker = "VIXHUB_COMMANDS_JSON"
    val start = response.indexOf(marker)
    if (start < 0) return emptyList()
    var raw = response.substring(start + marker.length).trim()
    if (raw.startsWith("```")) raw = raw.substringAfter('\n', raw).substringBeforeLast("```").trim()
    val jsonStart = raw.indexOf('{')
    val jsonEnd = raw.lastIndexOf('}')
    if (jsonStart < 0 || jsonEnd <= jsonStart) return emptyList()
    return runCatching {
        val array = JSONObject(raw.substring(jsonStart, jsonEnd + 1)).optJSONArray("commands") ?: JSONArray()
        (0 until minOf(array.length(), 10)).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val command = item.optString("command").trim()
            val purpose = item.optString("purpose").trim().take(240)
            if (command.isBlank() || purpose.isBlank() ||
                runCatching { SafeTerminalPolicy.parse(command) }.isFailure) null
            else AgentCommandProposal(command, purpose)
        }.distinctBy { it.command }
    }.getOrDefault(emptyList())
}
