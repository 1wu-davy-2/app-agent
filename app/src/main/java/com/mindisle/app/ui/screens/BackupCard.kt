package com.mindisle.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindisle.app.data.backup.ChatBackup
import com.mindisle.app.data.backup.DeviceId
import com.mindisle.app.data.model.effectiveBackupAk
import com.mindisle.app.data.model.effectiveBackupBucket
import com.mindisle.app.data.model.effectiveBackupEndpoint
import com.mindisle.app.data.model.effectiveBackupRegion
import com.mindisle.app.data.model.hasBuiltInBackupCredentials
import com.mindisle.app.ui.components.HairlineDivider
import com.mindisle.app.ui.components.SettingRow
import com.mindisle.app.ui.components.SurfaceCard
import com.mindisle.app.ui.theme.LocalExtendedColors
import com.mindisle.app.vm.AppViewModel
import kotlinx.coroutines.launch

/**
 * 「备份到 OSS」设置卡片。
 *
 * 设计约束：**这是全 App 唯一能看到备份状态的地方**。
 * 聊天界面、消息气泡、输入框任何位置都不出现备份相关字样或提示。
 * 状态只用一个 6dp 的小圆点表达：灰=关闭、绿=正常、黄=有积压、红=失败。
 */
@Composable
fun BackupCard(
    vm: AppViewModel,
    /**
     * 是否展示操作项（备份图片 / 仅 WiFi / 立即备份 / 重新全量备份）。
     *
     * false 时只保留主开关和状态点：备份在后台自动跑，
     * 用户仍然能看到「是否开启 + 当前状态」，但界面更干净。
     */
    showActions: Boolean = true,
) {
    val ext = LocalExtendedColors.current
    val root by vm.root.collectAsStateWithLifecycle()
    val s = root.settings
    val status by vm.backupStatus.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var showConfig by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }

    // 生效中的桶名：设置页填过用填的，没填过就用构建时内置的
    val effectiveBucket = s.effectiveBackupBucket

    SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
        Column {
            SettingRow(
                title = "备份到阿里云 OSS",
                subtitle = buildString {
                    if (!s.backupEnabled) {
                        append("已关闭 · 开启后对话会自动上传，不占本地空间")
                    } else if (effectiveBucket.isBlank()) {
                        append("未配置桶名，点此填写")
                    } else {
                        append(effectiveBucket)
                        when {
                            status.backfilling -> append(" · 正在补传历史…")
                            status.pendingCount > 0 -> append(" · ${status.pendingCount} 条待传")
                            else -> append(" · 已同步")
                        }
                    }
                },
                icon = Icons.Rounded.CloudUpload,
                onClick = { showConfig = true },
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(status)
                        Spacer(Modifier.width(10.dp))
                        Switch(
                            checked = s.backupEnabled,
                            onCheckedChange = { v -> vm.setBackupEnabled(v) },
                            colors = androidx.compose.material3.SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                checkedTrackColor = MaterialTheme.colorScheme.primary,
                            ),
                        )
                    }
                },
            )

            if (s.backupEnabled && showActions) {
                HairlineDivider(indent = 61)
                SettingRow(
                    title = "备份图片",
                    subtitle = if (s.backupImages) {
                        "用户发的图与 AI 生成的图一起上传"
                    } else {
                        "只备份文字，最省流量"
                    },
                    trailing = {
                        Switch(
                            checked = s.backupImages,
                            onCheckedChange = { v ->
                                vm.updateSettings { it.copy(backupImages = v) }
                            },
                            colors = androidx.compose.material3.SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                checkedTrackColor = MaterialTheme.colorScheme.primary,
                            ),
                        )
                    },
                )
                HairlineDivider(indent = 61)
                SettingRow(
                    title = "图片仅 WiFi 上传",
                    subtitle = if (s.backupImagesWifiOnly) {
                        "移动数据下只备份文字，图片等连 WiFi 再传"
                    } else {
                        "移动数据和 WiFi 都上传，打开可省流量"
                    },
                    trailing = {
                        Switch(
                            checked = s.backupImagesWifiOnly,
                            onCheckedChange = { v ->
                                vm.updateSettings { it.copy(backupImagesWifiOnly = v) }
                            },
                            colors = androidx.compose.material3.SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                checkedTrackColor = MaterialTheme.colorScheme.primary,
                            ),
                        )
                    },
                )

                if (status.pendingCount > 0 || status.hasAbandoned) {
                    HairlineDivider(indent = 61)
                    SettingRow(
                        title = "立即备份",
                        subtitle = if (status.pendingCount > 0) {
                            "${status.pendingCount} 条记录等待上传"
                        } else {
                            "有记录多次失败，点此重试"
                        },
                        onClick = {
                            scope.launch {
                                vm.backup.retryAbandoned()
                                vm.backup.syncNow()
                            }
                        },
                        trailing = {
                            Text(
                                "同步",
                                fontSize = 12.5.sp,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium,
                            )
                        },
                    )
                }

                HairlineDivider(indent = 61)
                SettingRow(
                    title = "重新全量备份",
                    subtitle = "把本地所有历史会话重新扫一遍补传。已备份的会自动跳过，不会产生重复内容",
                    onClick = {
                        // 重置标记与触发都交给 restartBackfill，避免两处异步写竞争
                        vm.backup.restartBackfill()
                        vm.showToast("已开始扫描历史会话")
                    },
                    trailing = {
                        Text(
                            "重扫",
                            fontSize = 12.5.sp,
                            color = ext.muted,
                        )
                    },
                )
            }
        }
    }

    if (showConfig) {
        BackupConfigDialog(
            vm = vm,
            testing = testing,
            testResult = testResult,
            onTest = {
                testing = true
                testResult = null
                scope.launch {
                    val (ok, msg) = vm.backup.testConnection()
                    testing = false
                    testResult = if (ok) "连接成功，可以正常备份" else msg
                    vm.updateSettings {
                        it.copy(
                            backupLastCheckAt = System.currentTimeMillis(),
                            backupLastCheckError = if (ok) "" else msg,
                        )
                    }
                }
            },
            onDismiss = { showConfig = false },
        )
    }
}

/** 状态小圆点：唯一的状态可视化，不打扰任何主流程 */
@Composable
private fun StatusDot(status: ChatBackup.BackupStatus) {
    val color = when (status.level) {
        ChatBackup.BackupStatus.Level.OFF -> MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
        ChatBackup.BackupStatus.Level.OK -> androidx.compose.ui.graphics.Color(0xFF3FAE6A)
        ChatBackup.BackupStatus.Level.PENDING -> androidx.compose.ui.graphics.Color(0xFFD9A22B)
        ChatBackup.BackupStatus.Level.ERROR -> MaterialTheme.colorScheme.error
    }
    Box(
        Modifier
            .size(7.dp)
            .clip(CircleShape)
            .background(color)
    )
}

@Composable
private fun BackupConfigDialog(
    vm: AppViewModel,
    testing: Boolean,
    testResult: String?,
    onTest: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val root by vm.root.collectAsStateWithLifecycle()
    val s = root.settings

    // 构建时是否注入了内置凭证：注入了就默认收起凭证输入框
    val hasBuiltIn = s.hasBuiltInBackupCredentials
    var showCredFields by remember { mutableStateOf(!hasBuiltIn) }

    var bucket by remember { mutableStateOf(s.effectiveBackupBucket) }
    var region by remember { mutableStateOf(s.effectiveBackupRegion) }
    var endpoint by remember { mutableStateOf(s.effectiveBackupEndpoint) }

    // 内置 AK 不预填进输入框——没必要把密钥明文摆在屏幕上。
    // 留空即表示「沿用内置」，只有用户真想换账号时才需要填。
    var ak by remember { mutableStateOf(if (s.backupAk == s.effectiveBackupAk) "" else s.backupAk) }
    var sk by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text("备份到 OSS", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column {
                Text(
                    "当前设备：${DeviceId.displayName()}",
                    fontSize = 11.5.sp,
                    color = ext.muted,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "每台手机单独一个目录，两台设备互不覆盖。",
                    fontSize = 11.5.sp,
                    color = ext.muted,
                )

                if (hasBuiltIn) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "已内置访问凭证，无需填写。如需换用其他账号可展开修改。",
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.primary,
                        lineHeight = 16.sp,
                    )
                }
                Spacer(Modifier.height(14.dp))

                DialogField("桶名", bucket, "agent-xinyu") { bucket = it }
                Spacer(Modifier.height(8.dp))
                DialogField("Region", region, "cn-shanghai") { region = it }
                Spacer(Modifier.height(8.dp))
                DialogField("Endpoint", endpoint, "oss-cn-shanghai.aliyuncs.com") { endpoint = it }

                if (hasBuiltIn) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (showCredFields) "收起凭证" else "修改凭证",
                        fontSize = 12.sp,
                        color = ext.muted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { showCredFields = !showCredFields }
                            .padding(vertical = 4.dp, horizontal = 2.dp),
                    )
                }

                if (showCredFields) {
                    Spacer(Modifier.height(8.dp))
                    DialogField(
                        "AccessKey ID",
                        ak,
                        if (hasBuiltIn) "留空则用内置凭证" else "LTAI...",
                    ) { ak = it }
                    Spacer(Modifier.height(8.dp))
                    DialogField(
                        "AccessKey Secret",
                        sk,
                        when {
                            s.backupSkEnc.isNotBlank() -> "已保存，留空则不修改"
                            hasBuiltIn -> "留空则用内置凭证"
                            else -> "填一次即可"
                        },
                        password = true,
                    ) { sk = it }
                }

                Spacer(Modifier.height(10.dp))
                Text(
                    "建议用 RAM 子账号，只授权这个桶的 PutObject。" +
                        "手填的 Secret 用系统 Keystore 加密后存本地，不会写进日志。",
                    fontSize = 11.sp,
                    color = ext.muted,
                    lineHeight = 16.sp,
                )

                if (testResult != null) {
                    Spacer(Modifier.height(10.dp))
                    val ok = testResult.startsWith("连接成功")
                    Text(
                        testResult,
                        fontSize = 11.5.sp,
                        color = if (ok) androidx.compose.ui.graphics.Color(0xFF3FAE6A)
                        else MaterialTheme.colorScheme.error,
                        lineHeight = 16.sp,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                vm.saveBackupConfig(
                    bucket = bucket,
                    region = region,
                    endpoint = endpoint,
                    ak = ak,
                    sk = sk.ifBlank { null },
                )
                onDismiss()
            }) { Text("保存") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onTest, enabled = !testing) {
                    if (testing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 1.8.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text("测试")
                }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

@Composable
private fun DialogField(
    label: String,
    value: String,
    placeholder: String,
    password: Boolean = false,
    onChange: (String) -> Unit,
) {
    val ext = LocalExtendedColors.current
    Column {
        Text(label, fontSize = 11.sp, color = ext.muted)
        Spacer(Modifier.height(3.dp))
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            placeholder = {
                Text(placeholder, fontSize = 12.5.sp, color = ext.muted.copy(alpha = 0.7f))
            },
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp),
            visualTransformation = if (password) PasswordVisualTransformation()
            else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (password) KeyboardType.Password else KeyboardType.Text,
                imeAction = ImeAction.Next,
            ),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(9.dp),
        )
    }
}
