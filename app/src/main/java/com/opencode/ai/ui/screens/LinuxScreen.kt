package com.opencode.ai.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opencode.ai.viewmodel.ChatViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Встроенный Linux (Alpine): установка, проверка и ручной запуск команды. Агент пользуется им сам. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LinuxScreen(viewModel: ChatViewModel, onBack: () -> Unit) {
    val linux = viewModel.linux
    val scope = rememberCoroutineScope()
    var installed by remember { mutableStateOf(linux.installed) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var command by remember { mutableStateOf("uname -a && cat /etc/os-release | head -2") }
    var output by remember { mutableStateOf("") }
    var sizeMb by remember { mutableStateOf(if (linux.installed) linux.sizeMb() else 0L) }
    var agyInstalled by remember { mutableStateOf(linux.antigravityInstalled) }
    var agyLog by remember { mutableStateOf("") }
    var agyBusy by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Linux", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    FilledTonalIconButton(onClick = onBack, modifier = Modifier.padding(start = 8.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                "Настоящий Linux (Ubuntu) внутри приложения, без root. ИИ запускает в нём программы, " +
                    "ставит пакеты через apt (python3, nodejs, gcc, git…) и работает с файлами текущего чата.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        when {
                            !linux.available -> "Недоступно в этой сборке"
                            installed -> "Установлен · ${sizeMb} МБ"
                            else -> "Не установлен"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (!linux.available) {
                        Text(
                            "В APK нет proot. Собери проект через GitHub Actions (шаг Add Linux runtime) или запусти engine/build-linux.sh.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (status.isNotBlank()) {
                        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            if (linux.available && !installed) {
                Button(
                    onClick = {
                        busy = true
                        status = "Начинаю…"
                        scope.launch {
                            runCatching { linux.install { step -> status = step } }
                                .onSuccess {
                                    installed = linux.installed
                                    sizeMb = linux.sizeMb()
                                    output = it
                                    status = "Готово. Теперь ИИ может запускать программы в Linux."
                                }
                                .onFailure { status = "Ошибка: ${it.message ?: "не удалось установить"}" }
                            busy = false
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (busy) CircularProgressIndicator(modifier = Modifier.height(18.dp), strokeWidth = 2.dp)
                    else Text("Установить Linux (Ubuntu, ~30 МБ)")
                }
            }

            if (installed) {
                OutlinedTextField(
                    value = command,
                    onValueChange = { command = it },
                    label = { Text("Команда") },
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
                )
                Button(
                    onClick = {
                        busy = true
                        output = "Выполняю…"
                        scope.launch {
                            output = withContext(Dispatchers.IO) {
                                runCatching { linux.run(command, 120) }.getOrElse { "Ошибка: ${it.message}" }
                            }.ifBlank { "(пустой вывод)" }
                            busy = false
                        }
                    },
                    enabled = !busy && command.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Выполнить") }

                if (output.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SelectionContainer {
                            Text(
                                output,
                                modifier = Modifier.padding(14.dp),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Google Antigravity CLI", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (agyInstalled) "Установлен. Если ещё не входил в Google, нажми «Войти в Google» и вернись в приложение."
                            else "Официальный агент Google (agy). Ставится командой из документации Google, дальше ИИ сможет отдавать ему задачи.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (!agyInstalled) {
                            Button(
                                onClick = {
                                    agyBusy = true
                                    agyLog = "Ставлю curl и Antigravity CLI…\n"
                                    scope.launch {
                                        runCatching {
                                            linux.installAntigravity { line ->
                                                agyLog = (agyLog + line + "\n").takeLast(3000)
                                            }
                                        }.onSuccess { ok ->
                                            agyInstalled = linux.antigravityInstalled
                                            agyLog += if (ok) "\nГотово: agy установлен." else "\nНе получилось. Смотри вывод выше."
                                        }.onFailure { agyLog += "\nОшибка: ${it.message}" }
                                        sizeMb = linux.sizeMb()
                                        agyBusy = false
                                    }
                                },
                                enabled = !agyBusy && !busy,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(if (agyBusy) "Устанавливаю…" else "Установить Antigravity CLI") }
                        } else {
                            Button(
                                onClick = {
                                    agyBusy = true
                                    agyLog = "Запускаю agy, жду ссылку входа…\n"
                                    scope.launch {
                                        runCatching {
                                            linux.signInAntigravity { line ->
                                                agyLog = (agyLog + line + "\n").takeLast(3000)
                                            }
                                        }.onFailure { agyLog += "\nОшибка: ${it.message}" }
                                        agyBusy = false
                                    }
                                },
                                enabled = !agyBusy,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(if (agyBusy) "Жду входа…" else "Войти в Google / проверить") }
                        }
                        if (agyLog.isNotBlank()) {
                            SelectionContainer {
                                Text(
                                    agyLog,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                                )
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = {
                        scope.launch {
                            busy = true
                            linux.uninstall()
                            installed = linux.installed
                            agyInstalled = linux.antigravityInstalled
                            output = ""
                            status = "Linux удалён."
                            busy = false
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Удалить Linux") }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
