package com.mindisle.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import com.mindisle.app.data.model.Skill
import com.mindisle.app.ui.components.SectionLabel
import com.mindisle.app.ui.theme.LocalExtendedColors
import com.mindisle.app.vm.AppViewModel

@Composable
fun SkillEditScreen(
    vm: AppViewModel,
    skillId: String?,
    onBack: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val root by vm.root.collectAsStateWithLifecycle()
    val existing = remember(skillId, root.skills) { root.skills.firstOrNull { it.id == skillId } }

    var name by remember(existing?.id) { mutableStateOf(existing?.name ?: "") }
    var description by remember(existing?.id) { mutableStateOf(existing?.description ?: "") }
    var category by remember(existing?.id) { mutableStateOf(existing?.category ?: "自定义") }
    var triggers by remember(existing?.id) { mutableStateOf(existing?.triggers?.joinToString("，") ?: "") }
    var prompt by remember(existing?.id) { mutableStateOf(existing?.prompt ?: "") }
    var enabled by remember(existing?.id) { mutableStateOf(existing?.enabled ?: true) }
    var msg by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        TopBar(if (existing == null) "新建技能" else "编辑技能", onBack, trailing = {
            Text(
                "保存",
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        if (name.isBlank()) { msg = "请填写技能名称"; return@clickable }
                        if (prompt.isBlank()) { msg = "请填写提示词内容"; return@clickable }
                        vm.saveSkill(
                            Skill(
                                id = existing?.id ?: ("skill_custom_" + java.util.UUID.randomUUID().toString().take(8)),
                                name = name.trim(),
                                description = description.trim(),
                                category = category.trim().ifBlank { "自定义" },
                                triggers = triggers.split("，", ",", ";", "；", " ")
                                    .map { it.trim() }.filter { it.isNotEmpty() },
                                prompt = prompt.trim(),
                                enabled = enabled,
                                builtIn = false,
                                order = existing?.order ?: 100,
                            )
                        )
                        vm.showToast("技能已保存")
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
            SectionLabel("基本信息")
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(ext.surfaceElevated)
            ) {
                SimpleField("技能名称", name, { name = it }, "例如 深度倾听")
                Hairline()
                SimpleField("一句话说明", description, { description = it }, "告诉用户这个技能干什么")
                Hairline()
                SimpleField("分类", category, { category = it }, "情感 / 思维 / 实用 / 自定义")
                Hairline()
                SimpleField(
                    "触发词",
                    triggers,
                    { triggers = it },
                    "用逗号分隔，如 难受，崩溃，想哭",
                )
            }

            Spacer(Modifier.height(16.dp))
            SectionLabel("提示词内容")
            Text(
                "这段文字会被拼接到系统提示词里。写清楚「什么时候用」和「怎么用」。",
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
                if (prompt.isEmpty()) {
                    Text(
                        "当用户……时：\n1. 先……\n2. 不要……\n3. 如果……则……",
                        fontSize = 13.sp,
                        color = ext.muted.copy(alpha = 0.45f),
                        lineHeight = 21.sp,
                    )
                }
                BasicTextField(
                    value = prompt,
                    onValueChange = { prompt = it.take(500) },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 13.sp,
                        lineHeight = 21.sp,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 560.dp),
                )
            }
            Spacer(Modifier.height(5.dp))
            Text(
                "${prompt.length} / 500 字",
                fontSize = 10.5.sp,
                color = if (prompt.length >= 500) MaterialTheme.colorScheme.primary else ext.muted.copy(alpha = 0.7f),
                modifier = Modifier.align(Alignment.End),
            )

            Spacer(Modifier.height(14.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ext.surfaceElevated)
                    .clickable { enabled = !enabled }
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("启用此技能", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        "关闭后不会出现在可挂载列表",
                        fontSize = 11.sp,
                        color = ext.muted,
                    )
                }
                Box(
                    Modifier
                        .size(21.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (enabled) MaterialTheme.colorScheme.primary else ext.muted.copy(alpha = 0.2f)
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (enabled) {
                        Icon(
                            Icons.Rounded.Check, null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            Text(
                "导入 Markdown 技能文件：在技能列表页可通过粘贴文本导入带 front-matter 的 .md 内容。",
                fontSize = 10.5.sp,
                color = ext.muted.copy(alpha = 0.7f),
                lineHeight = 15.sp,
            )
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
