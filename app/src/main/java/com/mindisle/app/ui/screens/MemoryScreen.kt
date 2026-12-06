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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindisle.app.data.db.MemoryEntity
import com.mindisle.app.ui.components.EmptyState
import com.mindisle.app.ui.components.Pill
import com.mindisle.app.ui.components.SurfaceCard
import com.mindisle.app.ui.theme.LocalExtendedColors
import com.mindisle.app.vm.AppViewModel

/**
 * 记忆管理页。
 *
 * 设计原则是「用户必须能一眼看懂 AI 记得什么」：
 * 按类别分组、每条标注来源与时间、每条可单独关掉。
 * 不做批量操作——记忆条数本来就不多，逐条处理更不容易误删。
 */
@Composable
fun MemoryScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val all by vm.memories.collectAsStateWithLifecycle()
    val settings = vm.root.collectAsStateWithLifecycle().value.settings

    var adding by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<MemoryEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<MemoryEntity?>(null) }

    val enabledCount = all.count { it.enabled }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("记忆", onBack = onBack, trailing = {
            Icon(
                Icons.Rounded.Add, "添加",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { adding = true }
                    .padding(9.dp)
                    .size(21.dp),
            )
        })

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 顶部说明：告诉用户这些记忆从哪来、怎么关
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.07f))
                        .padding(14.dp)
                ) {
                    Text(
                        if (all.isEmpty()) "还没有记住任何事"
                        else "$enabledCount 条生效中 / 共 ${all.size} 条",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "AI 在聊天中判断某句话值得长期记住时会自动记下（不会打断对话，也不会有提示）。" +
                            "你也可以在这里手动添加。关闭单条后它就不再出现在对话里，" +
                            "但记录仍然保留，随时可以再打开。",
                        fontSize = 11.5.sp,
                        color = ext.muted,
                        lineHeight = 17.sp,
                    )
                    if (!settings.memoryEnabled) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "记忆总开关当前是关闭的，下面这些内容不会生效。",
                            fontSize = 11.5.sp,
                            color = ext.danger,
                            lineHeight = 17.sp,
                        )
                    }
                }
            }

            if (all.isEmpty()) {
                item {
                    EmptyState(
                        emoji = "🌱",
                        title = "还没有记忆",
                        subtitle = "多聊几句，AI 会慢慢记住你的近况和偏好。\n也可以点右上角手动加一条。",
                    )
                }
            }

            // 按固定顺序分组，空组不显示
            MemoryEntity.CATEGORIES.forEach { (key, label) ->
                val group = all.filter { it.category == key }.sortedByDescending { it.updatedAt }
                if (group.isEmpty()) return@forEach

                item(key = "label_$key") {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        color = ext.muted,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 4.dp, top = 10.dp, bottom = 2.dp),
                    )
                }
                items(group, key = { it.id }) { m ->
                    MemoryRow(
                        m = m,
                        onToggle = { vm.toggleMemory(m.id, it) },
                        onEdit = { editTarget = m },
                        onDelete = { deleteTarget = m },
                    )
                }
            }
        }
    }

    if (adding) {
        MemoryEditDialog(
            title = "添加记忆",
            initialCategory = MemoryEntity.CAT_RECENT,
            initialText = "",
            onDismiss = { adding = false },
            onConfirm = { cat, text ->
                vm.addMemory(cat, text)
                adding = false
            },
        )
    }

    editTarget?.let { m ->
        MemoryEditDialog(
            title = "编辑记忆",
            initialCategory = m.category,
            initialText = m.content,
            onDismiss = { editTarget = null },
            onConfirm = { _, text ->
                vm.updateMemory(m.id, text)
                editTarget = null
            },
        )
    }

    deleteTarget?.let { m ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除这条记忆？") },
            text = { Text("「${m.content}」删除后无法恢复。如果只是不想让它生效，关掉开关就行。") },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteMemory(m.id)
                    deleteTarget = null
                }) { Text("删除", color = ext.danger) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }
}

@Composable
private fun MemoryRow(
    m: MemoryEntity,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val fmt = remember { java.text.SimpleDateFormat("M月d日", java.util.Locale.CHINA) }
    SurfaceCard {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    m.content,
                    // 关掉的记忆压暗，一眼看出「这条现在不生效」
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (m.enabled) MaterialTheme.colorScheme.onSurface
                    else ext.muted.copy(alpha = 0.7f),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
                Switch(
                    checked = m.enabled,
                    onCheckedChange = onToggle,
                    colors = switchColors(),
                    modifier = Modifier.height(24.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Pill(
                    if (m.auto) "自动" else "手动",
                    color = if (m.auto) MaterialTheme.colorScheme.primary else ext.muted,
                    filled = true,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    fmt.format(java.util.Date(m.updatedAt)),
                    fontSize = 10.5.sp,
                    color = ext.muted,
                )
                Spacer(Modifier.weight(1f))
                Icon(
                    Icons.Rounded.Edit, "编辑",
                    tint = ext.muted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onEdit() }
                        .padding(5.dp)
                        .size(15.dp),
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    Icons.Rounded.Delete, "删除",
                    tint = ext.danger.copy(alpha = 0.75f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onDelete() }
                        .padding(5.dp)
                        .size(15.dp),
                )
            }
        }
    }
}

/**
 * 添加 / 编辑记忆的对话框。
 *
 * 添加时可选类别；编辑时类别不可改（避免用户把一条「近况」改成「偏好」
 * 之后又后悔，而时间线对不上）。这样取舍是因为类别主要影响注入顺序，
 * 不是内容语义，改错了收益很低、困惑成本高。
 */
@Composable
private fun MemoryEditDialog(
    title: String,
    initialCategory: String,
    initialText: String,
    onDismiss: () -> Unit,
    onConfirm: (category: String, content: String) -> Unit,
) {
    val ext = LocalExtendedColors.current
    var text by remember { mutableStateOf(initialText) }
    var cat by remember { mutableStateOf(initialCategory) }
    val isEdit = initialText.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (!isEdit) {
                    Text("类别", fontSize = 11.5.sp, color = ext.muted)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        // 五类一排放不下，拆两行
                        MemoryEntity.CATEGORIES.take(3).forEach { (k, label) ->
                            CategoryChip(label, cat == k) { cat = k }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MemoryEntity.CATEGORIES.drop(3).forEach { (k, label) ->
                            CategoryChip(label, cat == k) { cat = k }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                }
                Text("内容", fontSize = 11.5.sp, color = ext.muted)
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(ext.surfaceElevated)
                        .padding(11.dp)
                ) {
                    if (text.isEmpty()) {
                        Text(
                            "一句话说清一件事，比如：最近在准备考研，每天学到很晚",
                            fontSize = 11.5.sp,
                            color = ext.muted.copy(alpha = 0.5f),
                            lineHeight = 17.sp,
                        )
                    }
                    BasicTextField(
                        value = text,
                        onValueChange = { if (it.length <= 120) text = it },
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text("${text.length}/120", fontSize = 10.sp, color = ext.muted)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(cat, text) },
                enabled = text.isNotBlank(),
            ) { Text(if (isEdit) "保存" else "添加") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}

@Composable
private fun CategoryChip(label: String, on: Boolean, onClick: () -> Unit) {
    val ext = LocalExtendedColors.current
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                else ext.surfaceElevated
            )
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            label,
            fontSize = 11.5.sp,
            color = if (on) MaterialTheme.colorScheme.primary else ext.muted,
            fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
        )
    }
}
