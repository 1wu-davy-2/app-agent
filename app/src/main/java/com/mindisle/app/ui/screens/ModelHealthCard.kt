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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindisle.app.ui.theme.LocalExtendedColors
import com.mindisle.app.vm.AppViewModel

/**
 * 模型可用性卡片。
 *
 * 显示所有已启用模型的健康状态，并提供「立即检测」。
 * 不可用的模型标红并给出原因（上游挂了 / Key 无效 / 模型不存在）。
 */
@Composable
fun ModelHealthCard(vm: AppViewModel) {
    val ext = LocalExtendedColors.current
    val root by vm.root.collectAsStateWithLifecycle()
    val healthMap by vm.modelHealth.collectAsStateWithLifecycle()
    val checking by vm.healthChecking.collectAsStateWithLifecycle()

    val allModels = root.providers.flatMap { p ->
        p.models.filter { it.enabled }.map { p to it }
    }
    val blocked = allModels.filter { p ->
        healthMap[com.mindisle.app.data.health.ModelHealthStore.keyOfStatic(p.first.id, p.second.modelId)]
            ?.isBlocked == true
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(13.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, ext.hairline, RoundedCornerShape(13.dp))
            .padding(13.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (blocked.isEmpty()) "所有模型正常" else "${blocked.size} 个模型不可用",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (blocked.isEmpty()) MaterialTheme.colorScheme.onSurface else ext.danger,
                )
                Text(
                    "启动时检测一次，之后每小时自动检测",
                    fontSize = 10.5.sp,
                    color = ext.muted,
                )
            }
            Row(
                Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f))
                    .clickable(enabled = !checking) { vm.recheckAllModels() }
                    .padding(horizontal = 11.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (checking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        strokeWidth = 1.8.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    if (checking) "检测中" else "立即检测",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        if (blocked.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                blocked.forEach { (prov, m) ->
                    val h = healthMap[
                        com.mindisle.app.data.health.ModelHealthStore.keyOfStatic(prov.id, m.modelId)
                    ]
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(ext.danger)
                        )
                        Spacer(Modifier.width(7.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${prov.name} · ${m.label}",
                                fontSize = 11.5.sp,
                                color = ext.danger,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                h?.message?.takeIf { it.isNotBlank() } ?: "不可用",
                                fontSize = 10.sp,
                                color = ext.muted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
