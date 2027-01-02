package com.example

import com.example.engine.FastBM25
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FastBM25Test {

    @Test
    fun chunkTextCreatesOverlappingWindowsAndPreservesContent() {
        val longText = (1..12).joinToString(" ") { i ->
            "Sentence number $i describes hardware specifications, display brightness, and thermal efficiency in detail."
        }
        val chunks = FastBM25.chunkText(longText, windowChars = 320, overlapChars = 90)
        assertTrue("Expected multiple chunks, got ${chunks.size}", chunks.size >= 3)
        assertTrue(chunks.all { it.length <= 340 })
        // Overlapping boundary sentence should appear in consecutive chunks
        assertTrue(
            "Expected overlap between chunk 0 and chunk 1",
            chunks[0].split(". ").lastOrNull()?.take(18)?.let { chunks[1].contains(it) } == true
        )
    }

    @Test
    fun bm25SelectsDeepSpecsAndPlotChunksOverIntroFluff() {
        val intro = List(6) {
            "This article reviews consumer electronics announcements from earlier trade shows and industry commentary about marketing strategy."
        }.joinToString(" ")
        val targetSpec = "Battery capacity is 5000 mAh with 45W charging, retail launch price starts at $1299, and chassis weight is 218g."
        val targetPlot = "In the Crawl Space scene, Walter White desperately searches for his hidden money beneath the house before breaking into manic laughter when Skyler reveals she gave it to Ted."
        val filler = List(5) {
            "Readers can browse related lifestyle features, weekend editorials, and general community polls on unrelated topics."
        }.joinToString(" ")

        val specPage = "$intro $targetSpec $filler"
        val pickedSpec = FastBM25.selectTopChunks(specPage, "price battery weight", maxChunks = 2, windowChars = 420, overlapChars = 80)
        assertTrue(pickedSpec.any { it.contains("5000 mAh") && it.contains("218g") && it.contains("$1299") })

        val plotPage = "$intro $targetPlot $filler"
        val pickedPlot = FastBM25.selectTopChunks(plotPage, "Breaking Bad crawl space scene ending", maxChunks = 2, windowChars = 420, overlapChars = 80)
        assertTrue(pickedPlot.any { it.contains("Crawl Space") && it.contains("Walter White") })
    }

    @Test
    fun sanitizeNumbersForFp16ExpandsUnitsAndRemovesUnitCommas() {
        val input = "Battery is 5k mAh (or 5,500 mAh max), peak brightness 2,400 nits, storage 1,024 GB, launch price $1,299, weighing 5.5k g? No, 218g."
        val cleaned = FastBM25.sanitizeNumbersForFp16(input)
        assertTrue(cleaned.contains("5000 mAh"))
        assertTrue(cleaned.contains("5500 mAh"))
        assertTrue(cleaned.contains("2400 nits"))
        assertTrue(cleaned.contains("1024 GB"))
        assertTrue(cleaned.contains("$1299"))
        assertTrue(cleaned.contains("218g"))
        assertFalse(cleaned.contains("5k mAh"))
        assertFalse(cleaned.contains("5,500 mAh"))
        assertFalse(cleaned.contains("$1,299"))
        assertEquals("Release date: 12 Mar 2026.", FastBM25.sanitizeNumbersForFp16("Release date: 12 Mar 2026."))
    }
}
