package com.vixhub.ms

import android.content.SharedPreferences
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.launch

private val TeamPaper = Color(0xFFEAF3FF)
private val TeamMuted = Color(0xFF91A2B8)
private val TeamGreen = Color(0xFF69AFFF)
private val TeamGlass = Color(0xB3101C2D)
private val TeamLine = Color(0xFF263B56)

@Composable
fun AgentsPage(projectName: String, prefs: SharedPreferences, fileStore: ProjectFileStore, fallbackProvider: String,
    fallbackEndpoint: String, fallbackModel: String, fallbackKey: String) {
    // Agents require a concrete project: fileStore operations reject blank project names.
    // Show a safe empty state instead of initializing project-scoped stores with "".
    if (projectName.isBlank()) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Сначала выбери проект", color = TeamPaper, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Команда агентов работает внутри проекта. Открой существующий проект во вкладке Workspace.",
                color = TeamMuted,
                fontSize = 13.sp
            )
        }
        return
    }
    var profiles by remember(projectName) { mutableStateOf(AgentTeamStore.load(prefs, projectName)) }
    var task by remember(projectName) { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    var appearanceAgentId by remember(projectName) { mutableStateOf<String?>(null) }
    var showAddAgent by remember { mutableStateOf(false) }
    var newAgentName by remember { mutableStateOf("") }
    var newAgentRole by remember { mutableStateOf("") }
    var newAgentInstructions by remember { mutableStateOf("") }
    val context = LocalContext.current
    val runStates by AgentTeamRunner.states.collectAsState()
    val visibleRunState = runStates[projectName] ?: AgentRunState(project = projectName)
    val workInfos by AgentTeamWorkManager.observe(context, projectName).observeAsState(initial = emptyList())
    val backgroundWorkState = workInfos.lastOrNull {
        it.state == androidx.work.WorkInfo.State.ENQUEUED ||
            it.state == androidx.work.WorkInfo.State.RUNNING ||
            it.state == androidx.work.WorkInfo.State.BLOCKED
    }?.state
    val backgroundWorkActive = backgroundWorkState != null
    val taskIsRunning = visibleRunState.running || backgroundWorkActive
    val backgroundStageText = when (backgroundWorkState) {
        androidx.work.WorkInfo.State.RUNNING -> "Фоновая задача выполняется."
        androidx.work.WorkInfo.State.ENQUEUED -> "Фоновая задача в очереди и ожидает запуска или сети."
        androidx.work.WorkInfo.State.BLOCKED -> "Фоновая задача ожидает предыдущую задачу."
        else -> visibleRunState.stage
    }
    var acceptedHunks by remember(visibleRunState.runId, visibleRunState.pendingChanges) {
        mutableStateOf<Map<String, Set<Int>>>(
            visibleRunState.pendingChanges.associate { change ->
                change.path to runCatching {
                    AgentDiffEngine.diff(change.originalContent, change.content).map { it.id }.toSet()
                }.getOrDefault(emptySet<Int>())
            }
        )
    }
    var applyStatus by remember(projectName) { mutableStateOf("") }
    var rollbackRecords by remember(projectName) { mutableStateOf(fileStore.rollbackRecords(projectName)) }
    var rollbackStatus by remember(projectName) { mutableStateOf("") }
    var rollbackToConfirm by remember { mutableStateOf<ProjectRollbackRecord?>(null) }
    var repoConfig by remember(projectName) { mutableStateOf(ProjectRepoStore.load(prefs, projectName)) }
    var repoToken by remember(projectName) { mutableStateOf(SecretStore(prefs, ProjectRepoStore.tokenAlias(projectName)).read()) }
    var repoTokenInput by remember(projectName) { mutableStateOf("") }
    var showRepoSettings by remember { mutableStateOf(false) }
    var showSyncConfirm by remember { mutableStateOf(false) }
    var repoStatus by remember { mutableStateOf("") }
    var repoBusy by remember { mutableStateOf(false) }
    var terminalCommand by remember(projectName) { mutableStateOf("") }
    var terminalOutput by remember(projectName) { mutableStateOf("") }
    var terminalBusy by remember(projectName) { mutableStateOf(false) }
    var terminalError by remember(projectName) { mutableStateOf("") }
    var showTerminalConfirm by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var backgroundStatus by remember(projectName) { mutableStateOf("") }
    var pendingTaskForPermission by remember(projectName) { mutableStateOf("") }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val pendingTask = pendingTaskForPermission
        pendingTaskForPermission = ""
        if (pendingTask.isNotBlank()) {
            runCatching { AgentTeamWorkManager.enqueue(context, projectName, pendingTask) }
                .onSuccess {
                    backgroundStatus = if (granted) "Задача запущена в фоне. Уведомления включены."
                    else "Задача запущена в фоне. Уведомления запрещены в настройках Android."
                }
                .onFailure { backgroundStatus = "Не удалось запустить: " + (it.message ?: "ошибка") }
        }
    }
    var memoryEntries by remember(projectName) { mutableStateOf(AgentMemoryStore.load(prefs, projectName)) }
    var historyEntries by remember(projectName) {
        mutableStateOf(AgentTaskHistoryStore.list(context.filesDir, projectName))
    }
    var showHistory by remember(projectName) { mutableStateOf(false) }
    var selectedHistoryId by remember(projectName) { mutableStateOf<String?>(null) }
    var memoryTitle by remember(projectName) { mutableStateOf("") }
    var memoryContent by remember(projectName) { mutableStateOf("") }
    LaunchedEffect(visibleRunState.runId, visibleRunState.running, visibleRunState.result, visibleRunState.error, workInfos) {
        historyEntries = AgentTaskHistoryStore.list(context.filesDir, projectName)
        if (!visibleRunState.running && visibleRunState.result.isNotBlank()) {
            memoryEntries = AgentMemoryStore.load(prefs, projectName)
        }
    }

    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(18.dp)) {
        Text("PROJECT TEAM", color = TeamMuted, fontSize = 10.sp, letterSpacing = 1.5.sp)
        Spacer(Modifier.height(6.dp))
        Text("Команда агентов", color = TeamPaper, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text("Проект: $projectName", color = TeamMuted, fontSize = 12.sp)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("ИСТОРИЯ ЗАДАЧ · ${historyEntries.size}", Modifier.weight(1f),
                color = TeamMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            TextButton(onClick = { showHistory = !showHistory }) {
                Text(if (showHistory) "Скрыть" else "Открыть")
            }
        }
        if (showHistory) {
            historyEntries.take(5).forEach { item ->
                val selected = selectedHistoryId == item.id
                Column(
                    Modifier.fillMaxWidth()
                        .background(if (selected) Color(0xFF13243A) else TeamGlass, RoundedCornerShape(9.dp))
                        .clickable { selectedHistoryId = if (selected) null else item.id }
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(item.task, Modifier.weight(1f), color = TeamPaper, fontSize = 10.sp, maxLines = 1)
                        Text(
                            when (item.status) {
                                "completed" -> "Готово"
                                "running" -> "В работе"
                                "queued" -> "В очереди"
                                "cancelled" -> "Остановлено"
                                else -> "Ошибка"
                            },
                            color = when (item.status) {
                                "completed" -> TeamGreen
                                "failed" -> Color(0xFFE59B8D)
                                else -> TeamMuted
                            }, fontSize = 9.sp
                        )
                    }
                    if (selected) {
                        if (item.result.isNotBlank()) Text(item.result, color = TeamPaper, fontSize = 10.sp, maxLines = 12)
                        if (item.error.isNotBlank()) Text(item.error, color = Color(0xFFE59B8D), fontSize = 10.sp)
                        Text(item.stage, color = TeamMuted, fontSize = 9.sp)
                        if (item.pendingChanges.isNotEmpty()) {
                            Text("Сохранено предложений файлов: ${item.pendingChanges.size}", color = TeamGreen, fontSize = 9.sp)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(
                                onClick = { AgentTeamRunner.restoreHistory(projectName, item) },
                                enabled = !taskIsRunning
                            ) { Text("Восстановить в рабочую область") }
                            TextButton(onClick = {
                                AgentTaskHistoryStore.remove(context.filesDir, projectName, item.id)
                                historyEntries = AgentTaskHistoryStore.list(context.filesDir, projectName)
                                selectedHistoryId = null
                            }) { Text("Удалить") }
                        }
                    }
                }
            }
            if (historyEntries.isEmpty()) Text("Здесь появятся завершённые и прерванные задачи.", color = TeamMuted, fontSize = 10.sp)
        }
        Spacer(Modifier.height(6.dp))
        Text("ПАМЯТЬ ПРОЕКТА · ${memoryEntries.size}", color = TeamMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        OutlinedTextField(memoryTitle, { memoryTitle = it }, Modifier.fillMaxWidth(),
            label = { Text("Короткая заметка / решение") }, singleLine = true)
        OutlinedTextField(memoryContent, { memoryContent = it }, Modifier.fillMaxWidth(),
            label = { Text("Что команде важно помнить") }, minLines = 2, maxLines = 3)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = {
                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                AgentMemoryStore.add(prefs, projectName, "note", memoryTitle, memoryContent)
                memoryTitle = ""; memoryContent = ""
                memoryEntries = AgentMemoryStore.load(prefs, projectName)
            }, enabled = memoryTitle.isNotBlank() && memoryContent.isNotBlank()) { Text("Сохранить заметку") }
        }
        memoryEntries.takeLast(4).asReversed().forEach { entry ->
            Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("[${entry.type}] ${entry.title}", Modifier.weight(1f), color = TeamGreen, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = {
                        AgentMemoryStore.remove(prefs, projectName, entry.id)
                        memoryEntries = AgentMemoryStore.load(prefs, projectName)
                    }) { Text("Удалить") }
                }
                Text(entry.content, color = TeamMuted, fontSize = 10.sp, maxLines = 3)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("СОСТАВ КОМАНДЫ", color = TeamMuted, fontSize = 10.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { showAddAgent = true }, enabled = projectName.isNotBlank()) { Text("＋ Агент") }
            TextButton(onClick = { showRepoSettings = !showRepoSettings }, enabled = projectName.isNotBlank()) { Text("GitHub") }
            TextButton(onClick = { showSettings = !showSettings }) {
                Text(if (showSettings) "Скрыть настройки" else "Настроить роли")
            }
        }
        if (showRepoSettings) {
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Text("РЕПОЗИТОРИЙ ПРОЕКТА", color = TeamMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(repoConfig.repository, { repoConfig = repoConfig.copy(repository = it) }, Modifier.fillMaxWidth(), label = { Text("owner/repository") }, singleLine = true)
                OutlinedTextField(repoConfig.branch, { repoConfig = repoConfig.copy(branch = it) }, Modifier.fillMaxWidth(), label = { Text("Ветка") }, singleLine = true)
                OutlinedTextField(repoTokenInput, { repoTokenInput = it }, Modifier.fillMaxWidth(), label = { Text("GitHub token (для приватных репозиториев и записи)") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = {
                        repoBusy = true
                        repoStatus = "Проверяю доступ к GitHub…"
                        scope.launch {
                            runCatching {
                                val accessToken = repoTokenInput.trim().ifBlank { repoToken }
                                val info = GitHubRepoClient.repository(repoConfig.repository, accessToken)
                                repoConfig = repoConfig.copy(repository = info.fullName, branch = repoConfig.branch.ifBlank { info.defaultBranch })
                                ProjectRepoStore.save(prefs, projectName, repoConfig)
                                if (repoTokenInput.isNotBlank()) {
                                    repoToken = repoTokenInput.trim()
                                    SecretStore(prefs, ProjectRepoStore.tokenAlias(projectName)).write(repoToken)
                                    repoTokenInput = ""
                                }
                                "Подключено: ${info.fullName} · ветка ${repoConfig.branch}"
                            }.onSuccess { repoStatus = it }.onFailure { repoStatus = "Ошибка GitHub: ${it.message}" }
                            repoBusy = false
                        }
                    }, enabled = !repoBusy && repoConfig.repository.isNotBlank()) { Text(if (repoBusy) "Проверка…" else "Проверить и связать") }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = { showSyncConfirm = true }, enabled = !repoBusy && repoConfig.repository.isNotBlank()) { Text("Загрузить файлы") }
                }
                if (repoStatus.isNotBlank()) Text(repoStatus, color = if (repoStatus.startsWith("Ошибка")) Color(0xFFE59B8D) else TeamMuted, fontSize = 11.sp)
                Text("Токен хранится в Android Keystore. Для записи нужен доступ Contents: Read and write. Публичный репозиторий можно читать без токена.", color = TeamMuted, fontSize = 10.sp)
            }
        }
        if (showSettings) {
            Column(Modifier.fillMaxWidth()) {
                profiles.forEach { p ->
                    var model by remember(projectName, p.id, p.model) { mutableStateOf(p.model) }
                    var provider by remember(projectName, p.id, p.provider) { mutableStateOf(p.provider) }
                    var instructions by remember(projectName, p.id, p.instructions) { mutableStateOf(p.instructions) }
                    var endpoint by remember(projectName, p.id, p.endpoint) { mutableStateOf(p.endpoint) }
                    var apiKey by remember(projectName, p.id) { mutableStateOf(SecretStore(prefs, agentKeyAlias(projectName, p.id)).read()) }
                    Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AgentAvatar(p, 30.dp)
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(p.name, color = TeamPaper, fontWeight = FontWeight.SemiBold)
                                Text(p.description, color = TeamMuted, fontSize = 10.sp)
                            }
                            TextButton(onClick = { appearanceAgentId = p.id }) { Text("Внешность") }
                            Switch(checked = p.enabled, onCheckedChange = { enabled ->
                                profiles = profiles.map { if (it.id == p.id) it.copy(enabled = enabled) else it }
                                AgentTeamStore.save(prefs, projectName, profiles)
                            })
                        }
                        OutlinedTextField(provider, { provider = it }, Modifier.fillMaxWidth(),
                            label = { Text("Провайдер (пусто = общий)") }, singleLine = true)
                        OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth(),
                            label = { Text("Model ID (пусто = общая модель)") }, singleLine = true)
                        OutlinedTextField(endpoint, { endpoint = it }, Modifier.fillMaxWidth(),
                            label = { Text("API endpoint (пусто = общий)") }, singleLine = true)
                        OutlinedTextField(instructions, { instructions = it }, Modifier.fillMaxWidth(),
                            label = { Text("Инструкции роли") }, minLines = 2)
                        OutlinedTextField(apiKey, { apiKey = it }, Modifier.fillMaxWidth(),
                            label = { Text("API key агента (пусто = общий ключ)") }, singleLine = true,
                            visualTransformation = PasswordVisualTransformation())
                        TextButton(onClick = {
                            profiles = profiles.map { if (it.id == p.id) it.copy(provider = provider.trim(),
                                model = model.trim(), endpoint = endpoint.trim(), instructions = instructions) else it }
                            AgentTeamStore.save(prefs, projectName, profiles)
                            SecretStore(prefs, agentKeyAlias(projectName, p.id)).write(apiKey.trim())
                        }) { Text("Сохранить роль") }
                        if (p.id.startsWith("custom_")) {
                            TextButton(onClick = {
                                profiles = profiles.filterNot { it.id == p.id }
                                AgentTeamStore.save(prefs, projectName, profiles)
                                SecretStore(prefs, agentKeyAlias(projectName, p.id)).write("")
                            }) { Text("Удалить агента") }
                        }
                    }
                    HorizontalDivider(color = TeamLine)
                }
            }
        } else {
            profiles.filter { it.enabled }.forEach { p ->
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    AgentAvatar(p, 34.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, color = TeamPaper, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(p.description, color = TeamMuted, fontSize = 10.sp)
                    }
                    Text(p.model.ifBlank { fallbackModel.ifBlank { "Общая модель" } },
                        color = TeamGreen, fontSize = 9.sp, maxLines = 1)
                }
                HorizontalDivider(color = TeamLine)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text("ЗАДАЧА ДЛЯ BOSS", color = TeamMuted, fontSize = 10.sp)
        OutlinedTextField(task, { task = it }, Modifier.fillMaxWidth(),
            placeholder = { Text("Опиши задачу для команды…") }, minLines = 2, maxLines = 4)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = {
                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                applyStatus = ""
                AgentTeamStore.save(prefs, projectName, profiles)
                if (Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    pendingTaskForPermission = task
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    runCatching { AgentTeamWorkManager.enqueue(context, projectName, task) }
                        .onSuccess { backgroundStatus = "Задача поставлена в очередь фонового выполнения." }
                        .onFailure { backgroundStatus = "Не удалось запустить: " + (it.message ?: "ошибка") }
                }
            }, enabled = !taskIsRunning && projectName.isNotBlank() &&
                task.isNotBlank() && task.toByteArray(Charsets.UTF_8).size <= 8 * 1024) {
                Text("Запустить команду")
            }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = {
                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                AgentTeamWorkManager.cancel(context, projectName)
            }, enabled = taskIsRunning) {
                Text("Остановить")
            }
        }
        if (task.toByteArray(Charsets.UTF_8).size > 8 * 1024) {
            Text("Слишком длинная задача: лимит фонового задания 8 КБ в UTF-8.", color = Color(0xFFE59B8D), fontSize = 10.sp)
        }
        if (backgroundStatus.isNotBlank()) {
            Text(backgroundStatus, color = TeamMuted, fontSize = 10.sp)
        }
        Spacer(Modifier.height(10.dp))
        if (visibleRunState.pendingChanges.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("ПРЕДЛОЖЕННЫЕ ИЗМЕНЕНИЯ", color = TeamGreen, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text("Каждый участок diff можно принять или отклонить отдельно. Перед записью VixHub проверит, что исходный файл не изменился.",
                color = TeamMuted, fontSize = 11.sp)
            visibleRunState.pendingChanges.forEach { change ->
                val hunks = remember(change.path, change.originalContent, change.content) {
                    runCatching { AgentDiffEngine.diff(change.originalContent, change.content) }.getOrDefault(emptyList())
                }
                Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
                    Text(change.path, color = TeamPaper, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        when {
                            !change.baselineCaptured -> "НЕТ СНИМКА ИСХОДНОГО ФАЙЛА. Применение заблокировано."
                            !change.existedAtProposal -> "НОВЫЙ ФАЙЛ"
                            else -> "ИЗМЕНЕНИЕ СУЩЕСТВУЮЩЕГО ФАЙЛА"
                        },
                        color = if (change.baselineCaptured) TeamGreen else Color(0xFFE59B8D),
                        fontSize = 9.sp, fontWeight = FontWeight.Bold
                    )
                    if (change.baselineCaptured && hunks.isNotEmpty()) {
                        hunks.forEach { hunk ->
                            val selected = hunk.id in acceptedHunks[change.path].orEmpty()
                            Column(Modifier.fillMaxWidth().padding(top = 7.dp)
                                .background(TeamGlass, RoundedCornerShape(8.dp)).padding(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = selected, onCheckedChange = { checked ->
                                        val current = acceptedHunks[change.path].orEmpty()
                                        acceptedHunks = acceptedHunks + (change.path to
                                            if (checked) current + hunk.id else current - hunk.id)
                                    })
                                    Text("Участок ${hunk.id + 1} · строки ${hunk.originalStart + 1}-${hunk.originalEnd}",
                                        color = TeamPaper, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                    Spacer(Modifier.weight(1f))
                                    Text(if (selected) "ПРИНЯТЬ" else "ОТКЛОНЁН",
                                        color = if (selected) TeamGreen else TeamMuted, fontSize = 8.sp)
                                }
                                hunk.originalLines.forEach { line ->
                                    Text("− $line", color = Color(0xFFE59B8D), fontSize = 10.sp,
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                                }
                                hunk.proposedLines.forEach { line ->
                                    Text("+ $line", color = TeamGreen, fontSize = 10.sp,
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                                }
                            }
                        }
                    } else if (change.baselineCaptured) {
                        Text("Изменений не найдено.", color = TeamMuted, fontSize = 10.sp)
                    }
                }
                HorizontalDivider(color = TeamLine)
            }
            Button(onClick = {
                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                val result = runCatching {
                    val approved = visibleRunState.pendingChanges.mapNotNull { change ->
                        val ids = acceptedHunks[change.path].orEmpty()
                        if (ids.isEmpty()) null else {
                            require(change.baselineCaptured) { "Нет исходного снимка для ${change.path}" }
                            val hunks = AgentDiffEngine.diff(change.originalContent, change.content)
                            val merged = AgentDiffEngine.merge(change.originalContent, hunks, ids)
                            ProjectApprovedChange(change.path, change.originalContent, change.existedAtProposal, merged)
                        }
                    }
                    val rollbackIds = fileStore.applyBatchWithRollback(projectName, approved)
                    rollbackRecords = fileStore.rollbackRecords(projectName)
                    "Применено файлов: ${rollbackIds.size}. Все изменения записаны одним пакетом; созданы точки отката."
                }
                applyStatus = result.getOrElse { "Ошибка применения: ${it.message}" }
            }, enabled = visibleRunState.pendingChanges.any { acceptedHunks[it.path].orEmpty().isNotEmpty() } &&
                visibleRunState.pendingChanges.all { acceptedHunks[it.path].orEmpty().isEmpty() || it.baselineCaptured } &&
                !applyStatus.startsWith("Применено") && !taskIsRunning) {
                Text("Применить выбранные участки")
            }
            if (applyStatus.isNotBlank()) Text(applyStatus, color = if (applyStatus.startsWith("Ошибка")) Color(0xFFE59B8D) else TeamGreen, fontSize = 11.sp)
            if (repoConfig.repository.isNotBlank()) {
                OutlinedButton(onClick = {
                    repoBusy = true
                    scope.launch {
                        runCatching {
                            val selectedFiles = visibleRunState.pendingChanges.mapNotNull { change ->
                                val ids = acceptedHunks[change.path].orEmpty()
                                if (ids.isEmpty()) null else {
                                    require(change.baselineCaptured) { "Нет исходного снимка для ${change.path}" }
                                    val merged = AgentDiffEngine.merge(
                                        change.originalContent,
                                        AgentDiffEngine.diff(change.originalContent, change.content),
                                        ids
                                    )
                                    GitHubCommitFile(
                                        path = change.path,
                                        content = merged,
                                        expectedSha = ProjectRepoStore.fileSha(prefs, projectName, change.path)
                                    )
                                }
                            }
                            require(selectedFiles.isNotEmpty()) { "Выбери хотя бы один участок" }
                            val committed = GitHubRepoClient.commitTextFiles(
                                repoConfig.repository,
                                repoConfig.branch,
                                selectedFiles,
                                repoToken,
                                "VixHub: reviewed multi-file update"
                            )
                            committed.fileShas.forEach { (path, sha) ->
                                ProjectRepoStore.saveFileSha(prefs, projectName, path, sha)
                            }
                            "Один commit ${committed.commitSha.take(7)} · файлов: ${selectedFiles.size}"
                        }.onSuccess { repoStatus = it }.onFailure { repoStatus = "Ошибка GitHub: ${it.message}" }
                        repoBusy = false
                    }
                }, enabled = !repoBusy && !taskIsRunning && acceptedHunks.values.any { it.isNotEmpty() } && repoToken.isNotBlank()) {
                    Text("Отправить принятые участки в GitHub")
                }
            }
        }
        if (rollbackRecords.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("ТОЧКИ ОТКАТА", color = TeamMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            rollbackRecords.take(8).forEach { record ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(record.path, color = TeamPaper, fontSize = 10.sp)
                        Text(java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.getDefault())
                            .format(java.util.Date(record.createdAt)), color = TeamMuted, fontSize = 9.sp)
                    }
                    TextButton(onClick = { rollbackToConfirm = record }) { Text("Откатить") }
                }
            }
            if (rollbackStatus.isNotBlank()) Text(rollbackStatus, color = TeamGreen, fontSize = 10.sp)
        }
        Spacer(Modifier.height(12.dp))
        if (visibleRunState.pendingCommands.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text("КОМАНДЫ, ПРЕДЛОЖЕННЫЕ CODER", color = TeamGreen, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text("Агент не запускает их сам. Каждую команду нужно отдельно проверить и подтвердить.", color = TeamMuted, fontSize = 10.sp)
            visibleRunState.pendingCommands.forEach { proposal ->
                Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                    Text(proposal.purpose, color = TeamPaper, fontSize = 11.sp)
                    Text(proposal.command, color = TeamGreen, fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                    TextButton(onClick = {
                        terminalCommand = proposal.command
                        terminalError = runCatching { SafeTerminalPolicy.parse(proposal.command); "" }
                            .getOrElse { it.message ?: "Команда не разрешена." }
                        if (terminalError.isBlank() && !terminalBusy) showTerminalConfirm = true
                    }, enabled = !terminalBusy && !taskIsRunning) { Text("Проверить и запросить разрешение") }
                }
                HorizontalDivider(color = TeamLine)
            }
        }
        Text("ЛОКАЛЬНЫЙ ТЕРМИНАЛ", color = TeamMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Text("Только чтение: pwd, ls, cat, wc. Одна команда за раз, без shell-операторов. Запуск всегда подтверждается вручную.", color = TeamMuted, fontSize = 10.sp)
        OutlinedTextField(value = terminalCommand, onValueChange = { terminalCommand = it; terminalError = "" },
            modifier = Modifier.fillMaxWidth(), label = { Text("Команда для " + projectName) },
            placeholder = { Text("например: ls -la или cat README.md") }, singleLine = true, enabled = !terminalBusy)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = {
                terminalError = runCatching { SafeTerminalPolicy.parse(terminalCommand); "" }
                    .getOrElse { it.message ?: "Команда не разрешена." }
                if (terminalError.isBlank()) showTerminalConfirm = true
            }, enabled = projectName.isNotBlank() && terminalCommand.isNotBlank() && !terminalBusy) {
                Text(if (terminalBusy) "Выполняется…" else "Проверить и запустить")
            }
            if (terminalBusy) { Spacer(Modifier.width(10.dp)); CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp) }
        }
        if (terminalError.isNotBlank()) Text(terminalError, color = Color(0xFFE59B8D), fontSize = 11.sp)
        if (terminalOutput.isNotBlank()) {
            Text("ВЫВОД", color = TeamMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            Text(terminalOutput, color = TeamPaper, fontSize = 10.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
        }
        Text("ПАНЕЛЬ ПРОЦЕССА · АГЕНТЫ И МОДЕЛИ", color = TeamMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Text(if (visibleRunState.running) visibleRunState.stage else backgroundStageText,
            color = TeamGreen, fontSize = 12.sp)
        if (taskIsRunning) {
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = TeamGreen)
                Spacer(Modifier.width(8.dp))
                Text(
                    when (backgroundWorkState) {
                        androidx.work.WorkInfo.State.ENQUEUED -> "Ожидает доступной сети и запуска WorkManager"
                        androidx.work.WorkInfo.State.BLOCKED -> "Ожидает завершения предыдущей фоновой задачи"
                        androidx.work.WorkInfo.State.RUNNING -> "Фоновый исполнитель активен"
                        else -> "Агенты выполняют запросы к моделям"
                    },
                    color = TeamMuted, fontSize = 10.sp
                )
            }
        }
        if (visibleRunState.error.isNotBlank()) Text(visibleRunState.error, color = Color(0xFFE59B8D), fontSize = 12.sp)
        Column(Modifier.fillMaxWidth().padding(top = 7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            profiles.filter { it.enabled }.forEach { profile ->
                val agentEvents = visibleRunState.events.filter { it.agent == profile.name }
                val isStreaming = visibleRunState.streamingAgent == profile.name && visibleRunState.streamingText.isNotBlank()
                val lastAgentEvent = agentEvents.lastOrNull()
                val isFailed = lastAgentEvent?.message?.startsWith("Ошибка") == true
                val isTimeout = isFailed && lastAgentEvent?.message?.contains("timeout", ignoreCase = true) == true
                val isActive = isStreaming || (visibleRunState.running &&
                    visibleRunState.events.lastOrNull()?.agent == profile.name)
                Column(
                    Modifier.fillMaxWidth().background(TeamGlass, RoundedCornerShape(10.dp))
                        .padding(horizontal = 11.dp, vertical = 9.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AgentAvatar(profile, 32.dp)
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(profile.name, color = TeamPaper, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(profile.role, color = TeamMuted, fontSize = 9.sp)
                        }
                        Text(
                            when {
                                isTimeout -> "ТАЙМАУТ"
                                isFailed -> "ОШИБКА"
                                isStreaming -> "ОТВЕЧАЕТ"
                                isActive -> "В РАБОТЕ"
                                agentEvents.isNotEmpty() -> "ЭТАП ЗАВЕРШЁН"
                                else -> "ОЖИДАНИЕ"
                            },
                            color = when { isTimeout || isFailed -> Color(0xFFE59B8D); isActive -> TeamGreen; else -> TeamMuted },
                            fontSize = 8.sp, fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.height(5.dp))
                    val providerName = profile.provider.ifBlank { fallbackProvider }
                    val modelName = profile.model.ifBlank { fallbackModel.ifBlank { "Модель не выбрана" } }
                    Text("$providerName  ·  $modelName", color = TeamGreen, fontSize = 9.sp, maxLines = 1)
                    agentEvents.takeLast(3).forEach { event ->
                        Text(event.message, color = TeamMuted, fontSize = 10.sp, lineHeight = 15.sp,
                            modifier = Modifier.padding(top = 4.dp))
                    }
                    if (isStreaming) {
                        HorizontalDivider(Modifier.padding(vertical = 6.dp), color = TeamLine)
                        Text("ПОТОК ОТВЕТА", color = TeamGreen, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                        Text(visibleRunState.streamingText, color = TeamPaper, fontSize = 10.sp, lineHeight = 15.sp)
                    }
                }
            }
            if (visibleRunState.result.isNotBlank()) {
                Column(Modifier.fillMaxWidth().background(Color(0xFF10243A), RoundedCornerShape(10.dp)).padding(12.dp)) {
                    Text("ИТОГ BOSS", color = TeamGreen, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    Text(visibleRunState.result, color = TeamPaper, fontSize = 11.sp, lineHeight = 16.sp)
                }
            }
        }
        Text("Здесь отображаются этапы, модели и видимые ответы агентов. Скрытые внутренние рассуждения провайдера недоступны через API.",
            color = TeamMuted, fontSize = 9.sp)
        Text("Терминал работает только в папке выбранного проекта. Команды записи, установки пакетов, запуска скриптов и произвольный shell пока заблокированы.", color = TeamMuted, fontSize = 10.sp)
    }

    appearanceAgentId?.let { agentId ->
        profiles.firstOrNull { it.id == agentId }?.let { selected ->
            AgentAppearanceDialog(
                profile = selected,
                onDismiss = { appearanceAgentId = null },
                onSave = { avatarId, accentId ->
                    profiles = profiles.map {
                        if (it.id == selected.id) it.copy(avatarId = avatarId, accentId = accentId) else it
                    }
                    AgentTeamStore.save(prefs, projectName, profiles)
                    appearanceAgentId = null
                }
            )
        } ?: run { appearanceAgentId = null }
    }

    if (showAddAgent) {
        AlertDialog(
            onDismissRequest = { showAddAgent = false },
            title = { Text("Новый агент") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(newAgentName, { newAgentName = it }, label = { Text("Имя агента") }, singleLine = true)
                    OutlinedTextField(newAgentRole, { newAgentRole = it }, label = { Text("Роль") }, singleLine = true)
                    OutlinedTextField(newAgentInstructions, { newAgentInstructions = it }, label = { Text("Инструкции") }, minLines = 3)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = newAgentName.trim()
                    if (name.isNotBlank()) {
                        val id = "custom_" + java.util.UUID.randomUUID().toString().take(8)
                        profiles = profiles + AgentProfile(
                            id = id,
                            name = name,
                            role = newAgentRole.trim().ifBlank { "Custom" },
                            description = "Пользовательский агент",
                            instructions = newAgentInstructions.trim()
                        )
                        AgentTeamStore.save(prefs, projectName, profiles)
                    }
                    newAgentName = ""; newAgentRole = ""; newAgentInstructions = ""
                    showAddAgent = false
                }) { Text("Добавить") }
            },
            dismissButton = { TextButton(onClick = { showAddAgent = false }) { Text("Отмена") } }
        )
    }
    rollbackToConfirm?.let { record ->
        AlertDialog(
            onDismissRequest = { rollbackToConfirm = null },
            title = { Text("Подтвердить откат?") },
            text = { Text("Файл ${record.path} будет восстановлен из сохранённой копии. Текущая версия будет заменена.") },
            confirmButton = {
                TextButton(onClick = {
                    rollbackToConfirm = null
                    runCatching { fileStore.rollback(projectName, record.id) }
                        .onSuccess {
                            rollbackRecords = fileStore.rollbackRecords(projectName)
                            rollbackStatus = "Восстановлена версия: ${record.path}"
                        }.onFailure { rollbackStatus = "Ошибка отката: ${it.message}" }
                }) { Text("Восстановить") }
            },
            dismissButton = { TextButton(onClick = { rollbackToConfirm = null }) { Text("Отмена") } }
        )
    }
    if (showTerminalConfirm) {
        AlertDialog(onDismissRequest = { showTerminalConfirm = false },
            title = { Text("Разрешить команду?") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Команда будет запущена внутри локальной папки проекта " + projectName + ".")
                Text(terminalCommand, color = TeamGreen, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                Text("Только команды чтения. Максимум 15 секунд и 32 КБ вывода. Запись файлов запрещена.", color = TeamMuted, fontSize = 11.sp)
            } },
            confirmButton = { TextButton(onClick = {
                showTerminalConfirm = false; terminalBusy = true; terminalOutput = ""; terminalError = ""
                scope.launch {
                    runCatching { SafeTerminal(fileStore).execute(projectName, terminalCommand) }
                        .onSuccess { result -> terminalOutput = "$ " + result.command + "\n" + result.output + if (result.exitCode >= 0) "\n[exit " + result.exitCode + "]" else "" }
                        .onFailure { terminalError = "Ошибка запуска: " + (it.message ?: "неизвестная ошибка") }
                    terminalBusy = false
                }
            }) { Text("Разрешить запуск") } },
            dismissButton = { TextButton(onClick = { showTerminalConfirm = false }) { Text("Отмена") } }
        )
    }
    if (showSyncConfirm) {
        AlertDialog(
            onDismissRequest = { showSyncConfirm = false },
            title = { Text("Загрузить репозиторий?") },
            text = { Text("Текстовые файлы выбранной ветки будут загружены в локальный проект. Совпадающие файлы будут перезаписаны.") },
            confirmButton = {
                TextButton(onClick = {
                    showSyncConfirm = false
                    repoBusy = true
                    scope.launch {
                        runCatching {
                            val entries = GitHubRepoClient.tree(repoConfig.repository, repoConfig.branch, repoToken)
                                .filter { GitHubRepoClient.isTextCandidate(it.path) && it.size in 1..(256L * 1024) }
                                .take(80)
                            var saved = 0
                            entries.forEach { entry ->
                                runCatching {
                                    val content = GitHubRepoClient.readTextFile(repoConfig.repository, repoConfig.branch, entry.path, repoToken)
                                    fileStore.write(projectName, entry.path, content)
                                    if (entry.sha.isNotBlank()) ProjectRepoStore.saveFileSha(prefs, projectName, entry.path, entry.sha)
                                    saved++
                                }
                            }
                            "Загружено файлов: $saved из ${entries.size}"
                        }.onSuccess { repoStatus = it }.onFailure { repoStatus = "Ошибка синхронизации: ${it.message}" }
                        repoBusy = false
                    }
                }) { Text("Загрузить") }
            },
            dismissButton = { TextButton(onClick = { showSyncConfirm = false }) { Text("Отмена") } }
        )
    }
}
