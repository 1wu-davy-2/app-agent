package com.mindisle.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindisle.app.data.model.Role
import com.mindisle.app.ui.components.SectionLabel
import com.mindisle.app.ui.theme.LocalExtendedColors
import com.mindisle.app.vm.AppViewModel

private val emojiChoices = listOf(
    "🌙", "🫧", "💞", "⌨️", "✍️", "◻️", "🌱", "🔥", "🧊", "🎧",
    "📖", "🧠", "💡", "🌊", "🍃", "☕", "🎨", "🧩", "🕯️", "⭐"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoleEditScreen(
    vm: AppViewModel,
    roleId: String?,
    onBack: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val root by vm.root.collectAsStateWithLifecycle()
    val existing = remember(roleId, root.roles) { root.roles.firstOrNull { it.id == roleId } }

    var name by remember(existing?.id) { mutableStateOf(existing?.name ?: "") }
    var emoji by remember(existing?.id) { mutableStateOf(existing?.emoji ?: "💬") }
    var description by remember(existing?.id) { mutableStateOf(existing?.description ?: "") }
    var systemPrompt by remember(existing?.id) { mutableStateOf(existing?.systemPrompt ?: "") }
    var greeting by remember(existing?.id) { mutableStateOf(existing?.greeting ?: "") }
    var useTemp by remember(existing?.id) { mutableStateOf(existing?.temperature != null) }
    var temperature by remember(existing?.id) { mutableStateOf(existing?.temperature ?: 0.8f) }
    var msg by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        TopBar(if (existing == null) "新建角色" else "编辑角色", onBack, trailing = {
            Text(
                "保存",
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        if (name.isBlank()) { msg = "请填写角色名称"; return@clickable }
                        if (systemPrompt.isBlank()) { msg = "请填写系统提示词"; return@clickable }
                        vm.saveRole(
                            Role(
                                id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                                name = name.trim(),
                                emoji = emoji,
                                description = description.trim(),
                                systemPrompt = systemPrompt.trim(),
                                greeting = greeting.trim(),
                                temperature = if (useTemp) temperature else null,
                                builtIn = false,
                                accentIndex = existing?.accentIndex ?: 0,
                            )
                        )
                        vm.showToast("角色已保存")
                        onBack()
                    }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        })

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(14.dp))

            SectionLabel("头像")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                emojiChoices.forEach { e ->
                    val on = emoji == e
                    Box(
                        Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                else ext.surfaceElevated
                            )
                            .clickable { emoji = e },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(e, fontSize = 19.sp)
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            SectionLabel("基本信息")
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(ext.surfaceElevated)
            ) {
                SimpleField("角色名称", name, { name = it }, "例如 情感导师")
                Hairline()
                SimpleField("一句话描述", description, { description = it }, "显示在角色列表里")
                Hairline()
                SimpleField(
                    "开场白（可选）",
                    greeting,
                    { greeting = it },
                    "新对话时自动发出的第一句话",
                    multiline = true,
                )
            }

            Spacer(Modifier.height(16.dp))
            SectionLabel("系统提示词")
            Text(
                "决定 AI 的身份、语气和边界。写得越具体，表现越稳定。",
                fontSize = 11.sp,
                color = ext.muted,
                lineHeight = 16.sp,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(ext.surfaceElevated)
                    .padding(14.dp)
            ) {
                if (systemPrompt.isEmpty()) {
                    Text(
                        "你是……\n\n说话方式：\n- \n\n边界：\n- ",
                        fontSize = 13.sp,
                        color = ext.muted.copy(alpha = 0.45f),
                        lineHeight = 21.sp,
                    )
                }
                BasicTextField(
                    value = systemPrompt,
                    onValueChange = { systemPrompt = it },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 13.sp,
                        lineHeight = 21.sp,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 480.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "${systemPrompt.length} 字",
                fontSize = 10.5.sp,
                color = ext.muted.copy(alpha = 0.7f),
            )

            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("自定义温度", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        if (useTemp) String.format("%.2f", temperature) else "使用模型默认值",
                        fontSize = 11.sp,
                        color = ext.muted,
                    )
                }
                Box(
                    Modifier
                        .size(21.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (useTemp) MaterialTheme.colorScheme.primary else ext.muted.copy(alpha = 0.2f)
                        )
                        .clickable { useTemp = !useTemp },
                    contentAlignment = Alignment.Center,
                ) {
                    if (useTemp) {
                        Icon(
                            Icons.Rounded.Check, null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
            if (useTemp) {
                androidx.compose.material3.Slider(
                    value = temperature,
                    onValueChange = { temperature = it },
                    valueRange = 0f..2f,
                    steps = 39,
                )
            }

            Spacer(Modifier.height(40.dp))
        }
    }

    msg?.let {
        AlertDialog(
            onDismissRequest = { msg = null },
            title = { Text("提示") },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = { msg = null }) { Text("知道了") } },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }
}

@Composable
fun SimpleField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    multiline: Boolean = false,
) {
    val ext = LocalExtendedColors.current
    Column(Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
        Text(label, fontSize = 11.sp, color = ext.muted, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth()) {
            if (value.isEmpty()) {
                Text(placeholder, fontSize = 13.5.sp, color = ext.muted.copy(alpha = 0.5f))
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                singleLine = !multiline,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (multiline) Modifier.heightIn(min = 40.dp, max = 120.dp) else Modifier),
            )
        }
    }
}

@Composable
fun Hairline() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = 14.dp)
            .height(1.dp)
            .background(LocalExtendedColors.current.hairline)
    )
}
