package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data object HorizontalRule : MarkdownBlock
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
    data class BulletItem(val text: String, val indentLevel: Int = 0) : MarkdownBlock
    data class NumberedItem(val marker: String, val text: String, val indentLevel: Int = 0) : MarkdownBlock
    data class GrayLine(val text: String, val strikethrough: Boolean = false) : MarkdownBlock
    data class Table(
        val headers: List<String>,
        val alignments: List<TableAlign>,
        val rows: List<List<String>>
    ) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
}

enum class TableAlign { START, CENTER, END }

data class InlineRun(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val strikethrough: Boolean = false,
    val code: Boolean = false
)

private val HEADING_REGEX = Regex("^(#{1,3})\\s+(.+)$")
private val HR_REGEX = Regex("^(\\s*([-*_])\\s*){3,}$")
private val BULLET_REGEX = Regex("^(\\s*)([-*+•])\\s+(.+)$")
private val NUMBERED_REGEX = Regex("^(\\s*)(\\d+[.)])\\s+(.+)$")
private val TABLE_SEP_CELL_REGEX = Regex("^:?-{2,}:?$")

/**
 * Pure-Kotlin, streaming-safe block parser for assistant and character messages.
 * Handles bold, italic, gray-out lines (`// ...` or `~~...~~`), quotes (`> `),
 * bullets, numbered lists, GFM tables, headings, horizontal rules, and code fences.
 */
fun parseMarkdownBlocks(raw: String): List<MarkdownBlock> {
    if (raw.isEmpty()) return emptyList()
    val lines = raw.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val blocks = mutableListOf<MarkdownBlock>()
    val paragraphBuf = mutableListOf<String>()

    fun flushParagraph() {
        if (paragraphBuf.isNotEmpty()) {
            blocks.add(MarkdownBlock.Paragraph(paragraphBuf.joinToString("\n")))
            paragraphBuf.clear()
        }
    }

    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()

        if (trimmed.isEmpty()) {
            flushParagraph()
            i++
            continue
        }

        // Fenced code block (streaming-safe if closing fence hasn't arrived yet)
        if (trimmed.startsWith("```")) {
            flushParagraph()
            val lang = trimmed.removePrefix("```").trim()
            val codeLines = mutableListOf<String>()
            i++
            while (i < lines.size) {
                if (lines[i].trim().startsWith("```")) {
                    i++
                    break
                }
                codeLines.add(lines[i])
                i++
            }
            blocks.add(MarkdownBlock.CodeBlock(language = lang, code = codeLines.joinToString("\n")))
            continue
        }

        // GFM table: header line with '|' followed by separator line like |---|---|
        if (looksLikeTableRow(trimmed) && i + 1 < lines.size && isTableSeparatorLine(lines[i + 1].trim())) {
            flushParagraph()
            val headers = splitTableRow(trimmed)
            val alignments = splitTableRow(lines[i + 1].trim()).map { cell ->
                val c = cell.trim()
                when {
                    c.startsWith(':') && c.endsWith(':') -> TableAlign.CENTER
                    c.endsWith(':') -> TableAlign.END
                    else -> TableAlign.START
                }
            }
            i += 2
            val rows = mutableListOf<List<String>>()
            while (i < lines.size) {
                val rowTrimmed = lines[i].trim()
                if (rowTrimmed.isEmpty() || !looksLikeTableRow(rowTrimmed)) break
                rows.add(splitTableRow(rowTrimmed))
                i++
            }
            blocks.add(MarkdownBlock.Table(headers = headers, alignments = alignments, rows = rows))
            continue
        }

        // Horizontal rule
        if (HR_REGEX.matches(trimmed)) {
            flushParagraph()
            blocks.add(MarkdownBlock.HorizontalRule)
            i++
            continue
        }

        // Headings (#, ##, ###)
        val headingMatch = HEADING_REGEX.matchEntire(trimmed)
        if (headingMatch != null) {
            flushParagraph()
            blocks.add(
                MarkdownBlock.Heading(
                    level = headingMatch.groupValues[1].length,
                    text = headingMatch.groupValues[2].trim()
                )
            )
            i++
            continue
        }

        // Blockquote (> ...), merging consecutive quote lines
        if (trimmed.startsWith(">")) {
            flushParagraph()
            val quoteLines = mutableListOf<String>()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                quoteLines.add(lines[i].trim().removePrefix(">").removePrefix(" "))
                i++
            }
            blocks.add(MarkdownBlock.Quote(quoteLines.joinToString("\n")))
            continue
        }

        // Gray-out lines: explicit // comment/OOC line or full-line ~~gray~~
        if (trimmed.startsWith("//")) {
            flushParagraph()
            blocks.add(
                MarkdownBlock.GrayLine(
                    text = trimmed.removePrefix("//").trimStart(),
                    strikethrough = false
                )
            )
            i++
            continue
        }
        if (trimmed.length > 4 && trimmed.startsWith("~~") && trimmed.endsWith("~~") &&
            trimmed.indexOf("~~", startIndex = 2) == trimmed.length - 2
        ) {
            flushParagraph()
            blocks.add(
                MarkdownBlock.GrayLine(
                    text = trimmed.substring(2, trimmed.length - 2),
                    strikethrough = true
                )
            )
            i++
            continue
        }

        // Bullet list item (-, *, +, •)
        val bulletMatch = BULLET_REGEX.matchEntire(line)
        if (bulletMatch != null) {
            flushParagraph()
            val indent = (bulletMatch.groupValues[1].length / 2).coerceIn(0, 3)
            blocks.add(MarkdownBlock.BulletItem(text = bulletMatch.groupValues[3], indentLevel = indent))
            i++
            continue
        }

        // Numbered list item (1. / 1))
        val numberedMatch = NUMBERED_REGEX.matchEntire(line)
        if (numberedMatch != null) {
            flushParagraph()
            val indent = (numberedMatch.groupValues[1].length / 2).coerceIn(0, 3)
            blocks.add(
                MarkdownBlock.NumberedItem(
                    marker = numberedMatch.groupValues[2],
                    text = numberedMatch.groupValues[3],
                    indentLevel = indent
                )
            )
            i++
            continue
        }

        paragraphBuf.add(line)
        i++
    }

    flushParagraph()
    return blocks
}

private fun looksLikeTableRow(trimmed: String): Boolean {
    return trimmed.contains('|') && trimmed.length >= 2
}

private fun isTableSeparatorLine(trimmed: String): Boolean {
    if (!trimmed.contains('|')) return false
    val cells = splitTableRow(trimmed)
    return cells.isNotEmpty() && cells.all { TABLE_SEP_CELL_REGEX.matches(it.trim()) }
}

private fun splitTableRow(trimmed: String): List<String> {
    var inner = trimmed
    if (inner.startsWith('|')) inner = inner.substring(1)
    if (inner.endsWith('|') && !inner.endsWith("\\|")) inner = inner.substring(0, inner.length - 1)
    val result = mutableListOf<String>()
    val current = StringBuilder()
    var j = 0
    while (j < inner.length) {
        if (inner[j] == '\\' && j + 1 < inner.length && inner[j + 1] == '|') {
            current.append('|')
            j += 2
        } else if (inner[j] == '|') {
            result.add(current.toString().trim())
            current.clear()
            j++
        } else {
            current.append(inner[j])
            j++
        }
    }
    result.add(current.toString().trim())
    return result
}

/**
 * Pure-Kotlin inline parser supporting `***bold italic***`, `**bold**`, `__bold__`,
 * `*italic*`, `_italic_`, `~~strikethrough/gray~~`, and `` `code` ``.
 * Never throws or drops text on unclosed markers during streaming.
 */
fun parseInlineRuns(
    text: String,
    bold: Boolean = false,
    italic: Boolean = false,
    strikethrough: Boolean = false
): List<InlineRun> {
    if (text.isEmpty()) return emptyList()
    val runs = mutableListOf<InlineRun>()
    val plain = StringBuilder()

    fun flushPlain() {
        if (plain.isNotEmpty()) {
            runs.add(InlineRun(plain.toString(), bold = bold, italic = italic, strikethrough = strikethrough))
            plain.clear()
        }
    }

    var i = 0
    while (i < text.length) {
        // Inline code
        if (text[i] == '`') {
            val end = text.indexOf('`', i + 1)
            if (end > i + 1) {
                flushPlain()
                runs.add(
                    InlineRun(
                        text = text.substring(i + 1, end),
                        bold = bold,
                        italic = italic,
                        strikethrough = strikethrough,
                        code = true
                    )
                )
                i = end + 1
                continue
            }
        }

        // Bold + Italic (***...***)
        if (text.startsWith("***", i)) {
            val end = text.indexOf("***", i + 3)
            if (end > i + 3) {
                flushPlain()
                runs.addAll(parseInlineRuns(text.substring(i + 3, end), bold = true, italic = true, strikethrough = strikethrough))
                i = end + 3
                continue
            }
        }

        // Bold (**...** or __...__)
        if (text.startsWith("**", i) || text.startsWith("__", i)) {
            val marker = text.substring(i, i + 2)
            val end = text.indexOf(marker, i + 2)
            if (end > i + 2 && !text[i + 2].isWhitespace()) {
                flushPlain()
                runs.addAll(parseInlineRuns(text.substring(i + 2, end), bold = true, italic = italic, strikethrough = strikethrough))
                i = end + 2
                continue
            }
        }

        // Strikethrough / gray-out inline (~~...~~)
        if (text.startsWith("~~", i)) {
            val end = text.indexOf("~~", i + 2)
            if (end > i + 2) {
                flushPlain()
                runs.addAll(parseInlineRuns(text.substring(i + 2, end), bold = bold, italic = italic, strikethrough = true))
                i = end + 2
                continue
            }
        }

        // Italic (*...* or word-bounded _..._)
        if (text[i] == '*' && !text.startsWith("**", i)) {
            val end = findClosingSingleMarker(text, i + 1, '*')
            if (end > i + 1 && !text[i + 1].isWhitespace()) {
                flushPlain()
                runs.addAll(parseInlineRuns(text.substring(i + 1, end), bold = bold, italic = true, strikethrough = strikethrough))
                i = end + 1
                continue
            }
        }
        if (text[i] == '_' && !text.startsWith("__", i)) {
            val prevIsWord = i > 0 && text[i - 1].isLetterOrDigit()
            if (!prevIsWord) {
                val end = findClosingSingleMarker(text, i + 1, '_')
                val nextIsWord = end + 1 < text.length && text[end + 1].isLetterOrDigit()
                if (end > i + 1 && !text[i + 1].isWhitespace() && !nextIsWord) {
                    flushPlain()
                    runs.addAll(parseInlineRuns(text.substring(i + 1, end), bold = bold, italic = true, strikethrough = strikethrough))
                    i = end + 1
                    continue
                }
            }
        }

        plain.append(text[i])
        i++
    }

    flushPlain()
    return runs
}

private fun findClosingSingleMarker(text: String, startIndex: Int, marker: Char): Int {
    var j = startIndex
    while (j < text.length) {
        if (text[j] == marker) {
            val doubled = (j + 1 < text.length && text[j + 1] == marker)
            val prevSame = (j > startIndex && text[j - 1] == marker)
            if (!doubled && !prevSame && !text[j - 1].isWhitespace()) {
                return j
            }
        }
        j++
    }
    return -1
}

private fun buildStyledInline(
    raw: String,
    baseColor: Color,
    mutedItalicColor: Color,
    grayColor: Color,
    codeBgColor: Color,
    codeTextColor: Color
): AnnotatedString {
    val runs = parseInlineRuns(raw)
    return buildAnnotatedString {
        runs.forEach { run ->
            val start = length
            append(run.text)
            val spanStyle = when {
                run.code -> SpanStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.5.sp,
                    background = codeBgColor,
                    color = codeTextColor
                )
                run.strikethrough -> SpanStyle(
                    color = grayColor,
                    fontWeight = if (run.bold) FontWeight.SemiBold else null,
                    fontStyle = if (run.italic) FontStyle.Italic else null,
                    textDecoration = TextDecoration.LineThrough
                )
                run.bold && run.italic -> SpanStyle(
                    fontWeight = FontWeight.Bold,
                    fontStyle = FontStyle.Italic,
                    color = baseColor
                )
                run.bold -> SpanStyle(
                    fontWeight = FontWeight.Bold,
                    color = baseColor
                )
                run.italic -> SpanStyle(
                    fontStyle = FontStyle.Italic,
                    color = mutedItalicColor
                )
                else -> SpanStyle(color = baseColor)
            }
            addStyle(spanStyle, start = start, end = length)
        }
    }
}

@Composable
fun FormattedMessageText(
    text: String,
    color: Color,
    style: TextStyle,
    modifier: Modifier = Modifier,
    italicRoleplayTint: Boolean = true
) {
    val colorScheme = MaterialTheme.colorScheme
    val blocks = remember(text) { parseMarkdownBlocks(text) }

    val grayColor = color.copy(alpha = 0.56f)
    val mutedItalicColor = if (italicRoleplayTint) color.copy(alpha = 0.78f) else color
    val codeBgColor = colorScheme.surfaceContainerHighest.copy(alpha = 0.85f)
    val codeTextColor = colorScheme.onSurface
    val quoteAccent = colorScheme.primary
    val quoteBg = colorScheme.surfaceContainerHighest.copy(alpha = 0.55f)

    if (blocks.isEmpty()) {
        Text(text = text, color = color, style = style, modifier = modifier)
        return
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Heading -> {
                    val baseSp = if (style.fontSize.isSpecified) style.fontSize.value else 16f
                    val headingScale = when (block.level) {
                        1 -> 1.30f
                        2 -> 1.16f
                        else -> 1.06f
                    }
                    val headingSp = (baseSp * headingScale).sp
                    val headingStyle = when (block.level) {
                        1 -> MaterialTheme.typography.titleLarge.copy(fontSize = headingSp, lineHeight = (baseSp * headingScale * 1.25f).sp, fontWeight = FontWeight.Bold)
                        2 -> MaterialTheme.typography.titleMedium.copy(fontSize = headingSp, lineHeight = (baseSp * headingScale * 1.25f).sp, fontWeight = FontWeight.Bold)
                        else -> MaterialTheme.typography.titleSmall.copy(fontSize = headingSp, lineHeight = (baseSp * headingScale * 1.25f).sp, fontWeight = FontWeight.Bold)
                    }
                    val annotated = remember(block.text, color, grayColor, mutedItalicColor, codeBgColor, codeTextColor) {
                        buildStyledInline(block.text, color, mutedItalicColor, grayColor, codeBgColor, codeTextColor)
                    }
                    Text(
                        text = annotated,
                        style = headingStyle,
                        color = color,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }

                MarkdownBlock.HorizontalRule -> {
                    HorizontalDivider(
                        thickness = 1.dp,
                        color = colorScheme.outlineVariant,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }

                is MarkdownBlock.CodeBlock -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = colorScheme.surfaceContainerLowest,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(0.5.dp, colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                    ) {
                        Column {
                            if (block.language.isNotBlank()) {
                                Text(
                                    text = block.language.lowercase(),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(colorScheme.surfaceContainerHighest.copy(alpha = 0.6f))
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(10.dp)
                            ) {
                                val codeSp = if (style.fontSize.isSpecified) (style.fontSize.value * 0.84f).coerceIn(11f, 20f).sp else 13.sp
                                Text(
                                    text = block.code,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = codeSp,
                                    lineHeight = (codeSp.value * 1.38f).sp,
                                    color = colorScheme.onSurface
                                )
                            }
                        }
                    }
                }

                is MarkdownBlock.Quote -> {
                    val annotated = remember(block.text, color, grayColor, mutedItalicColor, codeBgColor, codeTextColor) {
                        buildStyledInline(block.text, color.copy(alpha = 0.88f), mutedItalicColor, grayColor, codeBgColor, codeTextColor)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .clip(RoundedCornerShape(8.dp))
                            .background(quoteBg)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.5.dp)
                                .fillMaxHeight()
                                .background(quoteAccent)
                        )
                        Text(
                            text = annotated,
                            style = style.copy(fontStyle = FontStyle.Italic),
                            color = color.copy(alpha = 0.88f),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                        )
                    }
                }

                is MarkdownBlock.GrayLine -> {
                    val lineStyle = if (block.strikethrough) {
                        style.copy(textDecoration = TextDecoration.LineThrough)
                    } else {
                        style
                    }
                    val annotated = remember(block.text, grayColor, codeBgColor, codeTextColor) {
                        buildStyledInline(block.text, grayColor, grayColor, grayColor, codeBgColor, codeTextColor)
                    }
                    Text(
                        text = annotated,
                        style = lineStyle,
                        color = grayColor
                    )
                }

                is MarkdownBlock.BulletItem -> {
                    val annotated = remember(block.text, color, grayColor, mutedItalicColor, codeBgColor, codeTextColor) {
                        buildStyledInline(block.text, color, mutedItalicColor, grayColor, codeBgColor, codeTextColor)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (block.indentLevel * 12).dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = "•",
                            style = style.copy(fontWeight = FontWeight.Bold),
                            color = colorScheme.primary
                        )
                        Text(
                            text = annotated,
                            style = style,
                            color = color,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is MarkdownBlock.NumberedItem -> {
                    val annotated = remember(block.text, color, grayColor, mutedItalicColor, codeBgColor, codeTextColor) {
                        buildStyledInline(block.text, color, mutedItalicColor, grayColor, codeBgColor, codeTextColor)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (block.indentLevel * 12).dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = block.marker,
                            style = style.copy(fontWeight = FontWeight.SemiBold),
                            color = colorScheme.primary
                        )
                        Text(
                            text = annotated,
                            style = style,
                            color = color,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is MarkdownBlock.Table -> {
                    MarkdownTableView(
                        table = block,
                        baseColor = color,
                        grayColor = grayColor,
                        mutedItalicColor = mutedItalicColor,
                        codeBgColor = codeBgColor,
                        codeTextColor = codeTextColor,
                        baseFontSize = if (style.fontSize.isSpecified) style.fontSize else 15.sp
                    )
                }

                is MarkdownBlock.Paragraph -> {
                    val annotated = remember(block.text, color, grayColor, mutedItalicColor, codeBgColor, codeTextColor) {
                        buildStyledInline(block.text, color, mutedItalicColor, grayColor, codeBgColor, codeTextColor)
                    }
                    Text(
                        text = annotated,
                        style = style,
                        color = color
                    )
                }
            }
        }
    }
}

/**
 * Computes consistent per-column widths (in integer dp values) shared across the header and every
 * data row so columns always align cleanly regardless of cell content length.
 */
fun computeTableColumnWidthsDp(
    table: MarkdownBlock.Table,
    fontScale: Float = 1.0f,
    minWidthDp: Int = 84,
    maxWidthDp: Int = 260
): List<Int> {
    val colCount = maxOf(
        table.headers.size,
        table.rows.maxOfOrNull { it.size } ?: 0
    ).coerceAtLeast(1)
    val safeScale = fontScale.coerceIn(0.75f, 1.6f)
    val pxPerChar = 7.4f * safeScale
    return (0 until colCount).map { col ->
        val headerLen = table.headers.getOrNull(col)?.length ?: 0
        val maxRowLen = table.rows.maxOfOrNull { row -> row.getOrNull(col)?.length ?: 0 } ?: 0
        val maxLen = maxOf(headerLen, maxRowLen)
        val estimated = (maxLen * pxPerChar + 28f * safeScale).toInt()
        estimated.coerceIn(minWidthDp, maxWidthDp)
    }
}

/**
 * Formats a parsed markdown table back to clean pipe-delimited Markdown for clipboard copy.
 */
fun formatTableAsMarkdown(table: MarkdownBlock.Table): String {
    val colCount = maxOf(
        table.headers.size,
        table.rows.maxOfOrNull { it.size } ?: 0
    ).coerceAtLeast(1)
    fun padRow(cells: List<String>) =
        (0 until colCount).joinToString(" | ", prefix = "| ", postfix = " |") { i ->
            cells.getOrNull(i).orEmpty()
        }
    val sep = (0 until colCount).joinToString(" | ", prefix = "| ", postfix = " |") { i ->
        when (table.alignments.getOrNull(i)) {
            TableAlign.CENTER -> ":---:"
            TableAlign.END -> "---:"
            else -> "---"
        }
    }
    return buildString {
        appendLine(padRow(table.headers))
        appendLine(sep)
        table.rows.forEach { appendLine(padRow(it)) }
    }.trimEnd()
}

@Composable
private fun MarkdownTableView(
    table: MarkdownBlock.Table,
    baseColor: Color,
    grayColor: Color,
    mutedItalicColor: Color,
    codeBgColor: Color,
    codeTextColor: Color,
    baseFontSize: TextUnit
) {
    val colorScheme = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    var showFullViewer by remember { mutableStateOf(false) }
    var copiedFeedback by remember { mutableStateOf(false) }

    val colCount = maxOf(
        table.headers.size,
        table.rows.maxOfOrNull { it.size } ?: 0
    ).coerceAtLeast(1)
    val baseSp = if (baseFontSize.isSpecified) baseFontSize.value else 16f
    val cellSp = (baseSp * 0.85f).coerceIn(11f, 21f)
    val scale = cellSp / 13.5f
    val colWidths = remember(table, cellSp) {
        computeTableColumnWidthsDp(table, fontScale = scale, minWidthDp = 82, maxWidthDp = 240).map { it.dp }
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .border(0.75.dp, colorScheme.outlineVariant, RoundedCornerShape(10.dp))
    ) {
        Column {
            // Compact toolbar showing dimensions + Copy + Expand Full Table
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colorScheme.surfaceContainerHighest.copy(alpha = 0.72f))
                    .padding(start = 10.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Table • ${colCount}×${table.rows.size} • scroll ↔",
                    style = MaterialTheme.typography.labelSmall,
                    color = colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(formatTableAsMarkdown(table)))
                            copiedFeedback = true
                        },
                        modifier = Modifier.testTag("table_copy_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = if (copiedFeedback) "Table copied" else "Copy table as Markdown",
                            tint = if (copiedFeedback) colorScheme.primary else colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    IconButton(
                        onClick = { showFullViewer = true },
                        modifier = Modifier.testTag("table_expand_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInFull,
                            contentDescription = "Open full table view",
                            tint = colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = colorScheme.outlineVariant)

            // Horizontally scrollable table grid with synchronized fixed column widths
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                MarkdownTableGrid(
                    table = table,
                    colWidths = colWidths,
                    cellFontSize = cellSp.sp,
                    baseColor = baseColor,
                    grayColor = grayColor,
                    mutedItalicColor = mutedItalicColor,
                    codeBgColor = codeBgColor,
                    codeTextColor = codeTextColor
                )
            }
        }
    }

    if (showFullViewer) {
        FullTableViewerDialog(
            table = table,
            baseFontSize = baseFontSize,
            onDismiss = { showFullViewer = false }
        )
    }
}

@Composable
private fun MarkdownTableGrid(
    table: MarkdownBlock.Table,
    colWidths: List<Dp>,
    cellFontSize: TextUnit,
    baseColor: Color,
    grayColor: Color,
    mutedItalicColor: Color,
    codeBgColor: Color,
    codeTextColor: Color
) {
    val colorScheme = MaterialTheme.colorScheme
    val colCount = colWidths.size
    val lineHeight = if (cellFontSize.isSpecified) (cellFontSize.value * 1.32f).sp else 18.sp

    Column {
        // Header row
        Row(
            modifier = Modifier
                .height(IntrinsicSize.Min)
                .background(colorScheme.surfaceContainerHighest)
        ) {
            for (c in 0 until colCount) {
                if (c > 0) {
                    Box(
                        modifier = Modifier
                            .width(0.5.dp)
                            .fillMaxHeight()
                            .background(colorScheme.outlineVariant)
                    )
                }
                val cellText = table.headers.getOrNull(c).orEmpty()
                val align = when (table.alignments.getOrNull(c)) {
                    TableAlign.CENTER -> TextAlign.Center
                    TableAlign.END -> TextAlign.End
                    else -> TextAlign.Start
                }
                val annotated = remember(cellText, baseColor, grayColor, mutedItalicColor, codeBgColor, codeTextColor) {
                    buildStyledInline(cellText, baseColor, mutedItalicColor, grayColor, codeBgColor, codeTextColor)
                }
                Text(
                    text = annotated,
                    fontSize = cellFontSize,
                    lineHeight = lineHeight,
                    fontWeight = FontWeight.Bold,
                    color = baseColor,
                    textAlign = align,
                    modifier = Modifier
                        .width(colWidths[c])
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }
        }

        // Data rows
        table.rows.forEachIndexed { rIdx, rowCells ->
            HorizontalDivider(thickness = 0.5.dp, color = colorScheme.outlineVariant)
            Row(
                modifier = Modifier
                    .height(IntrinsicSize.Min)
                    .background(
                        if (rIdx % 2 == 1) colorScheme.surfaceContainerHighest.copy(alpha = 0.35f)
                        else Color.Transparent
                    )
            ) {
                for (c in 0 until colCount) {
                    if (c > 0) {
                        Box(
                            modifier = Modifier
                                .width(0.5.dp)
                                .fillMaxHeight()
                                .background(colorScheme.outlineVariant.copy(alpha = 0.7f))
                        )
                    }
                    val cellText = rowCells.getOrNull(c).orEmpty()
                    val align = when (table.alignments.getOrNull(c)) {
                        TableAlign.CENTER -> TextAlign.Center
                        TableAlign.END -> TextAlign.End
                        else -> TextAlign.Start
                    }
                    val annotated = remember(cellText, baseColor, grayColor, mutedItalicColor, codeBgColor, codeTextColor) {
                        buildStyledInline(cellText, baseColor, mutedItalicColor, grayColor, codeBgColor, codeTextColor)
                    }
                    Text(
                        text = annotated,
                        fontSize = cellFontSize,
                        lineHeight = lineHeight,
                        color = baseColor,
                        textAlign = align,
                        modifier = Modifier
                            .width(colWidths[c])
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun FullTableViewerDialog(
    table: MarkdownBlock.Table,
    baseFontSize: TextUnit,
    onDismiss: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    val baseSp = if (baseFontSize.isSpecified) baseFontSize.value else 16f
    val cellSp = (baseSp * 0.92f).coerceIn(13f, 22f)
    val scale = cellSp / 13.5f
    val colWidths = remember(table, cellSp) {
        computeTableColumnWidthsDp(table, fontScale = scale, minWidthDp = 104, maxWidthDp = 360).map { it.dp }
    }
    val baseColor = colorScheme.onSurface

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colorScheme.surface,
            tonalElevation = 4.dp,
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp)
                .testTag("full_table_viewer_dialog")
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colorScheme.surfaceContainerHigh)
                        .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Full Table View",
                            style = MaterialTheme.typography.titleMedium,
                            color = colorScheme.onSurface
                        )
                        Text(
                            text = "${colWidths.size} columns × ${table.rows.size} rows • drag to pan",
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(formatTableAsMarkdown(table)))
                                copied = true
                            },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (copied) "Copied" else "Copy")
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("full_table_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Close full table view"
                            )
                        }
                    }
                }
                HorizontalDivider(color = colorScheme.outlineVariant)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = colorScheme.surfaceContainerLow,
                        modifier = Modifier.border(0.75.dp, colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                    ) {
                        MarkdownTableGrid(
                            table = table,
                            colWidths = colWidths,
                            cellFontSize = cellSp.sp,
                            baseColor = baseColor,
                            grayColor = baseColor.copy(alpha = 0.56f),
                            mutedItalicColor = baseColor.copy(alpha = 0.80f),
                            codeBgColor = colorScheme.surfaceContainerHighest,
                            codeTextColor = baseColor
                        )
                    }
                }
            }
        }
    }
}
