package com.mindisle.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mindisle.app.ui.theme.LocalExtendedColors
import kotlinx.coroutines.launch

/** 引导的每一步 */
data class OnboardStep(
    val emoji: String,
    val title: String,
    val subtitle: String,
    /** 要点列表，每条一句话 */
    val points: List<String>,
    /** 底部提示：告诉用户这一步在哪操作 */
    val where: String,
)

/**
 * 新人引导：带用户走一遍系统的四大功能。
 *
 * 用 HorizontalPager 做分步滑动，可跳过、可回看。
 * 看完或跳过都会把 onboardingDone 置 true，之后不再自动弹出。
 */
@Composable
fun OnboardingScreen(
    onFinish: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val scope = rememberCoroutineScope()

    val steps = listOf(
        OnboardStep(
            emoji = "🔌",
            title = "第一步：配置模型",
            subtitle = "心屿自己不提供 AI，需要接入你自己的模型服务",
            points = listOf(
                "支持 OpenAI / Claude / Gemini / DeepSeek 等主流服务",
                "填 Base URL 和 API Key，一键拉取可用模型列表",
                "配好后点「检测」会验证连通性，挂了会标红",
            ),
            where = "路径：设置 → 服务商与模型",
        ),
        OnboardStep(
            emoji = "🎭",
            title = "第二步：选一个角色",
            subtitle = "角色决定 AI 的性格、语气和说话方式",
            points = listOf(
                "内置陪伴、倾听、树洞等多种角色",
                "也可以自己写角色设定，或者从文本导入",
                "不同会话可以用不同角色，互不影响",
            ),
            where = "路径：首页 → 角色列表",
        ),
        OnboardStep(
            emoji = "💬",
            title = "第三步：开始对话",
            subtitle = "选好角色和模型，就能开聊了",
            points = listOf(
                "支持长按选中复制、语音朗读、消息编辑重发",
                "AI 的思考过程会自动展开，说完自动收起",
                "一句话触发「画一张」，AI 会自己调用生图",
            ),
            where = "路径：首页 → 开始对话",
        ),
        OnboardStep(
            emoji = "🎨",
            title = "第四步：生成图片",
            subtitle = "文字生成图片，或者拿参考图改造",
            points = listOf(
                "文生图：写描述直接出图，最高 4K",
                "图生图：上传参考图，最多 16 张",
                "还能生成 GIF 动图，可保存到相册",
            ),
            where = "路径：底部「生成」标签页",
        ),
    )

    val pager = rememberPagerState(pageCount = { steps.size })
    val isLast = pager.currentPage == steps.lastIndex

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 22.dp)
    ) {
        // 顶部：跳过
        Row(
            Modifier.fillMaxWidth().padding(top = 14.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            Text(
                "跳过",
                fontSize = 12.5.sp,
                color = ext.muted,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onFinish() }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }

        HorizontalPager(
            state = pager,
            modifier = Modifier.weight(1f),
        ) { page ->
            val s = steps[page]
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(vertical = 16.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                // 大 emoji
                Box(
                    Modifier
                        .size(84.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(s.emoji, fontSize = 40.sp)
                }
                Spacer(Modifier.height(26.dp))
                Text(
                    s.title,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Spacer(Modifier.height(9.dp))
                Text(
                    s.subtitle,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = ext.muted,
                )
                Spacer(Modifier.height(24.dp))

                // 要点卡片
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, ext.hairline, RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(11.dp),
                ) {
                    s.points.forEach { p ->
                        Row(verticalAlignment = Alignment.Top) {
                            Box(
                                Modifier
                                    .padding(top = 6.dp)
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                            )
                            Spacer(Modifier.width(9.dp))
                            Text(
                                p,
                                fontSize = 12.5.sp,
                                lineHeight = 19.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                Text(
                    s.where,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        // 底部：指示点 + 按钮
        Row(
            Modifier.fillMaxWidth().padding(vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                steps.indices.forEach { i ->
                    Box(
                        Modifier
                            .size(if (i == pager.currentPage) 18.dp else 6.dp, 6.dp)
                            .clip(CircleShape)
                            .background(
                                if (i == pager.currentPage) MaterialTheme.colorScheme.primary
                                else ext.muted.copy(alpha = 0.3f)
                            )
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Box(
                Modifier
                    .height(42.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable {
                        if (isLast) {
                            onFinish()
                        } else {
                            scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                        }
                    }
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (isLast) "开始使用" else "下一步",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
    }
}
