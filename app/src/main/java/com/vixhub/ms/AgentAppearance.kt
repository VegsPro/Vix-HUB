package com.vixhub.ms

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class AgentAvatarOption(val id: String, val icon: ImageVector, val label: String)

private val avatarOptions = listOf(
    AgentAvatarOption("hub", Icons.Filled.Hub, "Координатор"),
    AgentAvatarOption("palette", Icons.Filled.Palette, "Дизайн"),
    AgentAvatarOption("code", Icons.Filled.Code, "Код"),
    AgentAvatarOption("bug", Icons.Filled.BugReport, "Тесты"),
    AgentAvatarOption("terminal", Icons.Filled.Terminal, "Терминал"),
    AgentAvatarOption("shield", Icons.Filled.Security, "Защита"),
    AgentAvatarOption("idea", Icons.Filled.Lightbulb, "Идеи"),
    AgentAvatarOption("storage", Icons.Filled.Storage, "Данные"),
    AgentAvatarOption("search", Icons.Filled.Search, "Поиск"),
    AgentAvatarOption("rocket", Icons.Filled.RocketLaunch, "Запуск"),
    AgentAvatarOption("chat", Icons.Filled.Forum, "Диалог"),
    AgentAvatarOption("brain", Icons.Filled.Psychology, "Анализ"),
    AgentAvatarOption("memory", Icons.Filled.Memory, "Память"),
    AgentAvatarOption("settings", Icons.Filled.Settings, "Настройки"),
    AgentAvatarOption("spark", Icons.Filled.AutoAwesome, "Универсальный")
)

private fun avatarIcon(id: String): ImageVector =
    avatarOptions.firstOrNull { it.id == id }?.icon ?: Icons.Filled.AutoAwesome

private fun avatarAccent(id: String): Color = when (id) {
    "cyan" -> Color(0xFF72C8E6)
    "teal" -> Color(0xFF65BBAF)
    "steel" -> Color(0xFF9BAFC8)
    else -> Color(0xFF78AFFF)
}

@Composable
internal fun AgentAvatar(profile: AgentProfile, size: Dp) {
    val accent = avatarAccent(profile.accentId)
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size / 3))
            .background(accent.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = avatarIcon(profile.avatarId),
            contentDescription = profile.name,
            tint = accent,
            modifier = Modifier.size(size * 0.56f)
        )
    }
}

@Composable
internal fun AgentAppearanceDialog(
    profile: AgentProfile,
    onDismiss: () -> Unit,
    onSave: (avatarId: String, accentId: String) -> Unit
) {
    var avatarId by remember(profile.id) { mutableStateOf(profile.avatarId) }
    var accentId by remember(profile.id) { mutableStateOf(profile.accentId) }
    val accent = avatarAccent(accentId)
    val colors = listOf("blue", "cyan", "teal", "steel")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Внешность · ${profile.name}") },
        text = {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AgentAvatar(profile.copy(avatarId = avatarId, accentId = accentId), 48.dp)
                    Spacer(Modifier.size(12.dp))
                    Column {
                        Text(profile.name, color = Color(0xFFE9EEF5))
                        Text("Предпросмотр персонажа", color = Color(0xFF98A4B3), fontSize = 11.sp)
                    }
                }
                Text("ЗНАЧОК", color = Color(0xFF98A4B3), fontSize = 10.sp)
                avatarOptions.chunked(5).forEach { rowOptions ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        rowOptions.forEach { option ->
                            val selected = avatarId == option.id
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                IconButton(onClick = { avatarId = option.id }) {
                                    Box(
                                        Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))
                                            .background(
                                                if (selected) accent.copy(alpha = 0.22f)
                                                else Color(0xFF202A36)
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            option.icon,
                                            contentDescription = option.label,
                                            tint = if (selected) accent else Color(0xFF9BA8B8),
                                            modifier = Modifier.size(21.dp)
                                        )
                                    }
                                }
                                Text(option.label, color = Color(0xFF98A4B3), fontSize = 8.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text("ЦВЕТ", color = Color(0xFF98A4B3), fontSize = 10.sp)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    colors.forEach { colorId ->
                        val color = avatarAccent(colorId)
                        Box(
                            Modifier.size(30.dp).clip(CircleShape)
                                .background(color)
                                .clickable { accentId = colorId },
                            contentAlignment = Alignment.Center
                        ) {
                            if (accentId == colorId) {
                                Icon(
                                    Icons.Filled.AutoAwesome,
                                    contentDescription = "Выбран",
                                    tint = Color(0xFF101722),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(avatarId, accentId) }) { Text("Сохранить") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
}
