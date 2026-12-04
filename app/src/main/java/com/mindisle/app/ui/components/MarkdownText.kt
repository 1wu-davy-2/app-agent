package com.mindisle.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mindisle.app.ui.theme.LocalExtendedColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope

/**
 * 轻量 Markdown 渲染：支持标题、粗体、斜体、行内代码、代码块、
 * 无序/有序列表、引用、分割线、链接。不依赖第三方库。
 */
@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
    baseSize: Int = 15,
    selectable: Boolean = true,
) {
    val blocks = remember(text) { MdParser.parse(text) }
    val ext = LocalExtendedColors.current

    Column(modifier = modifier) {
        blocks.forEachIndexed { i, block ->
            if (i > 0) {
                val gap = when {
                    block is MdBlock.Code || blocks[i - 1] is MdBlock.Code -> 10.dp
                    block is MdBlock.Heading || blocks[i - 1] is MdBlock.Heading -> 8.dp
                    else -> 6.dp
                }
                Spacer(Modifier.size(gap))
            }
            when (block) {
                is MdBlock.Heading -> {
                    val size = when (block.level) {
                        1 -> (baseSize + 6).sp
                        2 -> (baseSize + 4).sp
                        3 -> (baseSize + 2).sp
                        else -> (baseSize + 1).sp
                    }
                    Text(
                        text = inline(block.text, color, baseSize),
                        color = color,
                        fontSize = size,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = (size.value * 1.4f).sp,
                    )
                }
                is MdBlock.Paragraph -> {
                    if (selectable) {
                        SelectionContainer {
                            Text(
                                text = inline(block.text, color, baseSize),
                                color = color,
                                fontSize = baseSize.sp,
                                lineHeight = (baseSize * 1.62f).sp,
                            )
                        }
                    } else {
                        Text(
                            text = inline(block.text, color, baseSize),
                            color = color,
                            fontSize = baseSize.sp,
                            lineHeight = (baseSize * 1.62f).sp,
                        )
                    }
                }
                is MdBlock.Bullet -> Row(Modifier.fillMaxWidth()) {
                    Text(
                        text = if (block.ordered) "${block.index}." else "·",
                        color = color.copy(alpha = 0.55f),
                        fontSize = baseSize.sp,
                        fontWeight = if (block.ordered) FontWeight.Medium else FontWeight.Bold,
                        modifier = Modifier.width(if (block.ordered) 22.dp else 14.dp),
                        lineHeight = (baseSize * 1.62f).sp,
                    )
                    Text(
                        text = inline(block.text, color, baseSize),
                        color = color,
                        fontSize = baseSize.sp,
                        lineHeight = (baseSize * 1.62f).sp,
                    )
                }
                is MdBlock.Quote -> Row(Modifier.fillMaxWidth()) {
                    Box(
                        Modifier
                            .width(2.5.dp)
                            .height(IntrinsicSize.Min)
                            .background(color.copy(alpha = 0.28f), RoundedCornerShape(2.dp))
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = inline(block.text, color.copy(alpha = 0.78f), baseSize),
                        color = color.copy(alpha = 0.78f),
                        fontSize = (baseSize - 0.5).sp,
                        lineHeight = (baseSize * 1.6f).sp,
                        fontStyle = FontStyle.Italic,
                    )
                }
                is MdBlock.Code -> CodeBlock(block.lang, block.code, ext.codeBg, ext.codeBorder, color)
                is MdBlock.Divider -> Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp)
                        .height(1.dp)
                        .background(ext.hairline)
                )
            }
        }
    }
}

@Composable
private fun CodeBlock(
    lang: String,
    code: String,
    bg: Color,
    border: Color,
    textColor: Color,
) {
    var copied by remember { mutableStateOf(false) }
    val clip = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    Column(
        Modifier
            .fillMaxWidth()
            .background(bg, RoundedCornerShape(12.dp))
            .border(1.dp, border, RoundedCornerShape(12.dp))
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = lang.ifBlank { "code" }.lowercase(),
                color = textColor.copy(alpha = 0.45f),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
            Row(
                Modifier
                    .clickable {
                        clip.setText(AnnotatedString(code))
                        copied = true
                        scope.launch { delay(1400); copied = false }
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                    contentDescription = "复制代码",
                    tint = if (copied) Color(0xFF6FD3A8) else textColor.copy(alpha = 0.5f),
                    modifier = Modifier.size(13.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    if (copied) "已复制" else "复制",
                    color = if (copied) Color(0xFF6FD3A8) else textColor.copy(alpha = 0.5f),
                    fontSize = 11.sp,
                )
            }
        }
        Box(Modifier.horizontalScroll(rememberScrollState())) {
            Text(
                text = code.trimEnd(),
                color = textColor.copy(alpha = 0.92f),
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(start = 12.dp, end = 14.dp, top = 2.dp, bottom = 10.dp),
                softWrap = false,
            )
        }
    }
}

/** 行内样式解析 */
private fun inline(text: String, baseColor: Color, baseSize: Int): AnnotatedString =
    buildAnnotatedString {
        var i = 0
        val n = text.length
        val codeBg = baseColor.copy(alpha = 0.09f)

        while (i < n) {
            val c = text[i]
            when {
                // 行内代码
                c == '`' -> {
                    val end = text.indexOf('`', i + 1)
                    if (end > i) {
                        withStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                background = codeBg,
                                fontSize = (baseSize - 0.8).sp,
                                color = baseColor.copy(alpha = 0.9f),
                            )
                        ) { append(text.substring(i + 1, end)) }
                        i = end + 1
                    } else { append(c); i++ }
                }
                // 粗体 **
                c == '*' && i + 1 < n && text[i + 1] == '*' -> {
                    val end = text.indexOf("**", i + 2)
                    if (end > i) {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                            append(parseInlineInner(text.substring(i + 2, end), baseColor, baseSize))
                        }
                        i = end + 2
                    } else { append(c); i++ }
                }
                // 斜体 *
                c == '*' && (i + 1 >= n || text[i + 1] != '*') -> {
                    val end = text.indexOf('*', i + 1)
                    if (end > i + 1) {
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                            append(text.substring(i + 1, end))
                        }
                        i = end + 1
                    } else { append(c); i++ }
                }
                // 删除线 ~~
                c == '~' && i + 1 < n && text[i + 1] == '~' -> {
                    val end = text.indexOf("~~", i + 2)
                    if (end > i) {
                        withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                            append(text.substring(i + 2, end))
                        }
                        i = end + 2
                    } else { append(c); i++ }
                }
                // 链接 [text](url)
                c == '[' -> {
                    val close = text.indexOf(']', i)
                    val openParen = if (close > 0) text.indexOf('(', close) else -1
                    val closeParen = if (openParen > 0) text.indexOf(')', openParen) else -1
                    if (close > 0 && openParen == close + 1 && closeParen > openParen) {
                        val label = text.substring(i + 1, close)
                        withStyle(
                            SpanStyle(
                                color = baseColor.copy(alpha = 0.95f),
                                textDecoration = TextDecoration.Underline,
                                fontWeight = FontWeight.Medium,
                            )
                        ) { append(label) }
                        i = closeParen + 1
                    } else { append(c); i++ }
                }
                else -> { append(c); i++ }
            }
        }
    }

private fun parseInlineInner(text: String, baseColor: Color, baseSize: Int): AnnotatedString =
    buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > i) {
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = baseColor.copy(alpha = 0.09f),
                            fontSize = (baseSize - 0.8).sp,
                        )
                    ) { append(text.substring(i + 1, end)) }
                    i = end + 1
                } else { append(c); i++ }
            } else { append(c); i++ }
        }
    }

// ------------------------------------------------------------------ 解析器

sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Bullet(val text: String, val ordered: Boolean, val index: Int) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Code(val lang: String, val code: String) : MdBlock
    data object Divider : MdBlock
}

object MdParser {

    private val headingRegex = Regex("^(#{1,6})\\s+(.*)$")
    private val bulletRegex = Regex("^[-*+]\\s+(.*)$")
    private val orderedRegex = Regex("^(\\d{1,2})[.)]\\s+(.*)$")

    fun parse(src: String): List<MdBlock> {
        val out = mutableListOf<MdBlock>()
        val lines = src.replace("\r\n", "\n").split("\n")
        var i = 0
        val para = StringBuilder()

        fun flushPara() {
            if (para.isNotEmpty()) {
                out.add(MdBlock.Paragraph(para.toString().trim()))
                para.clear()
            }
        }

        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trimStart()

            // 代码块
            if (trimmed.startsWith("```")) {
                flushPara()
                val lang = trimmed.removePrefix("```").trim()
                val sb = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                    sb.appendLine(lines[i])
                    i++
                }
                i++ // 跳过结束 ```
                out.add(MdBlock.Code(lang, sb.toString().trimEnd()))
                continue
            }

            // 分割线
            if (trimmed.matches(Regex("^(-{3,}|\\*{3,}|_{3,})$"))) {
                flushPara(); out.add(MdBlock.Divider); i++; continue
            }

            // 标题
            val headingMatch = headingRegex.find(trimmed)
            if (headingMatch != null) {
                flushPara()
                out.add(
                    MdBlock.Heading(
                        headingMatch.groupValues[1].length,
                        headingMatch.groupValues[2].trim()
                    )
                )
                i++
                continue
            }

            // 引用
            if (trimmed.startsWith(">")) {
                flushPara()
                val sb = StringBuilder()
                while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                    if (sb.isNotEmpty()) sb.append('\n')
                    sb.append(lines[i].trimStart().removePrefix(">").trim())
                    i++
                }
                out.add(MdBlock.Quote(sb.toString()))
                continue
            }

            // 无序列表
            val bulletMatch = bulletRegex.find(trimmed)
            if (bulletMatch != null) {
                flushPara()
                out.add(MdBlock.Bullet(bulletMatch.groupValues[1].trim(), ordered = false, index = 0))
                i++
                continue
            }

            // 有序列表
            val orderedMatch = orderedRegex.find(trimmed)
            if (orderedMatch != null) {
                flushPara()
                out.add(
                    MdBlock.Bullet(
                        orderedMatch.groupValues[2].trim(),
                        ordered = true,
                        index = orderedMatch.groupValues[1].toIntOrNull() ?: 1
                    )
                )
                i++
                continue
            }

            // 空行 = 段落分隔
            if (trimmed.isBlank()) {
                flushPara(); i++; continue
            }

            // 普通行
            if (para.isNotEmpty()) para.append('\n')
            para.append(line.trim())
            i++
        }
        flushPara()
        return out.ifEmpty { listOf(MdBlock.Paragraph(src.trim())) }
    }
}
