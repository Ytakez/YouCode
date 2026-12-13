package com.opencode.ai.ui.screens

import androidx.compose.material3.MaterialTheme

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.coroutines.cancellation.CancellationException
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.opencode.ai.profile.ProfileScreen
import com.opencode.ai.profile.ProfileStore
import com.opencode.ai.ui.components.AppDrawer
import com.opencode.ai.ui.components.QuestionDialog
import com.opencode.ai.viewmodel.ChatViewModel
import kotlinx.coroutines.launch

enum class Screen {
    CHAT, PROVIDERS, SKILLS_MCP, LINUX, SETTINGS, PROFILE
}

@Composable
fun MainScreen(viewModel: ChatViewModel, profile: ProfileStore? = null, onSignOut: (() -> Unit)? = null) {
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var currentScreen by remember { mutableStateOf(Screen.CHAT) }
    var showModelPicker by remember { mutableStateOf(false) }
    var showSignOutDialog by remember { mutableStateOf(false) }

    // Predictive back (Android 14+): экран уменьшается и скругляется под жестом «назад».
    var backProgress by remember { mutableFloatStateOf(0f) }
    val animatedBack by animateFloatAsState(
        targetValue = backProgress,
        animationSpec = androidx.compose.animation.core.spring(stiffness = Spring.StiffnessMedium),
        label = "predictive_back"
    )
    PredictiveBackHandler(enabled = showModelPicker || currentScreen != Screen.CHAT) { progress ->
        try {
            progress.collect { event -> backProgress = event.progress }
            if (showModelPicker) showModelPicker = false else currentScreen = Screen.CHAT
            backProgress = 0f
        } catch (e: CancellationException) {
            backProgress = 0f
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            AppDrawer(
                profileName = profile?.profile?.displayName.orEmpty(),
                profileSubtitle = profile?.profile?.username
                    ?.takeIf { it.isNotBlank() && !Regex("^tg\\d+$").matches(it) }?.let { "@$it" } ?: "AI workspace",
                avatarUrl = profile?.profile?.avatarUrl.orEmpty(),
                onProfileClick = profile?.let {
                    {
                        scope.launch { drawerState.close() }
                        currentScreen = Screen.PROFILE
                    }
                },
                sessions = viewModel.sessions,
                onNewChat = {
                    viewModel.newChat()
                    scope.launch { drawerState.close() }
                    currentScreen = Screen.CHAT
                },
                onSessionClick = { session ->
                    viewModel.loadSession(session)
                    scope.launch { drawerState.close() }
                    currentScreen = Screen.CHAT
                },
                onProvidersClick = {
                    scope.launch { drawerState.close() }
                    currentScreen = Screen.PROVIDERS
                },
                onSettingsClick = {
                    scope.launch { drawerState.close() }
                    currentScreen = Screen.SETTINGS
                },
                onModelsClick = {
                    scope.launch { drawerState.close() }
                    viewModel.refreshOpenCodeModels()
                    showModelPicker = true
                },
                onSkillsClick = {
                    scope.launch { drawerState.close() }
                    currentScreen = Screen.SKILLS_MCP
                },
                onLinuxClick = {
                    scope.launch { drawerState.close() }
                    currentScreen = Screen.LINUX
                },
                onSignOut = onSignOut?.let {
                    {
                        scope.launch { drawerState.close() }
                        showSignOutDialog = true
                    }
                }
            )
        },
        gesturesEnabled = true
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val scale = 1f - 0.09f * animatedBack
                    scaleX = scale
                    scaleY = scale
                    shape = RoundedCornerShape((36f * animatedBack).dp)
                    clip = animatedBack > 0.001f
                }
                .background(MaterialTheme.colorScheme.background)
        ) {
            AnimatedContent(
                targetState = currentScreen,
                transitionSpec = {
                    // К чату — слева, от чата — справа: ощущение «shared axis».
                    val dir = if (targetState == Screen.CHAT) -1 else 1
                    (slideInHorizontally(
                        animationSpec = spring(dampingRatio = 0.84f, stiffness = 380f)
                    ) { dir * it / 5 } +
                        fadeIn(spring(stiffness = 520f)) +
                        scaleIn(spring(dampingRatio = 0.84f, stiffness = 380f), initialScale = 0.93f)) togetherWith
                        (slideOutHorizontally(
                            animationSpec = spring(dampingRatio = 0.9f, stiffness = 480f)
                        ) { -dir * it / 9 } +
                            fadeOut(spring(stiffness = 700f)) +
                            scaleOut(spring(stiffness = 500f), targetScale = 0.96f)) using SizeTransform(clip = false)
                },
                label = "screen_transition"
            ) { screen ->
                when (screen) {
                    Screen.CHAT -> ChatScreen(
                        viewModel = viewModel,
                        onMenuClick = { scope.launch { drawerState.open() } },
                        onModelClick = { viewModel.refreshOpenCodeModels(); showModelPicker = true }
                    )
                    Screen.PROVIDERS -> ProvidersScreen(
                        onBack = { currentScreen = Screen.CHAT },
                        onSettingsClick = { currentScreen = Screen.SETTINGS },
                        viewModel = viewModel
                    )
                    Screen.SKILLS_MCP -> SkillsMcpScreen(onBack = { currentScreen = Screen.CHAT })
                    Screen.LINUX -> LinuxScreen(viewModel = viewModel, onBack = { currentScreen = Screen.CHAT })
                    Screen.SETTINGS -> SettingsScreen(onBack = { currentScreen = Screen.CHAT }, viewModel = viewModel, onSignOut = onSignOut)
                    Screen.PROFILE -> if (profile != null) ProfileScreen(store = profile, onBack = { currentScreen = Screen.CHAT })
                }
            }

            AnimatedVisibility(
                visible = showModelPicker,
                enter = fadeIn() + scaleIn(
                    spring(dampingRatio = 0.8f, stiffness = 360f), initialScale = 0.92f
                ) + slideInHorizontally(
                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f)
                ) { it / 3 },
                exit = fadeOut() + slideOutHorizontally(
                    animationSpec = spring(dampingRatio = 0.9f, stiffness = 480f)
                ) { it / 4 }
            ) {
                ModelPickerScreen(
                    viewModel = viewModel,
                    onBack = { showModelPicker = false },
                    onModelSelected = {
                        viewModel.selectModel(it)
                        showModelPicker = false
                    }
                )
            }

            // Только после входа в аккаунт (MainScreen). На экране Telegram-входа этого нет.
            AnimatedVisibility(
                visible = viewModel.isOpenCodeLoading,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.94f)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(44.dp)
                        )
                        Spacer(Modifier.height(20.dp))
                        Text(
                            viewModel.openCodeLoadingLabel.ifBlank { "Загрузка OpenCode…" },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Подключаю движок и список моделей…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    // Вопрос от ИИ: карточка с вариантами ответа поверх чата
    viewModel.pendingQuestion?.let { form ->
        QuestionDialog(
            form = form,
            submitting = viewModel.questionSubmitting,
            error = viewModel.questionError,
            onSubmit = { viewModel.answerQuestion(it) },
            onSkip = { viewModel.skipQuestion() }
        )
    }

    if (showSignOutDialog) {
        AlertDialog(
            onDismissRequest = { showSignOutDialog = false },
            title = { Text("Выйти из аккаунта?") },
            text = { Text("Чаты и настройки провайдеров на этом устройстве будут удалены.") },
            confirmButton = {
                TextButton(onClick = {
                    showSignOutDialog = false
                    onSignOut?.invoke()
                }) { Text("Выйти") }
            },
            dismissButton = {
                TextButton(onClick = { showSignOutDialog = false }) { Text("Отмена") }
            }
        )
    }
}
