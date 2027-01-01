package com.example

import android.net.Uri
import com.example.data.local.CharacterCardEntity
import com.example.util.CharacterFolderScanner
import com.example.util.FolderCardEntry
import com.example.util.FolderCardSort
import com.example.util.TokenBudgetStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CharacterFolderScannerTest {

    @Test
    fun classifyTokenBudgetMatchesContextCapThresholds() {
        assertEquals(
            TokenBudgetStatus.OK,
            CharacterFolderScanner.classifyTokenBudget(800, 200, maxContextTokens = 4096)
        )
        assertEquals(
            TokenBudgetStatus.NEAR_CAP,
            CharacterFolderScanner.classifyTokenBudget(1800, 300, maxContextTokens = 4096)
        )
        assertEquals(
            TokenBudgetStatus.OVER_CAP,
            CharacterFolderScanner.classifyTokenBudget(2700, 400, maxContextTokens = 4096)
        )
        assertEquals(
            51,
            CharacterFolderScanner.computePercentOfContext(2100, 4096)
        )
    }

    @Test
    fun estimateCardTokensAndSortEntriesWorkAsExpected() {
        val smallCard = CharacterCardEntity(
            id = "c1",
            name = "Aoi",
            description = "Cheerful barista.",
            firstMes = "Hey there!"
        )
        val largeCard = CharacterCardEntity(
            id = "c2",
            name = "Valerius",
            description = "Ancient archivist who catalogs every treatise across seven empires. ".repeat(30),
            firstMes = "You step inside the vaulted hall. ".repeat(10)
        )
        val (smallDef, smallGreet) = CharacterFolderScanner.estimateCardTokens(smallCard, "Sam")
        val (largeDef, largeGreet) = CharacterFolderScanner.estimateCardTokens(largeCard, "Sam")
        assertTrue(smallDef > 0)
        assertTrue(smallGreet > 0)
        assertTrue(largeDef > smallDef)
        assertTrue(largeGreet > smallGreet)

        val e1 = FolderCardEntry(
            documentUri = Uri.parse("content://test/1"),
            fileName = "valerius.png",
            name = "Valerius",
            descriptionSnippet = "Ancient archivist",
            tags = listOf("lore", "fantasy"),
            definitionTokens = largeDef,
            greetingTokens = largeGreet,
            totalTokens = largeDef + largeGreet,
            maxContextTokens = 2048,
            percentOfContext = CharacterFolderScanner.computePercentOfContext(largeDef + largeGreet, 2048),
            status = CharacterFolderScanner.classifyTokenBudget(largeDef, largeGreet, 2048),
            formatLabel = "PNG",
            hasAvatar = true
        )
        val e2 = FolderCardEntry(
            documentUri = Uri.parse("content://test/2"),
            fileName = "aoi.json",
            name = "Aoi",
            descriptionSnippet = "Cheerful barista",
            tags = listOf("slice"),
            definitionTokens = smallDef,
            greetingTokens = smallGreet,
            totalTokens = smallDef + smallGreet,
            maxContextTokens = 2048,
            percentOfContext = CharacterFolderScanner.computePercentOfContext(smallDef + smallGreet, 2048),
            status = CharacterFolderScanner.classifyTokenBudget(smallDef, smallGreet, 2048),
            formatLabel = "JSON",
            hasAvatar = false
        )

        val byLowTok = CharacterFolderScanner.filterAndSort(listOf(e1, e2), "", FolderCardSort.TOKENS_ASC)
        assertEquals(listOf("Aoi", "Valerius"), byLowTok.map { it.name })

        val byHighTok = CharacterFolderScanner.filterAndSort(listOf(e1, e2), "", FolderCardSort.TOKENS_DESC)
        assertEquals(listOf("Valerius", "Aoi"), byHighTok.map { it.name })

        val filtered = CharacterFolderScanner.filterAndSort(listOf(e1, e2), "barista", FolderCardSort.NAME_ASC)
        assertEquals(listOf("Aoi"), filtered.map { it.name })
    }
}
