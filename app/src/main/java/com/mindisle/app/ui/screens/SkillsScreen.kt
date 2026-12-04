package com.mindisle.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindisle.app.data.model.Skill
import com.mindisle.app.ui.components.Pill
import com.mindisle.app.ui.components.SurfaceCard
import com.mindisle.app.ui.theme.LocalExtendedColors
import com.mindisle.app.vm.AppViewModel

@Composable
fun SkillsScreen(
    vm: AppViewModel,
    onBack: (() -> Unit)? = null,
    onEdit: (String?) -> Unit,
) {
    val ext = LocalExtendedColors.current
    val root by vm.root.collectAsStateWithLifecycle()
    var deleteTarget by remember { mutableStateOf<Skill?>(null) }
    var showImport by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var importMsg by remember { mutableStateOf<String?>(null) }

    val grouped = root.skills.groupBy { it.category }
    val enabledCount = root.skills.count { it.enabled }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("技能", onBack, large = onBack == null, trailing = {
            Icon(
                Icons.Rounded.Add, "新建",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onEdit(null) }
                    .padding(9.dp)
                    .size(21.dp),
            )
        })

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.07f))
                        .padding(14.dp)
                ) {
                    Text(
                        "$enabledCount 个已启用 / 共 ${root.skills.size} 个",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "技能是拼进系统提示词的能力模块。开启后，新建对话时可以选择挂载，也可以在对话内随时切换。",
                        fontSize = 11.5.sp,
                        color = ext.muted,
                        lineHeight = 17.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.13f))
                                .clickable { showImport = true; importText = "" }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        ) {
                            Text(
                                "导入 Markdown 技能",
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }

            grouped.forEach { (category, skills) ->
                item {
                    Text(
                        category,
                        style = MaterialTheme.typography.labelMedium,
                        color = ext.muted,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 4.dp, top = 10.dp, bottom = 2.dp),
                    )
                }
                items(skills, key = { it.id }) { s ->
                    SurfaceCard(onClick = { onEdit(s.id) }) {
                        Column(Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            s.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = if (s.enabled) MaterialTheme.colorScheme.onSurface
                                            else ext.muted,
                                        )
                                        if (s.builtIn) {
                                            Spacer(Modifier.width(6.dp))
                                            Pill("内置", color = ext.muted, filled = true)
                                        }
                                        if (s.category == "安全") {
                                            Spacer(Modifier.width(5.dp))
                                            Pill("高优先", color = ext.danger, filled = true)
                                        }
                                    }
                                    if (s.description.isNotBlank()) {
                                        Spacer(Modifier.height(3.dp))
                                        Text(
                                            s.description,
                                            fontSize = 11.5.sp,
                                            color = ext.muted,
                                            lineHeight = 16.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                Switch(
                                    checked = s.enabled,
                                    onCheckedChange = { vm.toggleSkill(s) },
                                    colors = switchColors(),
                                    modifier = Modifier.height(24.dp),
                                )
                            }
                            if (s.triggers.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    s.triggers.take(4).forEach { t ->
                                        Box(
                                            Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(ext.muted.copy(alpha = 0.1f))
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(t, fontSize = 9.5.sp, color = ext.muted)
                                        }
                                    }
                                }
                            }
                            if (!s.builtIn) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "删除此技能",
                                    fontSize = 10.5.sp,
                                    color = ext.danger.copy(alpha = 0.8f),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { deleteTarget = s }
                                        .padding(horizontal = 6.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showImport) {
        AlertDialog(
            onDismissRequest = { showImport = false },
            title = { Text("导入技能") },
            text = {
                Column {
                    Text(
                        "粘贴带 front-matter 的 Markdown，或直接粘贴提示词正文（名称取第一个标题）。",
                        fontSize = 11.5.sp,
                        color = ext.muted,
                        lineHeight = 16.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(11.dp))
                            .background(ext.surfaceElevated)
                            .padding(11.dp)
                    ) {
                        if (importText.isEmpty()) {
                            Text(
                                "---\nname: 技能名\ndescription: 说明\ncategory: 情感\ntriggers: 触发词1,触发词2\n---\n\n提示词正文…",
                                fontSize = 11.sp,
                                color = ext.muted.copy(alpha = 0.5f),
                                lineHeight = 16.sp,
                            )
                        }
                        BasicTextField(
                            value = importText,
                            onValueChange = { importText = it },
                            textStyle = MaterialTheme.typography.bodySmall.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 11.5.sp,
                                lineHeight = 17.sp,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 160.dp, max = 320.dp)
                                .verticalScroll(rememberScrollState()),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.importSkillMarkdown(importText)
                        .onSuccess {
                            vm.saveSkill(it)
                            vm.showToast("已导入「${it.name}」")
                            showImport = false
                        }
                        .onFailure {
                            importMsg = it.message ?: "格式无法识别"
                        }
                }) { Text("导入") }
            },
            dismissButton = { TextButton(onClick = { showImport = false }) { Text("取消") } },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }

    importMsg?.let {
        AlertDialog(
            onDismissRequest = { importMsg = null },
            title = { Text("提示") },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = { importMsg = null }) { Text("知道了") } },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }

    deleteTarget?.let { s ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除技能「${s.name}」？") },
            text = { Text("已挂载该技能的对话会失去这部分能力。") },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteSkill(s.id)
                    deleteTarget = null
                }) { Text("删除", color = ext.danger) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }
}
