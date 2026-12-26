package com.vixhub.ms

import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.launch

private val TeamPaper = Color(0xFFE9EEE8)
private val TeamMuted = Color(0xFF929C94)
private val TeamGreen = Color(0xFF9BCB83)

@Composable
fun AgentsPage(projectName: String, prefs: SharedPreferences, fileStore: ProjectFileStore, fallbackProvider: String,
    fallbackEndpoint: String, fallbackModel: String, fallbackKey: String) {
    var profiles by remember(projectName) { mutableStateOf(AgentTeamStore.load(prefs, projectName)) }
    var task by remember(projectName) { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    var showAddAgent by remember { mutableStateOf(false) }
    var newAgentName by remember { mutableStateOf("") }
    var newAgentRole by remember { mutableStateOf("") }
    var newAgentInstructions by remember { mutableStateOf("") }
    val runStates by AgentTeamRunner.states.collectAsState()
    val visibleRunState = runStates[projectName] ?: AgentRunState(project = projectName)
    var approvedPaths by remember(visibleRunState.runId, visibleRunState.pendingChanges) { mutableStateOf(visibleRunState.pendingChanges.map { it.path }.toSet()) }
    var applyStatus by remember(projectName) { mutableStateOf("") }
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

    Column(Modifier.fillMaxSize().padding(18.dp)) {
        Text("PROJECT TEAM", color = TeamMuted, fontSize = 10.sp, letterSpacing = 1.5.sp)
        Spacer(Modifier.height(6.dp))
        Text("Команда агентов", color = TeamPaper, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text(if (projectName.isBlank()) "Сначала выбери проект в Workspace" else "Проект: $projectName",
            color = TeamMuted, fontSize = 12.sp)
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
            LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 300.dp)) {
                items(profiles, key = { it.id }) { p ->
                    var model by remember(projectName, p.id, p.model) { mutableStateOf(p.model) }
                    var provider by remember(projectName, p.id, p.provider) { mutableStateOf(p.provider) }
                    var instructions by remember(projectName, p.id, p.instructions) { mutableStateOf(p.instructions) }
                    var endpoint by remember(projectName, p.id, p.endpoint) { mutableStateOf(p.endpoint) }
                    var apiKey by remember(projectName, p.id) { mutableStateOf(SecretStore(prefs, agentKeyAlias(projectName, p.id)).read()) }
                    Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(p.name, color = TeamPaper, fontWeight = FontWeight.SemiBold)
                                Text(p.description, color = TeamMuted, fontSize = 10.sp)
                            }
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
                    HorizontalDivider(color = Color(0xFF29312B))
                }
            }
        } else {
            profiles.filter { it.enabled }.forEach { p ->
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(34.dp).background(Color(0xFF28352B), RoundedCornerShape(9.dp)),
                        contentAlignment = Alignment.Center) {
                        Text(p.name.take(1), color = TeamGreen, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, color = TeamPaper, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(p.description, color = TeamMuted, fontSize = 10.sp)
                    }
                    Text(p.model.ifBlank { fallbackModel.ifBlank { "Общая модель" } },
                        color = TeamGreen, fontSize = 9.sp, maxLines = 1)
                }
                HorizontalDivider(color = Color(0xFF29312B))
            }
        }
        Spacer(Modifier.height(10.dp))
        Text("ЗАДАЧА ДЛЯ BOSS", color = TeamMuted, fontSize = 10.sp)
        OutlinedTextField(task, { task = it }, Modifier.fillMaxWidth(),
            placeholder = { Text("Опиши задачу для команды…") }, minLines = 2, maxLines = 4)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = {
                applyStatus = ""
                AgentTeamStore.save(prefs, projectName, profiles)
                AgentTeamRunner.start(prefs, projectName, fileStore, task, profiles, fallbackProvider,
                    fallbackEndpoint, fallbackModel, fallbackKey)
            }, enabled = !visibleRunState.running && projectName.isNotBlank() && task.isNotBlank()) {
                Text("Запустить команду")
            }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { AgentTeamRunner.stop(projectName) }, enabled = visibleRunState.running) {
                Text("Остановить")
            }
        }
        Spacer(Modifier.height(10.dp))
        if (visibleRunState.pendingChanges.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("ПРЕДЛОЖЕННЫЕ ИЗМЕНЕНИЯ", color = TeamGreen, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text("Выбери файлы, которые нужно записать. Непомеченные останутся без изменений.",
                color = TeamMuted, fontSize = 11.sp)
            visibleRunState.pendingChanges.forEach { change ->
                Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                    val existingFile = runCatching { fileStore.exists(projectName, change.path) }.getOrDefault(false)
                    val previousContent = if (existingFile) runCatching { fileStore.read(projectName, change.path) }.getOrNull() else null
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = change.path in approvedPaths, onCheckedChange = { checked ->
                            approvedPaths = if (checked) approvedPaths + change.path else approvedPaths - change.path
                        })
                        Text(change.path, color = TeamPaper, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Text(if (!existingFile) "НОВЫЙ ФАЙЛ" else "ИЗМЕНЕНИЕ СУЩЕСТВУЮЩЕГО ФАЙЛА",
                        color = TeamGreen, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    if (previousContent != null) {
                        Text("Было: " + previousContent.take(180).let { if (previousContent.length > 180) "$it…" else it },
                            color = TeamMuted, fontSize = 10.sp, maxLines = 3)
                    } else if (existingFile) {
                        Text("Предыдущая версия слишком большая или недоступна для предпросмотра.",
                            color = TeamMuted, fontSize = 10.sp)
                    }
                    Text("Будет: " + change.content.take(180).let { if (change.content.length > 180) "$it…" else it },
                        color = TeamPaper, fontSize = 10.sp, maxLines = 3)
                }
                HorizontalDivider(color = Color(0xFF29312B))
            }
            Button(onClick = {
                val result = runCatching {
                    visibleRunState.pendingChanges.filter { it.path in approvedPaths }.forEach { fileStore.write(projectName, it.path, it.content) }
                    "Сохранено файлов: ${visibleRunState.pendingChanges.count { it.path in approvedPaths }}"
                }
                applyStatus = result.getOrElse { "Ошибка записи: ${it.message}" }
            }, enabled = approvedPaths.isNotEmpty() && !applyStatus.startsWith("Сохранено")) { Text("Записать выбранные файлы") }
            if (applyStatus.isNotBlank()) Text(applyStatus, color = TeamGreen, fontSize = 11.sp)
            if (repoConfig.repository.isNotBlank()) {
                OutlinedButton(onClick = {
                    repoBusy = true
                    scope.launch {
                        runCatching {
                            val selected = visibleRunState.pendingChanges.filter { it.path in approvedPaths }
                            require(selected.isNotEmpty()) { "Выбери хотя бы один файл" }
                            selected.forEach { change ->
                                val expectedSha = ProjectRepoStore.fileSha(prefs, projectName, change.path)
                                val newSha = GitHubRepoClient.commitTextFile(repoConfig.repository, repoConfig.branch,
                                    change.path, change.content, repoToken, "VixHub: update ${change.path}", expectedSha)
                                if (newSha.isNotBlank()) ProjectRepoStore.saveFileSha(prefs, projectName, change.path, newSha)
                            }
                            "Отправлено в GitHub: ${selected.size} файл(ов)"
                        }.onSuccess { repoStatus = it }.onFailure { repoStatus = "Ошибка GitHub: ${it.message}" }
                        repoBusy = false
                    }
                }, enabled = !repoBusy && approvedPaths.isNotEmpty() && repoToken.isNotBlank()) {
                    Text("Отправить выбранные файлы в GitHub")
                }
            }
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
                    }, enabled = !terminalBusy) { Text("Проверить и запросить разрешение") }
                }
                HorizontalDivider(color = Color(0xFF29312B))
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
        Text("ХОД РАБОТЫ", color = TeamMuted, fontSize = 10.sp)
        Text(visibleRunState.stage, color = TeamGreen, fontSize = 12.sp)
        if (visibleRunState.error.isNotBlank()) Text(visibleRunState.error, color = Color(0xFFE59B8D), fontSize = 12.sp)
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(top = 5.dp)) {
            items(visibleRunState.events) { event ->
                Column(Modifier.padding(vertical = 4.dp)) {
                    Text(event.agent, color = TeamGreen, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Text(event.message, color = TeamMuted, fontSize = 11.sp)
                }
            }
            if (visibleRunState.result.isNotBlank()) item {
                Spacer(Modifier.height(8.dp))
                Text("ИТОГ BOSS", color = TeamGreen, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text(visibleRunState.result, color = TeamPaper, fontSize = 12.sp)
            }
        }
        Text("Терминал работает только в папке выбранного проекта. Команды записи, установки пакетов, запуска скриптов и произвольный shell пока заблокированы.", color = TeamMuted, fontSize = 10.sp)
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
