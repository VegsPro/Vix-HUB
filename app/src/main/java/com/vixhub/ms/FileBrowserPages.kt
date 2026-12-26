package com.vixhub.ms

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.launch
import java.io.File
import java.net.URLConnection

private val BrowserPanel = androidx.compose.ui.graphics.Color(0xCC101A2A)
private val BrowserInk = androidx.compose.ui.graphics.Color(0xFF070B12)
private val BrowserBlue = androidx.compose.ui.graphics.Color(0xFF69AFFF)
private val BrowserMuted = androidx.compose.ui.graphics.Color(0xFF91A2B8)
private val BrowserLine = androidx.compose.ui.graphics.Color(0xFF263B56)

@Composable
fun LocalProjectBrowserPage(project: String, store: ProjectFileStore) {
    var directory by remember(project) { mutableStateOf("") }
    var entries by remember(project, directory) { mutableStateOf(runCatching { store.list(project, directory) }.getOrDefault(emptyList())) }
    var openedName by remember { mutableStateOf<String?>(null) }
    var openedBytes by remember { mutableStateOf<ByteArray?>(null) }
    var loading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("ЛОКАЛЬНОЕ ХРАНИЛИЩЕ", color = BrowserMuted, fontSize = 10.sp, letterSpacing = 1.4.sp)
        Text(project, color = MaterialTheme.colorScheme.onBackground, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
        Text(if (directory.isBlank()) "Корень проекта" else directory, color = BrowserMuted, fontSize = 11.sp)
        if (openedName == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (directory.isNotBlank()) TextButton(onClick = {
                    directory = directory.substringBeforeLast('/', "")
                    entries = runCatching { store.list(project, directory) }.getOrDefault(emptyList())
                }) { Text("← Назад") }
                Spacer(Modifier.weight(1f))
                Text("${entries.size} элементов", color = BrowserMuted, fontSize = 10.sp)
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                items(entries, key = { it.relativePath }) { entry ->
                    Row(Modifier.fillMaxWidth().background(BrowserPanel, RoundedCornerShape(8.dp))
                        .clickable {
                            if (entry.directory) {
                                directory = entry.relativePath
                                entries = runCatching { store.list(project, directory) }.getOrDefault(emptyList())
                            } else {
                                loading = true
                                openedName = entry.name
                                scope.launch {
                                    runCatching { store.readBytes(project, entry.relativePath) }
                                        .onSuccess { openedBytes = it; status = "" }
                                        .onFailure { status = it.message ?: "Не удалось открыть файл"; openedName = null }
                                    loading = false
                                }
                            }
                        }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (entry.directory) Icons.Default.Folder else Icons.Default.InsertDriveFile, null,
                            tint = BrowserBlue, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(entry.name, color = MaterialTheme.colorScheme.onBackground, fontSize = 13.sp, maxLines = 1)
                            Text(if (entry.directory) "Папка" else formatBytes(entry.size), color = BrowserMuted, fontSize = 10.sp)
                        }
                        Icon(Icons.Default.ChevronRight, null, tint = BrowserMuted)
                    }
                }
                if (entries.isEmpty()) item { Text("В этой папке пока нет файлов.", color = BrowserMuted, modifier = Modifier.padding(12.dp)) }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { openedName = null; openedBytes = null; status = "" }) { Text("← К списку") }
                Spacer(Modifier.width(8.dp))
                Text(openedName.orEmpty(), color = BrowserBlue, fontSize = 11.sp, maxLines = 1)
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            openedBytes?.let { bytes -> FileContentPreview(openedName.orEmpty(), bytes, status, { status = it }) }
            if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
        }
    }
}

@Composable
fun VixCloudBrowserPage(tokenStore: SecretStore) {
    var token by remember { mutableStateOf(tokenStore.read()) }
    var tokenInput by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf("") }
    var groups by remember { mutableStateOf(emptyList<VixCloudClient.Group>()) }
    var files by remember { mutableStateOf(emptyList<VixCloudClient.RemoteFile>()) }
    var selectedFolder by remember { mutableStateOf("") }
    var folderKey by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }
    var passwordFolder by remember { mutableStateOf<String?>(null) }
    var openedName by remember { mutableStateOf<String?>(null) }
    var openedBytes by remember { mutableStateOf<ByteArray?>(null) }
    var loading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Подключи Vix Cloud, чтобы загрузить список папок.") }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun loadFolder(name: String, key: String) {
        loading = true
        status = "Загружаю содержимое папки…"
        scope.launch {
            runCatching { VixCloudClient.files(baseUrl, token, name, key) }
                .onSuccess {
                    selectedFolder = name
                    folderKey = key
                    files = it
                    status = "Файлов: ${it.size}"
                    passwordFolder = null
                    passwordInput = ""
                }
                .onFailure { status = "Не удалось открыть папку: ${it.message ?: "ошибка доступа"}" }
            loading = false
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("VIX CLOUD", color = BrowserMuted, fontSize = 10.sp, letterSpacing = 1.4.sp)
        Text("Облачные файлы", color = MaterialTheme.colorScheme.onBackground, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(tokenInput, { tokenInput = it }, Modifier.fillMaxWidth(),
            label = { Text("Токен доступа") }, singleLine = true)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = {
                if (tokenInput.isNotBlank()) {
                    token = tokenInput.trim()
                    tokenStore.write(token)
                    tokenInput = ""
                }
                loading = true
                scope.launch {
                    runCatching {
                        baseUrl = VixCloudClient.resolveBaseUrl()
                        val health = VixCloudClient.health(baseUrl)
                        groups = VixCloudClient.groups(baseUrl, token)
                        "Подключено: $health · папок: ${groups.size}"
                    }.onSuccess { status = it }.onFailure { status = "Ошибка подключения: ${it.message}" }
                    loading = false
                }
            }, enabled = !loading) { Text(if (loading) "Подключение…" else "Подключиться") }
            Spacer(Modifier.width(10.dp))
            Text(if (token.isBlank()) "Токен не задан" else "Токен сохранён", color = BrowserMuted, fontSize = 10.sp)
        }
        Text(status, color = if (status.startsWith("Ошибка") || status.startsWith("Не удалось")) MaterialTheme.colorScheme.error else BrowserMuted,
            fontSize = 11.sp, modifier = Modifier.padding(vertical = 7.dp))
        HorizontalDivider(color = BrowserLine)
        if (openedName == null) {
            if (selectedFolder.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { selectedFolder = ""; files = emptyList(); folderKey = "" }) { Text("← Папки") }
                    Text(selectedFolder, color = BrowserBlue, fontSize = 12.sp)
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    items(files, key = { it.name }) { file ->
                        Row(Modifier.fillMaxWidth().background(BrowserPanel, RoundedCornerShape(8.dp))
                            .clickable {
                                loading = true
                                openedName = file.name
                                scope.launch {
                                    runCatching { VixCloudClient.downloadBytes(baseUrl, token, selectedFolder, file.name, folderKey) }
                                        .onSuccess { openedBytes = it; status = "" }
                                        .onFailure { status = "Ошибка загрузки: ${it.message}"; openedName = null }
                                    loading = false
                                }
                            }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.InsertDriveFile, null, tint = BrowserBlue)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(file.name, color = MaterialTheme.colorScheme.onBackground, fontSize = 12.sp, maxLines = 1)
                                Text(file.size?.let(::formatBytes) ?: "Файл", color = BrowserMuted, fontSize = 10.sp)
                            }
                            Icon(Icons.Default.ChevronRight, null, tint = BrowserMuted)
                        }
                    }
                    if (files.isEmpty()) item { Text("Папка пуста.", color = BrowserMuted, modifier = Modifier.padding(12.dp)) }
                }
            } else {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    items(groups, key = { it.name }) { group ->
                        Row(Modifier.fillMaxWidth().background(BrowserPanel, RoundedCornerShape(8.dp))
                            .clickable {
                                if (group.protected) passwordFolder = group.name else loadFolder(group.name, "")
                            }.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (group.protected) Icons.Default.Lock else Icons.Default.Folder, null, tint = BrowserBlue)
                            Spacer(Modifier.width(10.dp))
                            Text(group.name, Modifier.weight(1f), color = MaterialTheme.colorScheme.onBackground, fontSize = 13.sp)
                            if (group.protected) Text("Пароль", color = BrowserMuted, fontSize = 10.sp)
                            Icon(Icons.Default.ChevronRight, null, tint = BrowserMuted)
                        }
                    }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { openedName = null; openedBytes = null; status = "" }) { Text("← К файлам") }
                Text(openedName.orEmpty(), color = BrowserBlue, fontSize = 11.sp, maxLines = 1)
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            openedBytes?.let { FileContentPreview(openedName.orEmpty(), it, status) { status = it } }
        }
    }
    passwordFolder?.let { folder ->
        AlertDialog(
            onDismissRequest = { passwordFolder = null; passwordInput = "" },
            title = { Text("Защищённая папка") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Введите пароль для «$folder». Он будет передан серверу только для доступа к этой папке.")
                    OutlinedTextField(passwordInput, { passwordInput = it }, label = { Text("Пароль папки") },
                        singleLine = true, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                }
            },
            confirmButton = {
                TextButton(onClick = { loadFolder(folder, passwordInput) }, enabled = passwordInput.isNotBlank()) { Text("Открыть") }
            },
            dismissButton = { TextButton(onClick = { passwordFolder = null; passwordInput = "" }) { Text("Отмена") } }
        )
    }
}

@Composable
private fun FileContentPreview(name: String, bytes: ByteArray, status: String, onStatus: (String) -> Unit) {
    val context = LocalContext.current
    val ext = name.substringAfterLast('.', "").lowercase()
    val image = remember(bytes) { if (ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")) BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() else null }
    val textFile = ext in setOf("kt", "kts", "java", "xml", "json", "md", "txt", "yml", "yaml", "toml", "js", "ts", "tsx", "jsx", "css", "html", "py", "sh", "sql", "csv", "gradle", "properties", "log")
    Column(Modifier.fillMaxSize()) {
        when {
            image != null -> Image(image, contentDescription = name, modifier = Modifier.fillMaxWidth().weight(1f),
                contentScale = ContentScale.Fit)
            textFile -> {
                if (bytes.size > 2 * 1024 * 1024) {
                    Text("Текстовый файл слишком большой для предпросмотра (лимит 2 МБ).", color = MaterialTheme.colorScheme.error)
                } else {
                    Text(bytes.toString(Charsets.UTF_8), Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                        .background(BrowserInk, RoundedCornerShape(8.dp)).padding(12.dp),
                        color = MaterialTheme.colorScheme.onBackground, fontSize = 11.sp, lineHeight = 16.sp,
                        fontFamily = FontFamily.Monospace)
                }
            }
            else -> {
                Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Description, null, tint = BrowserBlue, modifier = Modifier.size(42.dp))
                    Text(name, color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.SemiBold)
                    Text("${formatBytes(bytes.size.toLong())} · документ или бинарный файл", color = BrowserMuted, fontSize = 11.sp)
                    Button(onClick = {
                        runCatching {
                            val safeName = name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_")
                            val file = File(context.cacheDir, "preview").apply { mkdirs() }.resolve(safeName)
                            file.writeBytes(bytes)
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                            val mime = URLConnection.guessContentTypeFromName(name) ?: when (ext) {
                                "pdf" -> "application/pdf"
                                "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                                "doc" -> "application/msword"
                                "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                                "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                                else -> "*/*"
                            }
                            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            context.startActivity(Intent.createChooser(intent, "Открыть документ"))
                        }.onFailure { onStatus("Не удалось открыть документ: ${it.message}") }
                    }) { Text("Открыть документ") }
                }
            }
        }
        if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.error, fontSize = 10.sp)
    }
}

private fun formatBytes(size: Long): String = when {
    size >= 1024L * 1024L -> "${"%.1f".format(size / (1024f * 1024f))} МБ"
    size >= 1024L -> "${"%.1f".format(size / 1024f)} КБ"
    else -> "$size Б"
}
