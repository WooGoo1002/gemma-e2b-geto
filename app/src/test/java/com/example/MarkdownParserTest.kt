package com.example

import com.example.ui.components.MarkdownBlock
import com.example.ui.components.TableAlign
import com.example.ui.components.computeTableColumnWidthsDp
import com.example.ui.components.formatTableAsMarkdown
import com.example.ui.components.parseInlineRuns
import com.example.ui.components.parseMarkdownBlocks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {

    @Test
    fun parsesAllSupportedBlockTypes() {
        val sample = """
            # Benchmark Summary
            
            Here is a quick recap:
            
            > Memory bandwidth sets the decode ceiling.
            > Cache hits help prefill.
            
            // out-of-character muted note
            ~~crossed out old line~~
            
            - First bullet
            * Second bullet
            1. Step one
            2. Step two
            
            | Backend | Prefill | Decode |
            |:--------|:-------:|-------:|
            | CPU 4T  | 150 t/s | 15 t/s |
            | GPU     | 400 t/s | 10 t/s |
            
            ```kotlin
            val fast = true
            ```
        """.trimIndent()

        val blocks = parseMarkdownBlocks(sample)
        assertTrue(blocks[0] is MarkdownBlock.Heading)
        assertEquals(1, (blocks[0] as MarkdownBlock.Heading).level)
        assertEquals("Benchmark Summary", (blocks[0] as MarkdownBlock.Heading).text)

        assertTrue(blocks.any { it is MarkdownBlock.Paragraph })

        val quote = blocks.filterIsInstance<MarkdownBlock.Quote>().single()
        assertTrue(quote.text.contains("Memory bandwidth"))
        assertTrue(quote.text.contains("Cache hits help prefill."))

        val grayLines = blocks.filterIsInstance<MarkdownBlock.GrayLine>()
        assertEquals(2, grayLines.size)
        assertEquals("out-of-character muted note", grayLines[0].text)
        assertFalse(grayLines[0].strikethrough)
        assertEquals("crossed out old line", grayLines[1].text)
        assertTrue(grayLines[1].strikethrough)

        assertEquals(2, blocks.filterIsInstance<MarkdownBlock.BulletItem>().size)
        assertEquals(2, blocks.filterIsInstance<MarkdownBlock.NumberedItem>().size)

        val table = blocks.filterIsInstance<MarkdownBlock.Table>().single()
        assertEquals(listOf("Backend", "Prefill", "Decode"), table.headers)
        assertEquals(listOf(TableAlign.START, TableAlign.CENTER, TableAlign.END), table.alignments)
        assertEquals(2, table.rows.size)
        assertEquals("150 t/s", table.rows[0][1])

        val code = blocks.filterIsInstance<MarkdownBlock.CodeBlock>().single()
        assertEquals("kotlin", code.language)
        assertEquals("val fast = true", code.code)
    }

    @Test
    fun parsesInlineBoldItalicCodeAndStrikethrough() {
        val runs = parseInlineRuns("Normal **bold** *italic* ***both*** ~~muted~~ `code`")
        assertTrue(runs.any { it.text == "bold" && it.bold && !it.italic })
        assertTrue(runs.any { it.text == "italic" && it.italic && !it.bold })
        assertTrue(runs.any { it.text == "both" && it.bold && it.italic })
        assertTrue(runs.any { it.text == "muted" && it.strikethrough })
        assertTrue(runs.any { it.text == "code" && it.code })
    }

    @Test
    fun handlesUnclosedStreamingMarkersGracefully() {
        val partial = "Hello **streaming *text\n```kotlin\nval x = 1"
        val blocks = parseMarkdownBlocks(partial)
        assertEquals(2, blocks.size)
        assertTrue(blocks[0] is MarkdownBlock.Paragraph)
        val runs = parseInlineRuns((blocks[0] as MarkdownBlock.Paragraph).text)
        assertEquals("Hello **streaming *text", runs.joinToString("") { it.text })
        val code = blocks[1] as MarkdownBlock.CodeBlock
        assertEquals("kotlin", code.language)
        assertEquals("val x = 1", code.code)
    }

    @Test
    fun computesAlignedTableWidthsAndFormatsMarkdown() {
        val table = MarkdownBlock.Table(
            headers = listOf("ID", "Character Notes", "HP"),
            alignments = listOf(TableAlign.START, TableAlign.START, TableAlign.END),
            rows = listOf(
                listOf("1", "Short", "100"),
                listOf("2", "Carries a weathered silver lantern and an old brass key", "85")
            )
        )
        val widthsNormal = computeTableColumnWidthsDp(table, fontScale = 1.0f, minWidthDp = 82, maxWidthDp = 240)
        val widthsLarge = computeTableColumnWidthsDp(table, fontScale = 1.35f, minWidthDp = 82, maxWidthDp = 260)
        assertEquals(3, widthsNormal.size)
        assertEquals(82, widthsNormal[0]) // clamped min width for short column
        assertEquals(240, widthsNormal[1]) // clamped max width for wide column
        assertTrue(widthsLarge[1] >= widthsNormal[1])

        val md = formatTableAsMarkdown(table)
        assertTrue(md.contains("| ID | Character Notes | HP |"))
        assertTrue(md.contains("| --- | --- | ---: |"))
        assertTrue(md.contains("silver lantern"))
    }
}
