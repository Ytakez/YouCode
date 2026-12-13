package com.opencode.ai.auth

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opencode.ai.ui.components.YouCodeCipherHeader
import com.opencode.ai.ui.components.YouCodeCipherHeaderHeight
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

private const val LOGIN_TIMEOUT_MS = 5 * 60 * 1000L

private val ScreenBg = Color(0xFF0A0A0B)
private val SoftWhite = Color(0xFFF5F5F7)
private val Muted = Color(0xFF9A9AA0)
@Composable
fun AuthScreen(onAuthenticated: (AuthSession) -> Unit, auth: AuthManager) {
    var busy by remember { mutableStateOf(false) }
    var waiting by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var loginJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ScreenBg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // «Дешифровка» названия из быстро меняющихся цифр и символов + приглушённый фон
        YouCodeCipherHeader(
            modifier = Modifier.align(Alignment.TopCenter),
            active = waiting || busy,
            contentColor = SoftWhite
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Место под заголовок: сам заголовок рисует YouCodeCipherHeader (фиксированная высота)
            Spacer(Modifier.height(YouCodeCipherHeaderHeight))

            Spacer(Modifier.height(12.dp))

            Text(
                "Несколько ИИ-чатов на одном устройстве.\nВход через Telegram — быстро и без пароля.",
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = 15.sp,
                    lineHeight = 22.sp
                ),
                color = Muted,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.weight(1f, fill = true))
            Spacer(Modifier.height(24.dp))

            AnimatedContent(
                targetState = when {
                    message != null -> "error"
                    waiting -> "waiting"
                    else -> "idle"
                },
                transitionSpec = {
                    (fadeIn(tween(220)) + slideInVertically { it / 4 }) togetherWith fadeOut(tween(160))
                },
                label = "auth_status"
            ) { state ->
                when (state) {
                    "waiting" -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 18.dp)
                        ) {
                            WaitingDots()
                            Spacer(Modifier.height(14.dp))
                            Text(
                                "Откройте Telegram и подтвердите вход в боте.\nПотом вернитесь сюда — вход завершится сам.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Muted,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                    "error" -> {
                        Text(
                            message.orEmpty(),
                            color = Color(0xFFFF8A80),
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 18.dp)
                        )
                    }
                    else -> Spacer(Modifier.height(8.dp))
                }
            }

            Button(
                onClick = {
                    message = null
                    busy = true
                    loginJob = scope.launch {
                        try {
                            val login = auth.startTelegramLogin()
                            waiting = true
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(login.url))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                            val deadline = System.currentTimeMillis() + LOGIN_TIMEOUT_MS
                            var session: AuthSession? = null
                            var serverErrors = 0
                            while (session == null && System.currentTimeMillis() < deadline) {
                                delay(2000)
                                try {
                                    session = auth.pollTelegramLogin(login.token)
                                    serverErrors = 0
                                } catch (e: AuthHttpException) {
                                    // Временный сбой сервера (холодный старт функции и т.п.): запрос на сервере
                                    // сохраняется, поэтому пробуем ещё. Подряд 5 ошибок — показываем её.
                                    if (e.code in 500..599 && ++serverErrors < 5) continue
                                    throw e
                                }
                            }
                            if (session != null) onAuthenticated(session)
                            else message = "Время ожидания вышло. Попробуйте ещё раз."
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            message = e.message ?: "Не удалось выполнить запрос"
                        } finally {
                            busy = false
                            waiting = false
                        }
                    }
                },
                enabled = !busy,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = androidx.compose.ui.graphics.lerp(
                        SoftWhite, MaterialTheme.colorScheme.primaryContainer, 0.5f
                    ),
                    contentColor = ScreenBg,
                    disabledContainerColor = SoftWhite.copy(alpha = 0.55f),
                    disabledContentColor = ScreenBg.copy(alpha = 0.7f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
            ) {
                if (busy && !waiting) {
                    CircularProgressIndicator(
                        Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                        color = ScreenBg
                    )
                } else {
                    Text(
                        if (waiting) "Ожидаем подтверждение…" else "Войти через Telegram",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Medium,
                            fontSize = 16.sp
                        )
                    )
                }
            }

            AnimatedVisibility(visible = busy) {
                TextButton(
                    onClick = {
                        loginJob?.cancel()
                        busy = false
                        waiting = false
                    },
                    modifier = Modifier.padding(top = 4.dp)
                ) {
                    Text("Отмена", color = Muted)
                }
            }

            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun WaitingDots() {
    val transition = rememberInfiniteTransition(label = "dots")
    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        repeat(3) { i ->
            val alpha by transition.animateFloat(
                initialValue = 0.2f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(480, delayMillis = i * 150, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "dot$i"
            )
            Canvas(Modifier.size(7.dp)) {
                drawCircle(SoftWhite.copy(alpha = alpha))
            }
        }
    }
}
