package com.mindisle.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mindisle.app.data.model.StoreRoot
import com.mindisle.app.ui.RootScreen
import com.mindisle.app.ui.theme.MindIsleTheme
import com.mindisle.app.ui.theme.resolveMindIsleDarkTheme
import com.mindisle.app.util.CrashLogger
import com.mindisle.app.vm.AppViewModel

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 启动时读取上次崩溃日志（读取后即清除，只弹一次）
        val lastCrash = CrashLogger.consume(this)

        setContent {
            val vm: AppViewModel = viewModel()
            val root by vm.root.collectAsState(initial = StoreRoot())
            var showCrash by remember { mutableStateOf(lastCrash != null) }

            // OriginOS 对 enableEdgeToEdge() 的默认图标色推导与原生不一致，
            // 且应用内可强制深浅色，因此按实际生效的主题同步一次系统栏图标。
            val dark = resolveMindIsleDarkTheme(root.settings.themeMode)
            LaunchedEffect(dark) { syncSystemBars(dark) }

            // 每次回到前台触发一次备份扫描同步（内部 30 分钟节流）。
            // 让「进软件就自动同步」成为确定行为，不依赖用户点「立即备份」。
            //
            // 同时给提醒功能做两件事：
            // 1. markForeground：记录「人刚来过」，闹钟到点时据此跳过打扰
            // 2. ensureScheduled：闹钟自愈（厂商省电策略可能清掉闹钟）
            val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
            androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
                val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                    if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                        vm.scanBackupOnForeground()
                        com.mindisle.app.reminder.ReminderRuntime.markForeground(this@MainActivity)
                        vm.refreshReminderSchedule()
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            MindIsleTheme(
                themeMode = root.settings.themeMode,
                accent = root.settings.accent,
            ) {
                Box(Modifier.fillMaxSize()) {
                    RootScreen(vm)
                    if (showCrash && lastCrash != null) {
                        CrashDialog(text = lastCrash, onDismiss = { showCrash = false })
                    }
                }
            }
        }
    }

    /**
     * 与 enableEdgeToEdge() 配合：确保 OriginOS / 手势导航下内容延伸到系统栏区域，
     * 并按应用实际深浅色设置状态栏与手势条图标明暗，避免白底白字或黑底黑字。
     */
    private fun syncSystemBars(dark: Boolean) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
}

@Composable
private fun CrashDialog(text: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("检测到上次闪退") },
        text = {
            SelectionContainer {
                Text(
                    text = text.take(4000),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState())
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(10.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}
