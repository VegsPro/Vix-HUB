package com.vixhub.ms

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private val Ink = Color(0xFF070B12)
private val Panel = Color(0xCC101A2A)
private val Muted = Color(0xFF91A2B8)
private val Green = Color(0xFF69AFFF)
private val Paper = Color(0xFFEAF3FF)
private val GlassLine = Color(0xFF263B56)
private val GlassBlue = Color(0xFF14243A)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = getSharedPreferences("vixhub", MODE_PRIVATE)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                background = Ink, surface = Panel, primary = Green,
                secondary = Color(0xFF9CCBFF), onBackground = Paper, onSurface = Paper, onPrimary = Ink,
                surfaceVariant = GlassBlue, onSurfaceVariant = Muted, outline = GlassLine
            )) {
                VixHubApp(store)
            }
        }
    }
}

private enum class Page(val label: String) {
    WORKSPACE("Workspace"), FILES("Files"), CLOUD("Vix Cloud"), AGENTS("Agents"), CHAT("AI chat"), SETTINGS("Settings")
}

@Composable
private fun VixHubApp(store: android.content.SharedPreferences) {
    var page by remember { mutableStateOf(Page.WORKSPACE) }
    var projects by remember { mutableStateOf(store.getStringSet("projects", emptySet())?.toList() ?: emptyList()) }
    var showNew by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var selectedProject by remember { mutableStateOf("") }
    val context = LocalContext.current
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val projectFiles = remember { ProjectFileStore(context.filesDir) }
    var provider by remember { mutableStateOf(store.getString("provider", "OpenAI-compatible") ?: "OpenAI-compatible") }
    var model by remember { mutableStateOf(store.getString("model", "") ?: "") }
    var endpoint by remember { mutableStateOf(store.getString("endpoint", "https://api.openai.com/v1") ?: "") }
    var apiKey by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("Выбери модель в настройках и отправь первое сообщение.") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val keyStore = remember { SecretStore(store) }
    val cloudKeyStore = remember { SecretStore(store, "vixhub_cloud_token") }

    Column(Modifier.fillMaxSize().background(Ink).imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("VIXHUB", color = Paper, fontSize = 21.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
                Text("AI DEVELOPMENT ENVIRONMENT", color = Muted, fontSize = 9.sp, letterSpacing = 1.4.sp)
            }
            Text("0.3.0", color = Green, fontSize = 12.sp)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Page.entries.forEach { item ->
                val selected = page == item
                Column(
                    Modifier.weight(1f).clickable {
                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                        page = item
                    }.background(if (selected) Color(0xFF13243A) else Color.Transparent, RoundedCornerShape(8.dp))
                        .padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(item.label, color = if (selected) Green else Muted, fontSize = 10.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                    Spacer(Modifier.height(5.dp))
                    Box(Modifier.width(20.dp).height(2.dp).background(if (selected) Green else Color.Transparent))
                }
            }
        }
        when (page) {
            Page.WORKSPACE -> Workspace(projects, onNew = { showNew = true }, onOpen = { name -> selectedProject = name; page = Page.FILES })
            Page.FILES -> ProjectFilesPage(selectedProject, projectFiles)
            Page.CLOUD -> VixCloudPage(cloudKeyStore)
            Page.AGENTS -> AgentsPage(selectedProject, store, projectFiles, provider, endpoint, model, keyStore.read())
            Page.CHAT -> ChatPage(prompt, { prompt = it }, answer, busy, provider, model, onSend = {
                if (prompt.isNotBlank() && !busy) {
                    val message = prompt
                    prompt = ""
                    busy = true
                    scope.launch {
                        answer = ""
                        answer = runCatching {
                            AiGateway.chat(provider, endpoint, model, keyStore.read(), message) { chunk ->
                                answer += chunk
                            }
                        }.getOrElse { "Ошибка запроса: ${it.message ?: "неизвестная ошибка"}" }
                        busy = false
                    }
                }
            })
            Page.SETTINGS -> SettingsPage(provider, {
                provider = it
                store.edit().putString("provider", it).apply()
                val defaultEndpoint = when (it) {
                    "OpenAI" -> "https://api.openai.com/v1"
                    "Anthropic" -> "https://api.anthropic.com"
                    "Google Gemini" -> "https://generativelanguage.googleapis.com"
                    "DeepSeek" -> "https://api.deepseek.com/v1"
                    "OpenRouter" -> "https://openrouter.ai/api/v1"
                    "Ollama" -> "http://127.0.0.1:11434/v1"
                    else -> endpoint
                }
                if (it != "OpenAI-compatible") {
                    endpoint = defaultEndpoint
                    store.edit().putString("endpoint", defaultEndpoint).apply()
                }
            },
                model, { model = it; store.edit().putString("model", it).apply() },
                endpoint, { endpoint = it; store.edit().putString("endpoint", it).apply() },
                apiKey, { apiKey = it }, onSaveKey = { keyStore.write(apiKey); apiKey = "" }, savedApiKey = keyStore.read())
        }
    }

    if (showNew) {
        AlertDialog(
            onDismissRequest = { showNew = false },
            title = { Text("Новый проект") },
            text = { OutlinedTextField(newName, { newName = it }, label = { Text("Название проекта") }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    val name = newName.trim()
                    if (name.isNotEmpty()) {
                        projects = (projects + name).distinct()
                        store.edit().putStringSet("projects", projects.toSet()).apply()
                    }
                    newName = ""; showNew = false
                }) { Text("Создать") }
            },
            dismissButton = { TextButton(onClick = { showNew = false }) { Text("Отмена") } }
        )
    }
}

@Composable
private fun Workspace(projects: List<String>, onNew: () -> Unit, onOpen: (String) -> Unit) {
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Text("ТВОИ ПРОЕКТЫ", color = Muted, fontSize = 11.sp, letterSpacing = 1.5.sp)
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Рабочее пространство", color = Paper, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
                Text("Локальные проекты и подключённые репозитории", color = Muted, fontSize = 12.sp)
            }
            FilledTonalButton(onClick = onNew) { Icon(Icons.Default.Add, null); Text(" Новый") }
        }
        Spacer(Modifier.height(22.dp))
        if (projects.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.FolderOpen, null, tint = Green, modifier = Modifier.size(42.dp))
                    Spacer(Modifier.height(12.dp))
                    Text("Пока нет проектов", color = Paper, fontSize = 17.sp)
                    Text("Создай проект, чтобы начать работу с агентами.", color = Muted, fontSize = 12.sp)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = onNew) { Text("Создать проект") }
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(projects) { name ->
                    Row(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(10.dp)).clickable { onOpen(name) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Folder, null, tint = Green)
                        Spacer(Modifier.width(12.dp))
                        Text(name, Modifier.weight(1f), color = Paper, fontWeight = FontWeight.Medium)
                        Icon(Icons.Default.ChevronRight, null, tint = Muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProjectFilesPage(project: String, store: ProjectFileStore) {
    var directory by remember(project) { mutableStateOf("") }
    var entries by remember(project, directory) { mutableStateOf(runCatching { store.list(project, directory) }.getOrDefault(emptyList())) }
    var openPath by remember { mutableStateOf<String?>(null) }
    var editorText by remember { mutableStateOf("") }
    var showCreate by remember { mutableStateOf(false) }
    var newFileName by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    fun refresh() { entries = runCatching { store.list(project, directory) }.getOrDefault(emptyList()) }
    Column(Modifier.fillMaxSize().padding(18.dp)) {
        Text("LOCAL WORKSPACE", color = Muted, fontSize = 10.sp, letterSpacing = 1.4.sp)
        Spacer(Modifier.height(6.dp))
        Text(project, color = Paper, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text(if (directory.isBlank()) "Корень проекта" else directory, color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(12.dp))
        if (openPath == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (directory.isNotBlank()) TextButton(onClick = {
                    directory = directory.substringBeforeLast('/', "")
                    refresh()
                }) { Text("← Назад") }
                Spacer(Modifier.weight(1f))
                FilledTonalButton(onClick = { showCreate = true }) { Icon(Icons.Default.Add, null); Text(" Файл") }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(entries, key = { it.relativePath }) { entry ->
                    Row(Modifier.fillMaxWidth().clickable {
                        if (entry.directory) {
                            directory = entry.relativePath
                            refresh()
                        } else {
                            openPath = entry.relativePath
                            editorText = runCatching { store.read(project, entry.relativePath) }
                                .getOrElse { status = it.message ?: "Не удалось открыть"; "" }
                        }
                    }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (entry.directory) Icons.Default.Folder else Icons.Default.InsertDriveFile,
                            null, tint = if (entry.directory) Green else Muted)
                        Spacer(Modifier.width(12.dp))
                        Text(entry.name, Modifier.weight(1f), color = Paper, fontSize = 13.sp)
                        if (!entry.directory) Text("${entry.size} B", color = Muted, fontSize = 10.sp)
                    }
                    HorizontalDivider(color = Color(0xFF29312B))
                }
                if (entries.isEmpty()) item { Text("Папка пуста. Создай первый файл.", color = Muted, modifier = Modifier.padding(12.dp)) }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { openPath = null; status = ""; refresh() }) { Text("← Файлы") }
                Spacer(Modifier.weight(1f))
                Button(onClick = {
                    runCatching { store.write(project, openPath!!, editorText) }
                        .onSuccess { status = "Сохранено" }
                        .onFailure { status = "Ошибка: ${it.message}" }
                    refresh()
                }) { Icon(Icons.Default.Save, null); Text(" Сохранить") }
            }
            Text(openPath!!, color = Green, fontSize = 11.sp)
            OutlinedTextField(editorText, { editorText = it }, Modifier.fillMaxWidth().weight(1f),
                placeholder = { Text("Содержимое файла...") }, textStyle = androidx.compose.ui.text.TextStyle(
                    color = Paper, fontSize = 13.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                ), minLines = 12)
            Text(status, color = Muted, fontSize = 11.sp)
        }
    }
    if (showCreate) {
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("Новый файл") },
            text = { OutlinedTextField(newFileName, { newFileName = it }, label = { Text("Имя файла") }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    val name = newFileName.trim()
                    if (name.isNotBlank() && !name.contains('/')) {
                        val path = if (directory.isBlank()) name else "${directory.trimEnd('/')}/$name"
                        runCatching { store.write(project, path, "") }
                            .onSuccess { status = "Файл создан"; refresh() }
                            .onFailure { status = "Ошибка: ${it.message}" }
                    }
                    newFileName = ""; showCreate = false
                }) { Text("Создать") }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Отмена") } }
        )
    }
}

@Composable
private fun VixCloudPage(tokenStore: SecretStore) {
    var token by remember { mutableStateOf(tokenStore.read()) }
    var tokenInput by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Нажми «Подключиться», чтобы проверить Vix API.") }
    var groups by remember { mutableStateOf(emptyList<VixCloudClient.Group>()) }
    var files by remember { mutableStateOf(emptyList<VixCloudClient.RemoteFile>()) }
    var selectedFolder by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().padding(18.dp)) {
        Text("VIX STORAGE", color = Muted, fontSize = 11.sp, letterSpacing = 1.5.sp)
        Spacer(Modifier.height(8.dp))
        Text("Vix Cloud", color = Paper, fontSize = 25.sp, fontWeight = FontWeight.SemiBold)
        Text("Подключение к существующему файловому API Vix", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(14.dp))
        OutlinedTextField(tokenInput, { tokenInput = it }, Modifier.fillMaxWidth(),
            label = { Text("Токен доступа к Vix API") }, singleLine = true)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = {
                if (tokenInput.isNotBlank()) {
                    token = tokenInput.trim()
                    tokenStore.write(token)
                    tokenInput = ""
                }
                loading = true
                status = "Подключение..."
                scope.launch {
                    runCatching {
                        baseUrl = VixCloudClient.resolveBaseUrl()
                        val health = VixCloudClient.health(baseUrl)
                        groups = VixCloudClient.groups(baseUrl, token)
                        "API доступен: $health. Папок: ${groups.size}"
                    }.onSuccess { status = it }.onFailure { status = "Ошибка: ${it.message}" }
                    loading = false
                }
            }, enabled = !loading) { Text(if (loading) "Подключение..." else "Подключиться") }
            Spacer(Modifier.width(10.dp))
            Text(if (token.isBlank()) "Токен не задан" else "Токен сохранён", color = Muted, fontSize = 11.sp)
        }
        Spacer(Modifier.height(10.dp))
        Text(status, color = if (status.startsWith("Ошибка")) Color(0xFFE59B8D) else Muted, fontSize = 12.sp)
        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Color(0xFF29312B))
        Text(if (selectedFolder.isBlank()) "ПАПКИ" else "ФАЙЛЫ / $selectedFolder",
            color = Muted, fontSize = 10.sp, letterSpacing = 1.2.sp)
        Spacer(Modifier.height(6.dp))
        if (selectedFolder.isNotBlank()) {
            TextButton(onClick = { selectedFolder = ""; files = emptyList() }) { Text("← Все папки") }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (selectedFolder.isBlank()) {
                items(groups, key = { it.name }) { group ->
                    Row(Modifier.fillMaxWidth().clickable {
                        selectedFolder = group.name
                        loading = true
                        scope.launch {
                            runCatching { VixCloudClient.files(baseUrl, token, group.name) }
                                .onSuccess { files = it; status = "Файлов: ${it.size}" }
                                .onFailure { status = "Ошибка: ${it.message}" }
                            loading = false
                        }
                    }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Folder, null, tint = Green)
                        Spacer(Modifier.width(12.dp))
                        Text(group.name, Modifier.weight(1f), color = Paper)
                        if (group.protected) Icon(Icons.Default.Lock, null, tint = Muted, modifier = Modifier.size(16.dp))
                        Icon(Icons.Default.ChevronRight, null, tint = Muted)
                    }
                    HorizontalDivider(color = Color(0xFF29312B))
                }
            } else {
                items(files, key = { it.name }) { file ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.InsertDriveFile, null, tint = Green)
                        Spacer(Modifier.width(12.dp))
                        Text(file.name, Modifier.weight(1f), color = Paper, fontSize = 13.sp)
                        Text(file.size?.let { "${it} B" } ?: "", color = Muted, fontSize = 10.sp)
                    }
                    HorizontalDivider(color = Color(0xFF29312B))
                }
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text("Доступ к защищённым папкам зависит от токена и прав на сервере. Секрет хранится локально в Android Keystore.",
            color = Muted, fontSize = 10.sp)
    }
}

@Composable
private fun AgentsPage() {
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Text("КОМАНДА ПРОЕКТА", color = Muted, fontSize = 11.sp, letterSpacing = 1.5.sp)
        Spacer(Modifier.height(12.dp))
        Text("Агенты", color = Paper, fontSize = 25.sp, fontWeight = FontWeight.SemiBold)
        Text("Каждому проекту будет назначаться собственная команда.", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(20.dp))
        AgentRow("Boss", "Координация задач и распределение работы", "Coordinator")
        AgentRow("Designer", "Архитектура интерфейсов и UX", "Design")
        AgentRow("Coder", "Реализация функций и рефакторинг", "Development")
        AgentRow("Tester", "Проверки, тесты и поиск ошибок", "Quality")
        Spacer(Modifier.height(12.dp))
        Text("Настройка ролей, внешности, характера, моделей и прав будет вынесена в редактор команды.", color = Muted, fontSize = 12.sp)
    }
}

@Composable
private fun AgentRow(name: String, description: String, role: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).background(Color(0xFF28352B), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Text(name.take(1), color = Green, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, color = Paper, fontWeight = FontWeight.SemiBold)
            Text(description, color = Muted, fontSize = 11.sp)
        }
        Text(role, color = Green, fontSize = 10.sp)
    }
    HorizontalDivider(color = Color(0xFF29312B))
}

@Composable
private fun ChatPage(
    prompt: String, onPrompt: (String) -> Unit, answer: String, busy: Boolean,
    provider: String, model: String, onSend: () -> Unit
) {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val bringIntoView = androidx.compose.foundation.relocation.rememberBringIntoViewRequester()
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text("AI SESSION", color = Muted, fontSize = 10.sp, letterSpacing = 1.7.sp)
        Spacer(Modifier.height(5.dp))
        Text("Assistant", color = Paper, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
        Text("Прямое подключение к выбранной модели", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth().background(GlassBlue, RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(7.dp).background(if (busy) Green else Color(0xFF54718F), CircleShape))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(provider, color = Paper, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Text(model.ifBlank { "Модель не выбрана" }, color = Muted, fontSize = 10.sp, maxLines = 1)
            }
            Text(if (busy) "ГЕНЕРАЦИЯ" else "ГОТОВ", color = Green, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(10.dp))
        Column(
            Modifier.weight(1f).fillMaxWidth()
                .background(Color(0xB30D1624), RoundedCornerShape(12.dp))
                .padding(15.dp)
        ) {
            Text("VIXHUB AI", color = Green, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(9.dp))
            if (answer.isBlank() && busy) {
                Text("Модель формирует ответ…", color = Muted, fontSize = 13.sp)
            } else {
                androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    item { Text(answer.ifBlank { "Напиши сообщение, чтобы начать диалог." }, color = Paper, fontSize = 14.sp, lineHeight = 21.sp) }
                }
            }
            if (busy) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = Green, trackColor = GlassLine)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth().background(Color(0xFF101C2C), RoundedCornerShape(12.dp))
                .padding(start = 10.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = prompt, onValueChange = onPrompt,
                modifier = Modifier.weight(1f).bringIntoViewRequester(bringIntoView),
                placeholder = { Text("Сообщение для модели…") },
                maxLines = 5,
                shape = RoundedCornerShape(9.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Green, unfocusedBorderColor = Color.Transparent,
                    focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent
                )
            )
            IconButton(
                onClick = {
                    haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    onSend()
                },
                enabled = !busy && prompt.isNotBlank()
            ) {
                Icon(Icons.Default.Send, null, tint = if (!busy && prompt.isNotBlank()) Green else Muted)
            }
        }
        androidx.compose.ui.platform.LocalSoftwareKeyboardController.current?.let { keyboard ->
            androidx.compose.foundation.text.BasicTextField
        }
    }
}

@Composable
private fun SettingsPage(provider: String, onProvider: (String) -> Unit, model: String, onModel: (String) -> Unit,
                         endpoint: String, onEndpoint: (String) -> Unit, apiKey: String, onApiKey: (String) -> Unit,
                         onSaveKey: () -> Unit, savedApiKey: String) {
    var discoveredModels by remember(provider, endpoint) { mutableStateOf(emptyList<String>()) }
    var modelListBusy by remember { mutableStateOf(false) }
    var modelListStatus by remember { mutableStateOf("") }
    var modelMenuExpanded by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Text("CONFIGURATION", color = Muted, fontSize = 11.sp, letterSpacing = 1.5.sp)
        Spacer(Modifier.height(10.dp))
        Text("Провайдеры моделей", color = Paper, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text("Можно выбрать любой OpenAI-совместимый endpoint или настроить провайдера отдельно.", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(18.dp))
        Text("Провайдер", color = Muted, fontSize = 12.sp)
        var expanded by remember { mutableStateOf(false) }
        Box {
            OutlinedButton(onClick = { expanded = true }) { Text(provider); Icon(Icons.Default.ArrowDropDown, null) }
            DropdownMenu(expanded, { expanded = false }) {
                listOf("OpenAI", "Anthropic", "Google Gemini", "DeepSeek", "OpenRouter", "Ollama", "OpenAI-compatible").forEach {
                    DropdownMenuItem(text = { Text(it) }, onClick = { onProvider(it); expanded = false })
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(endpoint, onEndpoint, Modifier.fillMaxWidth(), label = { Text("API base URL") }, singleLine = true)
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(model, onModel, Modifier.fillMaxWidth(), label = { Text("Model ID") }, singleLine = true)
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = {
                modelListBusy = true
                modelListStatus = "Запрашиваю список моделей…"
                scope.launch {
                    runCatching { AiGateway.listModels(provider, endpoint, apiKey.ifBlank { savedApiKey }) }
                        .onSuccess {
                            discoveredModels = it
                            modelListStatus = if (it.isEmpty()) "Провайдер не вернул доступных моделей."
                                else "Найдено моделей: ${it.size}"
                        }
                        .onFailure {
                            modelListStatus = "Не удалось получить модели: " + (it.message ?: "ошибка")
                            discoveredModels = emptyList()
                        }
                    modelListBusy = false
                }
            }, enabled = !modelListBusy) {
                Text(if (modelListBusy) "Загрузка…" else "Загрузить модели")
            }
            if (discoveredModels.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                Box {
                    TextButton(onClick = { modelMenuExpanded = true }) {
                        Text("Список (${discoveredModels.size})")
                        Icon(Icons.Default.ArrowDropDown, null)
                    }
                    DropdownMenu(expanded = modelMenuExpanded, onDismissRequest = { modelMenuExpanded = false }) {
                        discoveredModels.take(60).forEach { modelId ->
                            DropdownMenuItem(
                                text = { Text(modelId, maxLines = 1) },
                                onClick = { onModel(modelId); modelMenuExpanded = false }
                            )
                        }
                    }
                }
            }
        }
        if (modelListStatus.isNotBlank()) {
            Text(modelListStatus, color = if (modelListStatus.startsWith("Не удалось")) Color(0xFFE59B8D) else Muted, fontSize = 11.sp)
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(apiKey, onApiKey, Modifier.fillMaxWidth(), label = { Text("API key") }, singleLine = true)
        Spacer(Modifier.height(8.dp))
        Button(onClick = onSaveKey, enabled = apiKey.isNotBlank()) { Text("Сохранить ключ безопасно") }
        Text("Ключ хранится локально в Android Keystore и не попадает в Git.", color = Muted, fontSize = 11.sp)
    }
}
