package com.mindisle.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material3.Icon
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mindisle.app.data.model.Skill
import com.mindisle.app.ui.theme.LocalExtendedColors

/** 统一的区块标题 */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    val ext = LocalExtendedColors.current
    Row(
        modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = ext.muted,
            fontWeight = FontWeight.SemiBold,
        )
        trailing?.invoke()
    }
}

/** 通用卡片容器 */
@Composable
fun SurfaceCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val base = modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(16.dp))
        .background(MaterialTheme.colorScheme.surface)
        .border(1.dp, ext.hairline, RoundedCornerShape(16.dp))
    Box(
        if (onClick != null) base.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = androidx.compose.foundation.LocalIndication.current
        ) { onClick() } else base
    ) { content() }
}

/** 设置项行 */
@Composable
fun SettingRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color? = null,
    trailing: @Composable (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    danger: Boolean = false,
) {
    val ext = LocalExtendedColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = androidx.compose.foundation.LocalIndication.current
                ) { onClick() } else Modifier
            )
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(
                Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background((iconTint ?: MaterialTheme.colorScheme.primary).copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon, null,
                    tint = iconTint ?: MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(17.dp)
                )
            }
            Spacer(Modifier.width(13.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (danger) ext.danger else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            trailing()
        }
    }
}

/** 空状态 */
@Composable
fun EmptyState(
    emoji: String,
    title: String,
    subtitle: String? = null,
    action: @Composable (() -> Unit)? = null,
) {
    val ext = LocalExtendedColors.current
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(66.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(emoji, fontSize = 28.sp)
        }
        Spacer(Modifier.height(16.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = ext.muted,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
        if (action != null) {
            Spacer(Modifier.height(18.dp))
            action()
        }
    }
}

/** 打字中指示器 */
@Composable
fun TypingDots(color: Color, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "dots")
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { idx ->
            val alpha by transition.animateFloat(
                initialValue = 0.25f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = keyframes {
                        durationMillis = 1100
                        0.25f at 0
                        1f at 260 + idx * 150
                        0.25f at 620 + idx * 150
                    },
                    repeatMode = RepeatMode.Restart
                ),
                label = "dot$idx"
            )
            Box(
                Modifier
                    .padding(horizontal = 2.5.dp)
                    .size(6.dp)
                    .alpha(alpha)
                    .clip(CircleShape)
                    .background(color)
            )
        }
    }
}

/** 细分割线 */
@Composable
fun HairlineDivider(modifier: Modifier = Modifier, indent: Int = 0) {
    val ext = LocalExtendedColors.current
    Box(
        modifier
            .fillMaxWidth()
            .padding(start = indent.dp)
            .height(1.dp)
            .background(ext.hairline)
    )
}

/** 药丸标签 */
@Composable
fun Pill(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    filled: Boolean = false,
) {
    Box(
        modifier
            .clip(RoundedCornerShape(7.dp))
            .background(if (filled) color.copy(alpha = 0.16f) else Color.Transparent)
            .then(
                if (!filled) Modifier.border(1.dp, color.copy(alpha = 0.28f), RoundedCornerShape(7.dp))
                else Modifier
            )
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Text(
            text,
            fontSize = 10.5.sp,
            color = color,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/** 小圆点状态 */
@Composable
fun StatusDot(active: Boolean, modifier: Modifier = Modifier) {
    val ext = LocalExtendedColors.current
    Box(
        modifier
            .size(6.dp)
            .clip(CircleShape)
            .background(if (active) ext.success else ext.muted.copy(alpha = 0.4f))
    )
}

/**
 * 技能冲突提示条。
 *
 * 只在真的选中了互相抵消的技能时出现，未冲突时完全不占位（不返回任何布局）。
 * 最多列 2 条，其余折叠成「等 N 处冲突」，避免面板被提示撑满。
 *
 * 点击某一条弹出取舍对话框，选完回调 [onKeepOnly]：
 * 由调用方决定怎么写回（首页改本地状态、对话设置走既有的 onToggleSkill 写库）。
 */
@Composable
fun SkillConflictNotice(
    conflicts: List<Pair<Skill, Skill>>,
    onKeepOnly: (keepId: String, dropId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (conflicts.isEmpty()) return
    val ext = LocalExtendedColors.current
    var picking by remember { mutableStateOf<Pair<Skill, Skill>?>(null) }
    val shown = conflicts.take(2)
    val hidden = conflicts.size - shown.size

    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(ext.danger.copy(alpha = 0.08f))
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        shown.forEach { (a, b) ->
            Text(
                "⚠️ 『${a.name}』与『${b.name}』会互相抵消，建议只留一个",
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = ext.danger,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { picking = a to b }
                    .padding(vertical = 2.dp),
            )
        }
        if (hidden > 0) {
            Text("等 $hidden 处冲突", fontSize = 10.5.sp, color = ext.muted)
        }
    }

    val cur = picking ?: return
    AlertDialog(
        onDismissRequest = { picking = null },
        title = { Text("技能冲突") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "『${cur.first.name}』与『${cur.second.name}』的指令互相抵消，同一轮里模型会两边都只做一半。",
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(6.dp))
                ConflictChoice("保留『${cur.first.name}』，取消『${cur.second.name}』") {
                    onKeepOnly(cur.first.id, cur.second.id)
                    picking = null
                }
                ConflictChoice("保留『${cur.second.name}』，取消『${cur.first.name}』") {
                    onKeepOnly(cur.second.id, cur.first.id)
                    picking = null
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { picking = null }) {
                Text("都留着", color = ext.muted)
            }
        },
    )
}

@Composable
private fun ConflictChoice(text: String, onClick: () -> Unit) {
    Text(
        text,
        fontSize = 13.sp,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(vertical = 8.dp),
    )
}
