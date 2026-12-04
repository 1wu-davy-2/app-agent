package com.mindisle.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindisle.app.ui.screens.ChatScreen
import com.mindisle.app.ui.screens.HomeScreen
import com.mindisle.app.ui.screens.ImportScreen
import com.mindisle.app.ui.screens.ProviderEditScreen
import com.mindisle.app.ui.screens.ProvidersScreen
import com.mindisle.app.ui.screens.RoleEditScreen
import com.mindisle.app.ui.screens.RolesScreen
import com.mindisle.app.ui.screens.SettingsScreen
import com.mindisle.app.ui.screens.SkillEditScreen
import com.mindisle.app.ui.screens.SkillsScreen
import com.mindisle.app.vm.AppViewModel

sealed interface Screen {
    data object Home : Screen
    data class Chat(val convId: String) : Screen
    data object Settings : Screen
    data object Providers : Screen
    data class ProviderEdit(val providerId: String?) : Screen
    data object Roles : Screen
    data class RoleEdit(val roleId: String?) : Screen
    data object Skills : Screen
    data class SkillEdit(val skillId: String?) : Screen
    data object Import : Screen
}

@Composable
fun RootScreen(vm: AppViewModel) {
    val stack = remember { mutableStateListOf<Screen>(Screen.Home) }
    val current = stack.last()
    val toast by vm.toast.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun popTo(s: Screen) {
        val idx = stack.indexOfLast { it == s }
        if (idx >= 0) while (stack.lastIndex > idx) stack.removeAt(stack.lastIndex)
    }

    LaunchedEffect(toast) {
        toast?.let {
            snackbar.showSnackbar(it)
            vm.clearToast()
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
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
                is Screen.Home -> HomeScreen(
                    vm = vm,
                    onOpenChat = { push(Screen.Chat(it)) },
                    onOpenSettings = { push(Screen.Settings) },
                )
                is Screen.Chat -> ChatScreen(
                    vm = vm,
                    convId = screen.convId,
                    onBack = { pop() },
                    onOpenSettings = { push(Screen.Settings) },
                )
                is Screen.Settings -> SettingsScreen(
                    vm = vm,
                    onBack = { pop() },
                    onOpenProviders = { push(Screen.Providers) },
                    onOpenRoles = { push(Screen.Roles) },
                    onOpenSkills = { push(Screen.Skills) },
                    onOpenImport = { push(Screen.Import) },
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
                is Screen.Roles -> RolesScreen(
                    vm = vm,
                    onBack = { pop() },
                    onEdit = { push(Screen.RoleEdit(it)) },
                )
                is Screen.RoleEdit -> RoleEditScreen(
                    vm = vm,
                    roleId = screen.roleId,
                    onBack = { pop() },
                )
                is Screen.Skills -> SkillsScreen(
                    vm = vm,
                    onBack = { pop() },
                    onEdit = { push(Screen.SkillEdit(it)) },
                )
                is Screen.SkillEdit -> SkillEditScreen(
                    vm = vm,
                    skillId = screen.skillId,
                    onBack = { pop() },
                )
                is Screen.Import -> ImportScreen(
                    vm = vm,
                    onBack = { pop() },
                    onImported = { cid ->
                        popTo(Screen.Home)
                        push(Screen.Chat(cid))
                    },
                )
            }
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 88.dp, start = 16.dp, end = 16.dp),
        ) { data ->
            Snackbar(
                snackbarData = data,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shape = MaterialTheme.shapes.medium,
            )
        }
    }
}
