package com.opencode.ai.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opencode.ai.viewmodel.ChatViewModel

/**
 * Вход в Antigravity по ссылке. Показывает живой вывод agy: ссылка входа в Google открывается в браузере сама,
 * а если agy попросит код или адрес возврата, их можно вставить в поле ниже.
 */
@Composable
fun AgyLoginDialog(viewModel: ChatViewModel) {
    if (!viewModel.agyLoginOpen) return
    var input by remember { mutableStateOf("") }
    val scroll = rememberScrollState()
    val log = viewModel.agyLoginLog
    LaunchedEffect(log) { scroll.animateScrollTo(scroll.maxValue) }

    AlertDialog(
        onDismissRequest = { viewModel.closeAgyLogin() },
        title = { Text("Вход в Antigravity") },
        text = {
            Column {
                Text(
                    "Открой ссылку, войди в Google и подтверди доступ. Если agy попросит код или адрес " +
                        "(http://localhost…), вставь его ниже и нажми «Отправить». Когда вход выполнен, закрой окно.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        log.ifBlank { "Запускаю agy…" }.takeLast(1800),
                        modifier = Modifier
                            .padding(10.dp)
                            .heightIn(max = 200.dp)
                            .verticalScroll(scroll),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        singleLine = true,
                        label = { Text("Код или адрес") },
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = { viewModel.sendAgyInput(input); input = "" },
                        enabled = input.isNotBlank()
                    ) { Text("Отправить") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { viewModel.closeAgyLogin() }) { Text("Закрыть") } },
        dismissButton = {
            val url = viewModel.agyLoginUrl
            if (url != null) TextButton(onClick = { viewModel.openExternalUrl(url) }) { Text("Открыть ссылку") }
        }
    )
}
