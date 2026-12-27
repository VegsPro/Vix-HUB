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
    val instructions: String = "", val enabled: Boolean = true,
    val avatarId: String = "spark", val accentId: String = "blue"
)

fun agentKeyAlias(project: String, agentId: String): String = "agent_" + project.replace(Regex("[^A-Za-z0-9_]"), "_").take(40) + "_" + agentId + "_api_key"

object AgentTeamStore {
    private fun key(project: String) = "agent_team_profiles_" + project.replace(Regex("[^A-Za-z0-9_]"), "_").take(48)
    fun defaults() = listOf(
        AgentProfile("boss", "Boss", "Coordinator", "Планирует задачу, распределяет работу и проверяет итог.",
            instructions = "Ты руководитель команды. Составь конкретный план и ожидаемый результат для каждого специалиста.",
            avatarId = "hub", accentId = "blue"),
        AgentProfile("designer", "Designer", "Design", "Проектирует UX, UI и архитектуру взаимодействия.",
            instructions = "Ты UX/UI-архитектор. Предлагай конкретные решения, состояния интерфейса и доступность.",
            avatarId = "palette", accentId = "cyan"),
        AgentProfile("coder", "Coder", "Development", "Предлагает реализацию и технические решения.",
            instructions = "Ты ведущий Android/Kotlin разработчик. Учитывай архитектуру и не утверждай, что код изменён, если это только предложение.",
            avatarId = "code", accentId = "steel"),
        AgentProfile("tester", "Tester", "Quality", "Проверяет решения, ищет риски и составляет план тестирования.",
            instructions = "Ты QA-инженер. Ищи ошибки, граничные случаи, регрессии и проблемы безопасности.",
            avatarId = "bug", accentId = "teal")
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
                    o.optString("instructions"), o.optBoolean("enabled", true),
                    o.optString("avatarId", d?.avatarId ?: "spark"),
                    o.optString("accentId", d?.accentId ?: "blue"))
            }.ifEmpty { defaults() }
        }.getOrDefault(defaults())
    }
    fun save(prefs: SharedPreferences, project: String, profiles: List<AgentProfile>) {
        val a = JSONArray()
        profiles.forEach { p -> a.put(JSONObject().put("id", p.id).put("name", p.name)
            .put("role", p.role).put("description", p.description).put("provider", p.provider)
            .put("model", p.model).put("endpoint", p.endpoint).put("instructions", p.instructions)
            .put("enabled", p.enabled).put("avatarId", p.avatarId).put("accentId", p.accentId)) }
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
    val streamingAgent: String = "", val streamingText: String = "",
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
    internal fun start(prefs: SharedPreferences, project: String, fileStore: ProjectFileStore, task: String, profiles: List<AgentProfile>,
        fallbackProvider: String, fallbackEndpoint: String, fallbackModel: String, fallbackKey: String,
        checkpointRoot: java.io.File? = null, resumeCheckpoint: AgentTeamCheckpoint? = null,
        workId: String? = null): String {
        if (task.isBlank()) return ""
        activeJobs[project]?.cancel()
        val validCheckpoint = resumeCheckpoint?.takeIf { it.project == project && it.task == task && (workId == null || it.workId == workId) }
        val runId = validCheckpoint?.runId ?: java.util.UUID.randomUUID().toString()
        update(project, AgentRunState(
            running = true,
            project = project,
            task = task,
            stage = if (validCheckpoint == null) "Запуск команды" else "Восстанавливаю контрольную точку",
            pendingChanges = validCheckpoint?.proposedChanges.orEmpty(),
            pendingCommands = validCheckpoint?.proposedCommands.orEmpty(),
            runId = runId
        ))
        activeJobs[project] = appScope.launch {
            val workspaceContext = runCatching {
                fileStore.snapshot(project, maxFiles = 12, maxChars = 16 * 1024)
            }.getOrElse { "Не удалось прочитать контекст проекта: ${it.message ?: "ошибка"}" }
            val projectMemory = runCatching { AgentMemoryStore.context(prefs, project) }
                .getOrElse { "Не удалось загрузить память проекта." }
            val historyId = workId?.takeIf { it.isNotBlank() } ?: runId
            val previousHistory = checkpointRoot?.let { root ->
                AgentTaskHistoryStore.list(root, project).firstOrNull { it.id == historyId }
            }
            val events = previousHistory?.events?.toMutableList() ?: mutableListOf()
            val historyCreatedAt = previousHistory?.createdAt ?: System.currentTimeMillis()
            var checkpoint = validCheckpoint ?: AgentTeamCheckpoint(project = project, task = task, runId = runId, workId = workId.orEmpty())
            val outputs = mutableListOf<Pair<AgentProfile, String>>()
            checkpoint.outputs.forEach { saved ->
                profiles.firstOrNull { it.id == saved.agentId }?.let { outputs += it to saved.content }
            }
            val completedSpecialistIds = checkpoint.completedSpecialistIds.toMutableSet()
            var proposedChanges = previousHistory?.pendingChanges?.takeIf { it.isNotEmpty() } ?: checkpoint.proposedChanges
            var proposedCommands = previousHistory?.pendingCommands?.takeIf { it.isNotEmpty() } ?: checkpoint.proposedCommands
            var plan = checkpoint.plan
            fun persistHistory(status: String, stage: String, result: String = "", error: String = "") {
                checkpointRoot?.let { root ->
                    AgentTaskHistoryStore.upsert(root, project, AgentTaskHistoryEntry(
                        id = historyId, task = task, status = status, stage = stage,
                        result = result, error = error, events = events.toList(),
                        pendingChanges = proposedChanges,
                        pendingCommands = proposedCommands,
                        createdAt = historyCreatedAt
                    ))
                }
            }

            fun saveCheckpoint() {
                checkpoint = checkpoint.copy(
                    plan = plan,
                    outputs = outputs.map { AgentCheckpointOutput(it.first.id, it.second) },
                    completedSpecialistIds = completedSpecialistIds.toList(),
                    proposedChanges = proposedChanges,
                    proposedCommands = proposedCommands,
                    updatedAt = System.currentTimeMillis()
                )
                checkpointRoot?.let { AgentTeamCheckpointStore.save(it, checkpoint) }
            }

            fun log(agent: String, message: String) {
                events += AgentRunEvent(agent, message)
                val current = mutableStates.value[project] ?: return
                if (current.runId == runId) {
                    update(project, current.copy(events = events.toList(), stage = message))
                    persistHistory("running", message)
                }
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
                val prompt = "Ты агент VixHub. Имя: ${p.name}. Роль: ${p.role}.\nИнструкции: ${p.instructions}\n\nДолговременная память проекта:\n$projectMemory\n\nКонтекст локального проекта:\n$workspaceContext" + codingContract + "\n\n$input"
                log(p.name, "Отправляю запрос модели $model…")
                var response = ""
                var lastError: Throwable? = null
                var nonStreamingFallbackTried = false
                for (attempt in 1..AiRetryPolicy.MAX_ATTEMPTS) {
                    val streamed = StringBuilder()
                    try {
                        response = AiGateway.chat(
                            p.provider.ifBlank { fallbackProvider },
                            p.endpoint.ifBlank { fallbackEndpoint },
                            model,
                            key,
                            prompt
                        ) { chunk ->
                            streamed.append(chunk)
                            if (streamed.length > 12_000) streamed.delete(0, streamed.length - 12_000)
                            val current = mutableStates.value[project]
                            if (current?.runId == runId) {
                                update(project, current.copy(streamingAgent = p.name, streamingText = streamed.toString()))
                            }
                        }
                        lastError = null
                        break
                    } catch (error: Throwable) {
                        if (error is CancellationException) throw error
                        lastError = error
                        if (!AiRetryPolicy.shouldRetry(error)) throw error
                        if (attempt == AiRetryPolicy.MAX_ATTEMPTS) {
                            if (nonStreamingFallbackTried) throw error
                            nonStreamingFallbackTried = true
                            log(p.name, "Потоковое соединение оборвалось. Пробую получить полный ответ без потоковой передачи…")
                            response = AiGateway.chat(
                                p.provider.ifBlank { fallbackProvider },
                                p.endpoint.ifBlank { fallbackEndpoint },
                                model,
                                key,
                                prompt
                            )
                            lastError = null
                            break
                        }
                        val waitMs = AiRetryPolicy.delayMillis(attempt, error)
                        log(p.name, "Временная ошибка провайдера: ${error.message ?: error::class.java.simpleName}. Повтор ${attempt + 1}/${AiRetryPolicy.MAX_ATTEMPTS} через ${waitMs / 1000} сек.")
                        delay(waitMs)
                    } finally {
                        val current = mutableStates.value[project]
                        if (current?.runId == runId && current.streamingAgent == p.name) {
                            update(project, current.copy(streamingAgent = "", streamingText = ""))
                        }
                    }
                }
                if (lastError != null && response.isBlank()) throw lastError!!
                // Persist a short, user-visible response excerpt for the per-agent activity panel.
                log(p.name, "Ответ модели: " + response.take(1100))
                return response
            }
            try {
                val boss = profiles.firstOrNull { it.id == "boss" && it.enabled }
                    ?: error("В команде должен быть включён Boss.")
                val specialists = profiles.filter { it.enabled && it.id != "boss" }
                require(specialists.isNotEmpty()) { "Добавь хотя бы одного специалиста." }
                if (plan.isBlank()) {
                    log(boss.name, "Формирую план задачи…")
                    plan = ask(boss, "Проект: $project\nЗадача пользователя:\n$task\n\nСоставь план и сформулируй ожидаемый результат для каждого специалиста. Не утверждай, что можешь напрямую менять файлы или запускать тесты.")
                    saveCheckpoint()
                } else {
                    log(boss.name, "Восстановил сохранённый план.")
                }
                log(boss.name, "План готов. Передаю работу специалистам.")
                specialists.forEach { specialist ->
                    currentCoroutineContext().ensureActive()
                    if (specialist.id in completedSpecialistIds) {
                        log(specialist.name, "Восстановил сохранённый результат специалиста.")
                        return@forEach
                    }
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
                    completedSpecialistIds += specialist.id
                    saveCheckpoint()
                    log(specialist.name, "Результат передан Boss.")
                }
                // Controlled review loop: Tester critiques the current proposal, Boss decides
                // whether Coder should revise it. Maximum two revisions per run.
                val coder = specialists.firstOrNull { it.id == "coder" }
                val tester = specialists.firstOrNull { it.id == "tester" }
                if (coder != null && tester != null) {
                    var coderReport = outputs.lastOrNull { it.first.id == "coder" }?.second.orEmpty()
                    var reviewFeedback = ""
                    var reviewComplete = false
                    var revisionCount = 0
                    var finalReviewNote = ""
                    repeat(2) { iteration ->
                        if (!reviewComplete) {
                        currentCoroutineContext().ensureActive()
                        log(tester.name, "Проверяю предложение Coder, цикл ${iteration + 1}/2…")
                        val critique = ask(tester,
                            "Задача:\n$task\n\nПлан Boss:\n$plan\n\nТекущий ответ Coder:\n$coderReport\n\n" +
                                "Предложенные файлы:\n" + proposedChanges.joinToString("\n") { it.path } +
                                "\nПроведи критическую проверку: логика, безопасность, совместимость, тестируемость. " +
                                "Составь конкретные замечания. Не утверждай, что запускал код или тесты.")
                        outputs += tester to ("Проверка ${iteration + 1}:\n$critique")
                        finalReviewNote = critique
                        log(boss.name, "Оцениваю замечания Tester…")
                        val decision = ask(boss,
                            "Задача:\n$task\n\nПредложение Coder:\n$coderReport\n\nПроверка Tester:\n$critique\n\n" +
                                "Реши, нужна ли доработка. Если нужна, начни ответ точной строкой VIXHUB_REVIEW:REVISE " +
                                "и дай краткое ТЗ для Coder. Если нет, начни с VIXHUB_REVIEW:APPROVE. " +
                                "Не заявляй о фактическом запуске тестов.")
                        if (!decision.contains("VIXHUB_REVIEW:REVISE")) {
                            reviewFeedback = ""
                            reviewComplete = true
                        } else {
                        revisionCount++
                        reviewFeedback = decision.substringAfter("VIXHUB_REVIEW:REVISE").take(5000)
                        log(coder.name, "Вношу исправления по результатам проверки…")
                        coderReport = ask(coder,
                            "Доработай предыдущее решение по замечаниям Boss.\nЗадача: $task\n" +
                                "Предыдущий ответ: $coderReport\nЗамечания Boss: $reviewFeedback\n" +
                                "Контекст и формат VIXHUB_FILES_JSON / VIXHUB_COMMANDS_JSON обязательны.")
                        outputs += coder to ("Доработка ${iteration + 1}:\n$coderReport")
                        proposedChanges = parseFileChanges(coderReport).mapNotNull { change ->
                            runCatching {
                                val existed = fileStore.exists(project, change.path)
                                val original = if (existed) fileStore.read(project, change.path) else ""
                                change.copy(originalContent = original, existedAtProposal = existed, baselineCaptured = true)
                            }.getOrNull()
                        }
                        proposedCommands = parseCommandProposals(coderReport)
                        }
                        }
                    }
                    if (revisionCount >= 2 && !reviewComplete) {
                        currentCoroutineContext().ensureActive()
                        log(tester.name, "Провожу заключительную проверку после второй доработки…")
                        val finalCritique = ask(tester,
                            "Это заключительная проверка после двух доработок Coder. Задача:\n$task\n\n" +
                                "Последний ответ Coder:\n$coderReport\n\nПредложенные файлы:\n" +
                                proposedChanges.joinToString("\n") { it.path } +
                                "\nПеречисли только оставшиеся реальные замечания или напиши, что критичных замечаний не осталось. " +
                                "Не заявляй о запуске тестов.")
                        finalReviewNote = finalCritique
                        outputs += tester to ("Заключительная проверка после двух доработок:\n$finalCritique")
                        val closure = ask(boss,
                            "Заключительная проверка Tester после двух доработок:\n$finalCritique\n\n" +
                                "Классифицируй оставшиеся замечания как критичные, некритичные или отсутствующие. " +
                                "Не запрашивай ещё одну доработку. Дай точную строку VIXHUB_REVIEW_STATUS: " +
                                "CLEAR, WARN или BLOCK, затем краткое обоснование.")
                        finalReviewNote = "Статус Boss: " + closure.take(1600) + "\nПроверка Tester: " + finalCritique.take(2200)
                        outputs += boss to ("Итоговый статус проверки:\n$closure")
                    }
                    if (finalReviewNote.isNotBlank()) {
                        AgentMemoryStore.add(prefs, project, "finding", "Проверка команды: ${task.take(60)}", finalReviewNote)
                    }
                }
                log(boss.name, "Проверяю результаты и собираю общий ответ…")
                val reports = outputs.joinToString("\n\n") { (agent, output) -> "=== ${agent.name} / ${agent.role} ===\n$output" }
                val finalRaw = ask(boss, "Задача:\n$task\n\nПлан:\n$plan\n\nОтчёты команды:\n$reports\n\n" +
                    "Собери итог, решения, риски и следующие шаги. Укажи число циклов проверки и статус финального ревью. " +
                    "Файлы только предложены и ещё не применены; тесты не запускались приложением. " +
                    "В самом конце добавь блок VIXHUB_MEMORY_JSON с JSON вида " +
                    "{\"entries\":[{\"type\":\"decision\",\"title\":\"Короткий заголовок\",\"content\":\"Подтверждённое решение\"}]}. " +
                    "Сохраняй только 1-5 долгосрочных фактов, подтверждённых отчётами: решения, архитектурные договорённости, ограничения и устойчивые риски. " +
                    "Не сохраняй предположения, временные статусы, персональные данные, токены, ключи или пароли. Если фактов нет, верни {\"entries\":[]}.")
                val extracted = AgentMemoryParser.extract(finalRaw)
                val final = extracted.first
                extracted.second.forEach { entry ->
                    AgentMemoryStore.add(prefs, project, entry.type, entry.title, entry.content)
                }
                AgentMemoryStore.add(prefs, project, "task", "Задача: ${task.take(70)}", final.take(1000))
                val current = mutableStates.value[project]
                if (current?.runId == runId) {
                    update(project, current.copy(running = false, stage = "Команда завершила работу", result = final, pendingChanges = proposedChanges, pendingCommands = proposedCommands))
                    persistHistory("completed", "Команда завершила работу", result = final)
                }
            } catch (cancelled: CancellationException) {
                val current = mutableStates.value[project]
                if (current?.runId == runId) {
                    update(project, current.copy(running = false, stage = "Задача остановлена"))
                    persistHistory("cancelled", "Задача остановлена")
                }
                throw cancelled
            } catch (e: Throwable) {
                val current = mutableStates.value[project]
                if (current?.runId == runId) {
                    val message = e.message ?: e::class.java.simpleName
                    val failedAgent = current.streamingAgent.ifBlank { events.lastOrNull()?.agent ?: "Система" }
                    events += AgentRunEvent(failedAgent, "Ошибка: $message")
                    val timeout = message.contains("timeout", ignoreCase = true) ||
                        message.contains("timed out", ignoreCase = true) ||
                        e is java.net.SocketTimeoutException
                    val stage = if (timeout) "Таймаут запроса агента" else "Ошибка команды"
                    update(project, current.copy(
                        running = false,
                        stage = stage,
                        error = message,
                        events = events.toList(),
                        streamingAgent = "",
                        streamingText = ""
                    ))
                    persistHistory("failed", stage, error = message)
                }
            } finally {
                val currentJob = currentCoroutineContext()[Job]
                synchronized(this@AgentTeamRunner) {
                    if (activeJobs[project] === currentJob) activeJobs.remove(project)
                }
            }
        }
        return runId
    }

    @Synchronized
    internal fun restoreHistory(project: String, entry: AgentTaskHistoryEntry) {
        if (project.isBlank()) return
        if (mutableStates.value[project]?.running == true) return
        update(project, AgentRunState(
            running = false,
            project = project,
            task = entry.task,
            stage = entry.stage,
            events = entry.events,
            result = entry.result,
            error = entry.error,
            pendingChanges = entry.pendingChanges,
            pendingCommands = entry.pendingCommands,
            runId = entry.id
        ))
    }

    @Synchronized
    fun markQueued(project: String, task: String, workId: String, historyRoot: java.io.File? = null) {
        activeJobs.remove(project)?.cancel()
        val stage = "Ожидаю сеть или запускаю фоновую задачу"
        update(project, AgentRunState(
            running = true,
            project = project,
            task = task,
            stage = stage,
            runId = workId
        ))
        historyRoot?.let { root ->
            AgentTaskHistoryStore.upsert(root, project, AgentTaskHistoryEntry(
                id = workId, task = task, status = "queued", stage = stage
            ))
        }
    }

    @Synchronized
    fun failQueued(project: String, workId: String, message: String, historyRoot: java.io.File? = null) {
        val current = mutableStates.value[project]
        if (current?.runId == workId) {
            update(project, current.copy(running = false, stage = "Не удалось запустить фоновую задачу", error = message))
            historyRoot?.let { root ->
                AgentTaskHistoryStore.upsert(root, project, AgentTaskHistoryEntry(
                    id = workId, task = current.task, status = "failed",
                    stage = "Не удалось запустить фоновую задачу", error = message
                ))
            }
        }
    }

    @Synchronized
    fun failRun(project: String, expectedRunId: String, message: String, historyRoot: java.io.File? = null, historyId: String = expectedRunId) {
        val current = mutableStates.value[project]
        if (current?.runId != expectedRunId) return
        activeJobs.remove(project)?.cancel()
        update(project, current.copy(
            running = false,
            stage = "Ошибка фоновой задачи",
            error = message,
            streamingAgent = "",
            streamingText = ""
        ))
        historyRoot?.let { root ->
            AgentTaskHistoryStore.upsert(root, project, AgentTaskHistoryEntry(
                id = historyId, task = current.task, status = "failed",
                stage = "Ошибка фоновой задачи", error = message
            ))
        }
    }

    @Synchronized
    fun stop(project: String, expectedRunId: String? = null) {
        val current = mutableStates.value[project]
        if (expectedRunId != null && current?.runId != expectedRunId) return
        activeJobs.remove(project)?.cancel()
        val latest = mutableStates.value[project]
        if (latest?.running == true) {
            update(project, latest.copy(running = false, stage = "Задача остановлена", streamingAgent = "", streamingText = ""))
        }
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
                    parts.any { it == ".." || it.isBlank() } || ProjectFileStore.isSensitivePath(path) || content.length > 256 * 1024) null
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

