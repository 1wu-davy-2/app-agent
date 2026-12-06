package com.mindisle.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindisle.app.ui.screens.ChatScreen
import com.mindisle.app.ui.screens.HomeScreen
import com.mindisle.app.ui.screens.ImportScreen
import com.mindisle.app.ui.screens.MemoryScreen
import com.mindisle.app.ui.screens.ProviderEditScreen
import com.mindisle.app.ui.screens.ProvidersScreen
import com.mindisle.app.ui.screens.RoleEditScreen
import com.mindisle.app.ui.screens.RolesScreen
import com.mindisle.app.ui.screens.SettingsScreen
import com.mindisle.app.ui.screens.SkillEditScreen
import com.mindisle.app.ui.screens.SkillsScreen
import com.mindisle.app.ui.theme.LocalExtendedColors
import com.mindisle.app.vm.AppViewModel

/**
 * 当前页面是否有弹层需要优先消费系统返回键。
 * 由页面写入 owner + consumed，RootScreen 只在无人消费时才 pop 栈。
 */
data class BackConsumed(val owner: String, val consumed: Boolean)

val LocalBackConsumed = compositionLocalOf<MutableState<BackConsumed>> {
    mutableStateOf(BackConsumed("", false))
}

/**
 * 全局 AppViewModel 提供者。
 * 少数深层嵌套的 Composable（如聊天气泡里的生成图片卡片）拿不到 vm 参数，
 * 通过这个 CompositionLocal 取，避免把 vm 一层层往下传。
 */
val LocalAppViewModel = androidx.compose.runtime.compositionLocalOf<AppViewModel> {
    error("LocalAppViewModel 未提供")
}

sealed interface Screen {
    /** 带底部导航的主容器 */
    data object Tabs : Screen
    data class Chat(val convId: String) : Screen
    data object Providers : Screen
    data class ProviderEdit(val providerId: String?) : Screen
    data class RoleEdit(val roleId: String?) : Screen
    data class SkillEdit(val skillId: String?) : Screen
    data object Import : Screen
    /** 记忆管理页（AI 记住的关于你的事） */
    data object Memory : Screen
    /** 每日提醒设置页 */
    data object Reminder : Screen
    /** 生图设置页 */
    data class ImageCreate(val prompt: String = "") : Screen
    /** 单张作品查看页 */
    data class ImageView(val workId: String) : Screen
}

private enum class Tab(val label: String, val on: ImageVector, val off: ImageVector) {
    CHATS("对话", Icons.Rounded.ChatBubble, Icons.Outlined.ChatBubbleOutline),
    ROLES("角色", Icons.Rounded.Person, Icons.Outlined.PersonOutline),
    IMAGES("生成", Icons.Rounded.AutoAwesome, Icons.Rounded.AutoAwesome),
    SKILLS("技能", Icons.Rounded.Bolt, Icons.Rounded.Bolt),
    SETTINGS("设置", Icons.Rounded.Settings, Icons.Outlined.Settings),
}

@Composable
fun RootScreen(vm: AppViewModel) {
    val stack = remember { mutableStateListOf<Screen>(Screen.Tabs) }
    val current = stack.last()
    val toast by vm.toast.collectAsStateWithLifecycle()
    val errorToast by vm.errorToast.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    // 记住哪些消息属于错误，用于给 Snackbar 上红色
    val errorMessages = remember { mutableStateListOf<String>() }
    val backConsumed = remember { mutableStateOf(BackConsumed("", false)) }
    // Tab 状态放在 RootScreen（不会被 AnimatedContent 销毁），
    // 否则从任意 Tab 进入详情页再返回，Tab 会丢失并重置为「对话」
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }

    fun push(s: Screen) {
        backConsumed.value = BackConsumed("", false)
        stack.add(s)
    }
    fun pop() {
        backConsumed.value = BackConsumed("", false)
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    // 系统返回键：先让页面内弹层消费；无人消费且栈深 > 1 时逐层回退
    BackHandler(enabled = stack.size > 1 && !backConsumed.value.consumed) { pop() }

    LaunchedEffect(toast) {
        toast?.let {
            snackbar.showSnackbar(it)
            vm.clearToast()
        }
    }

    LaunchedEffect(errorToast) {
        errorToast?.let { msg ->
            errorMessages.add(msg)
            snackbar.showSnackbar(msg)
            vm.clearError()
            errorMessages.remove(msg)
        }
    }

    // 生图完成：弹一条可点击的提示，点了直接进作品查看
    val imageFinished by vm.imageFinished.collectAsStateWithLifecycle()

    // 发现新版本时弹窗：启动时静默检查，只有真有新版才出现
    val updateRelease by vm.updateAvailable.collectAsStateWithLifecycle()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    updateRelease?.let { rel ->
        com.mindisle.app.ui.components.UpdateDialog(
            release = rel,
            currentVersion = com.mindisle.app.BuildConfig.VERSION_NAME,
            onDownload = {
                com.mindisle.app.data.update.openInBrowser(ctx, rel.downloadUrl)
                vm.dismissUpdate()
            },
            onDismiss = { vm.dismissUpdate() },
        )
    }
    LaunchedEffect(imageFinished) {
        val ev = imageFinished ?: return@LaunchedEffect
        if (ev.isError) {
            errorMessages.add(ev.error)
            snackbar.showSnackbar(ev.error)
            errorMessages.remove(ev.error)
        } else {
            val res = snackbar.showSnackbar(
                message = "图片生成完成",
                actionLabel = "查看",
                withDismissAction = true,
                duration = androidx.compose.material3.SnackbarDuration.Long,
            )
            if (res == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                push(Screen.ImageView(ev.workId))
            }
        }
        vm.consumeImageFinished()
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
      CompositionLocalProvider(
          LocalBackConsumed provides backConsumed,
          LocalAppViewModel provides vm,
      ) {
        AnimatedContent(
            targetState = current,
            transitionSpec = {
                val forward = stack.size > 1
                (slideInHorizontally(tween(260)) { if (forward) it / 5 else -it / 5 } + fadeIn(tween(220)))
                    .togetherWith(
                        slideOutHorizontally(tween(260)) { if (forward) -it / 6 else it / 6 } + fadeOut(tween(160))
                    )
            },
            label = "nav",
        ) { screen ->
            when (screen) {
                is Screen.Tabs -> TabsScreen(
                    vm = vm,
                    tabIndex = tabIndex,
                    onTabChange = { tabIndex = it },
                    onOpenChat = { push(Screen.Chat(it)) },
                    onOpenProviders = { push(Screen.Providers) },
                    onOpenImport = { push(Screen.Import) },
                    onOpenMemory = { push(Screen.Memory) },
                    onOpenReminder = { push(Screen.Reminder) },
                    onEditRole = { push(Screen.RoleEdit(it)) },
                    onEditSkill = { push(Screen.SkillEdit(it)) },
                    onOpenImageCreate = { push(Screen.ImageCreate()) },
                    onOpenImageWork = { push(Screen.ImageView(it)) },
                    onOpenImageApiKey = { push(Screen.ImageCreate("__apikey__")) },
                )
                is Screen.Chat -> ChatScreen(
                    vm = vm,
                    convId = screen.convId,
                    onBack = { pop() },
                    onOpenSettings = { push(Screen.Providers) },
                    // 分叉后要跳到新会话：把新会话压栈，返回键能退回父会话，
                    // 用户对比两条线时不用重新从列表找
                    onOpenChat = { push(Screen.Chat(it)) },
                )
                is Screen.Providers -> ProvidersScreen(
                    vm = vm,
                    onBack = { pop() },
                    onEdit = { push(Screen.ProviderEdit(it)) },
                )
                is Screen.ProviderEdit -> ProviderEditScreen(
                    vm = vm,
                    providerId = screen.providerId,
                    onBack = { pop() },
                )
                is Screen.RoleEdit -> RoleEditScreen(
                    vm = vm,
                    roleId = screen.roleId,
                    onBack = { pop() },
                )
                is Screen.SkillEdit -> SkillEditScreen(
                    vm = vm,
                    skillId = screen.skillId,
                    onBack = { pop() },
                )
                is Screen.Import -> ImportScreen(
                    vm = vm,
                    onBack = { pop() },
                    // 回到导入前的来源页，再进入新对话：返回键可逐级回到上一级，不清空栈
                    onImported = { cid ->
                        pop()
                        push(Screen.Chat(cid))
                    },
                )
                is Screen.Memory -> MemoryScreen(
                    vm = vm,
                    onBack = { pop() },
                )
                is Screen.Reminder -> com.mindisle.app.ui.screens.ReminderSettingsScreen(
                    vm = vm,
                    onBack = { pop() },
                )
                is Screen.ImageCreate -> {
                    val settings = vm.root.collectAsStateWithLifecycle().value.settings
                    // 用 "__apikey__" 这个特殊 prompt 标记「打开 Key 设置」
                    if (screen.prompt == "__apikey__") {
                        com.mindisle.app.ui.screens.ImageApiKeyScreen(
                            vm = vm,
                            onBack = { pop() },
                        )
                    } else {
                        com.mindisle.app.ui.screens.ImageCreateScreen(
                            initialPrompt = screen.prompt,
                            initialGif = settings.imageLastGif,
                            initialSize = settings.imageLastSize,
                            initialFrameMs = settings.imageLastFrameMs,
                            onBack = { pop() },
                            onSubmit = { req ->
                                vm.submitImageTask(req)
                                // 提交后立刻回作品列表，让用户能继续或等待
                                pop()
                            },
                        )
                    }
                }
                is Screen.ImageView -> com.mindisle.app.ui.screens.ImageViewScreen(
                    vm = vm,
                    workId = screen.workId,
                    onBack = { pop() },
                    onReEdit = { prompt ->
                        pop()
                        push(Screen.ImageCreate(prompt))
                    },
                )
            }
        }
      }

        // 新人引导：全屏覆盖，看完或跳过才消失
        val onboarding by vm.showOnboarding.collectAsStateWithLifecycle()
        if (onboarding) {
            com.mindisle.app.ui.screens.OnboardingScreen(
                onFinish = { vm.finishOnboarding() },
            )
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = if (current is Screen.Tabs) 108.dp else 40.dp, start = 16.dp, end = 16.dp),
        ) { data ->
            // 错误横幅用红色，普通提示保持中性色，让"功能不可用"一眼可见
            val isError = data.visuals.message in errorMessages
            Snackbar(
                snackbarData = data,
                containerColor = if (isError) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = if (isError) MaterialTheme.colorScheme.onError
                else MaterialTheme.colorScheme.onSurface,
                actionColor = if (isError) MaterialTheme.colorScheme.onError
                else MaterialTheme.colorScheme.primary,
                shape = MaterialTheme.shapes.medium,
            )
        }

        // 打赏提醒：每天最多一次，频率由随机阈值控制
        val showReward by vm.showReward.collectAsStateWithLifecycle()
        if (showReward) {
            com.mindisle.app.ui.components.RewardDialog(
                onDismiss = { vm.dismissReward() },
                onSaved = {
                    vm.markRewardShown()
                    vm.showToast("已保存到相册，用微信扫一扫 → 相册即可")
                },
                onSaveFailed = {
                    vm.showError("保存失败，请检查相册权限")
                },
            )
        }
    }
}

// ------------------------------------------------------------------ Tab 容器

@Composable
private fun TabsScreen(
    vm: AppViewModel,
    tabIndex: Int,
    onTabChange: (Int) -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenProviders: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenReminder: () -> Unit,
    onEditRole: (String?) -> Unit,
    onEditSkill: (String?) -> Unit,
    onOpenImageCreate: () -> Unit,
    onOpenImageWork: (String) -> Unit,
    onOpenImageApiKey: () -> Unit,
) {
    val tab = Tab.entries[tabIndex]

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            when (tab) {
                Tab.CHATS -> HomeScreen(
                    vm = vm,
                    onOpenChat = onOpenChat,
                    onOpenSettings = onOpenProviders,
                )
                Tab.ROLES -> RolesScreen(
                    vm = vm,
                    onBack = null,
                    onEdit = onEditRole,
                )
                Tab.IMAGES -> com.mindisle.app.ui.screens.ImageGalleryScreen(
                    vm = vm,
                    onCreate = onOpenImageCreate,
                    onOpenWork = onOpenImageWork,
                    onOpenApiKey = onOpenImageApiKey,
                )
                Tab.SKILLS -> SkillsScreen(
                    vm = vm,
                    onBack = null,
                    onEdit = onEditSkill,
                )
                Tab.SETTINGS -> SettingsScreen(
                    vm = vm,
                    onBack = null,
                    onOpenProviders = onOpenProviders,
                    onOpenRoles = { onTabChange(Tab.ROLES.ordinal) },
                    onOpenSkills = { onTabChange(Tab.SKILLS.ordinal) },
                    onOpenImport = onOpenImport,
                    onOpenMemory = onOpenMemory,
                    onOpenReminder = onOpenReminder,
                )
            }
        }
        BottomBar(
            selected = tabIndex,
            onSelect = onTabChange,
        )
    }
}

// ------------------------------------------------------------------ 底栏

@Composable
fun BottomBar(selected: Int, onSelect: (Int) -> Unit) {
    val ext = LocalExtendedColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
    ) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(ext.hairline))
        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(58.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Tab.entries.forEachIndexed { idx, t ->
                val on = idx == selected
                val tint = if (on) MaterialTheme.colorScheme.primary else ext.muted
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onSelect(idx) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = 46.dp, height = 26.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(
                                if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                else androidx.compose.ui.graphics.Color.Transparent
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (on) t.on else t.off,
                            contentDescription = t.label,
                            tint = tint,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        t.label,
                        fontSize = 10.sp,
                        color = tint,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}
