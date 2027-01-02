package com.example

import com.example.data.local.CharacterCardEntity
import com.example.engine.CardCondenseField
import com.example.engine.CondenseLevel
import com.example.engine.ContextCondenser
import com.example.engine.MicroWebSearch
import com.example.model.SearchSmartSettings
import com.example.model.WebSourceRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextCondenserTest {

    @Test
    fun shortenedCardNameKeepsCleanTitleAndAddsShortenTag() {
        assertEquals("Mira", ContextCondenser.makeShortenedCardName("Mira"))
        assertEquals("Mira", ContextCondenser.makeShortenedCardName("Mira (Short)"))
        assertEquals("Character", ContextCondenser.makeShortenedCardName("  "))
        assertEquals("shorten", ContextCondenser.addShortenedTag(""))
        assertEquals("noir, mystery, shorten", ContextCondenser.addShortenedTag("noir, mystery"))
        assertEquals("noir, Shorten", ContextCondenser.addShortenedTag("noir, Shorten"))
    }

    @Test
    fun shortenPlanSkipsTinyFieldsAndRespectsGreetingToggle() {
        val longText = "An exiled royal cartographer who maps subterranean ruins using brass astrolabes and keeps secrets in ciphered ink. ".repeat(4)
        val card = CharacterCardEntity(
            id = "c1",
            name = "Orin",
            description = longText,
            personality = "Stoic, observant",
            scenario = longText,
            firstMes = longText,
            mesExample = "<START>\n{{user}}: Hi\n{{char}}: " + longText
        )

        val defaultPlan = ContextCondenser.buildCardShortenPlan(card, includeGreetingAndExamples = false)
        assertEquals(listOf(CardCondenseField.DESCRIPTION, CardCondenseField.SCENARIO), defaultPlan.map { it.field })

        val fullPlan = ContextCondenser.buildCardShortenPlan(card, includeGreetingAndExamples = true)
        assertTrue(fullPlan.any { it.field == CardCondenseField.FIRST_MES })
        assertTrue(fullPlan.any { it.field == CardCondenseField.MES_EXAMPLE })
    }

    @Test
    fun sanitizeAndAcceptGuardProtectQualityAndPreventBloat() {
        val raw = """
            ```markdown
            Here is the shortened description:
            "Exiled cartographer; maps ruins with brass astrolabe; keeps ciphered secrets."
            ```
        """.trimIndent()
        val cleaned = ContextCondenser.sanitizeCondensedOutput(raw)
        assertEquals("Exiled cartographer; maps ruins with brass astrolabe; keeps ciphered secrets.", cleaned)

        val longOriginal = "She is a very tall, extraordinarily observant and quietly intense former archivist who spent twelve long years studying old maps in the flooded library under the palace.".repeat(2)
        assertTrue(ContextCondenser.shouldAcceptCondensedField(longOriginal, "Tall, observant ex-archivist; 12y studying maps in flooded palace library."))
        assertFalse(ContextCondenser.shouldAcceptCondensedField(longOriginal, longOriginal + " Extra words."))
        assertFalse(ContextCondenser.shouldAcceptCondensedField(longOriginal, "   "))
        assertFalse(ContextCondenser.shouldAcceptCondensedField(longOriginal, "Short."))
    }

    @Test
    fun chunkLongTextSplitsLargeProseWithinBudget() {
        val para = "Sentence one describes the harbor at dusk. Sentence two notes the lantern signals. ".repeat(20)
        val full = "$para\n\n$para"
        val chunks = ContextCondenser.chunkLongText(full, maxChunkChars = 1000)
        assertTrue(chunks.size >= 3)
        assertTrue(chunks.all { it.length <= 1050 })
    }

    @Test
    fun buildShortenedCardCopyPreservesMetadataAndOriginal() {
        val original = CharacterCardEntity(
            id = "orig-1",
            name = "Vesper",
            description = "Very long original description...",
            personality = "Witty",
            tagsCsv = "noir, mystery",
            temperatureOverride = 0.85f,
            activeSessionId = "sess-9"
        )
        val copy = ContextCondenser.buildShortenedCardCopy(
            original = original,
            updatedFields = mapOf(CardCondenseField.DESCRIPTION to "Compact desc."),
            newId = "copy-1",
            newAvatarPath = "/tmp/copy-1.png",
            beforeTokens = 900,
            afterTokens = 480
        )
        assertEquals("copy-1", copy.id)
        assertEquals("Vesper", copy.name)
        assertEquals("Compact desc.", copy.description)
        assertEquals("Witty", copy.personality)
        assertEquals("noir, mystery, shorten", copy.tagsCsv)
        assertTrue(copy.isShortened)
        assertEquals(0.85f, copy.temperatureOverride ?: 0f, 0.001f)
        assertNull(copy.activeSessionId)
        assertTrue(copy.creatorNotes.contains("900 → ~480 tok"))
        // Original untouched
        assertEquals("Very long original description...", original.description)
    }

    @Test
    fun webEvidenceCondenserEnforcesValidCitationsAndTokenSavings() {
        val sources = listOf(
            WebSourceRef(1, "Source A", "https://a.example/1", "a.example", "Alpha fact."),
            WebSourceRef(2, "Source B", "https://b.example/2", "b.example", "Beta fact.")
        )
        val validOut = """
            Here is the condensed evidence:
            - [1] Alpha released in May 2026 at $199.
            - [2] Beta matches Alpha battery but weighs 20g less.
        """.trimIndent()
        val finalized = ContextCondenser.finalizeCondensedWebEvidence(
            rawModelOutput = validOut,
            query = "alpha vs beta",
            todayLabel = "1 Jan 2027",
            sources = sources,
            rawTokens = 260
        )
        assertNotNull(finalized)
        assertTrue(finalized!!.contains("[1] Alpha released"))
        assertTrue(finalized.contains("[2] Beta matches"))
        assertTrue(finalized.contains("<source id=\"1\" type=\"web_excerpt\">"))
        assertTrue(finalized.contains("</source>"))

        // Reject hallucinated citation indices like [99]
        val hallucinated = "[99] Totally made up source claim."
        assertNull(
            ContextCondenser.finalizeCondensedWebEvidence(
                rawModelOutput = hallucinated,
                query = "alpha",
                todayLabel = "1 Jan 2027",
                sources = sources,
                rawTokens = 260
            )
        )
    }

    @Test
    fun searchSmartSettingsExpandRawPoolAndMicroWebSearchSupportsLargeBudget() {
        val cfg = SearchSmartSettings(tokenBudget = 1400, smartCondenseEnabled = true, deepPageFetchEnabled = true)
        assertEquals(1400, cfg.safeTokenBudget)
        assertTrue(cfg.effectiveRawPoolBudget in 1800..2200)

        // Regression: budgets > 2020 (presets 2200 & 3000) must never crash coerceIn
        for (budget in listOf(SearchSmartSettings.MIN_TOKEN_BUDGET) + SearchSmartSettings.BUDGET_PRESETS) {
            val c = SearchSmartSettings(tokenBudget = budget, smartCondenseEnabled = true)
            assertTrue("Raw pool for $budget must be >= $budget", c.effectiveRawPoolBudget >= budget)
            assertTrue("Raw pool for $budget must stay <= 3600", c.effectiveRawPoolBudget <= 3600)
        }

        val topics = listOf(
            "superconducting magnets achieved stable torus confinement",
            "tritium breeding blankets tested lithium ceramic pellets",
            "laser ignition array delivered peak megajoule burst",
            "divertor tungsten plates resisted extreme thermal exhaust",
            "cryogenic helium cooling loop dropped coil resistance",
            "gyrotron microwave heaters raised core electron density",
            "neutral beam injectors accelerated deuterium ions rapidly",
            "machine learning plasma control avoided edge instabilities",
            "tokamak vacuum vessel weld passed leak inspection",
            "stellarator twisted coils eliminated inductive current pulses",
            "neutron shielding concrete reduced ambient gamma flux",
            "capacitor banks synchronized nanosecond discharge timing",
            "beryllium wall armor swapped for molybdenum tiles",
            "diagnostic bolometers mapped radiative loss profiles",
            "pellet fueling gun replenished central hydrogen density",
            "private consortium signed grid interconnection agreement",
            "interferometer optics tracked real-time phase shifts",
            "regulatory licensing board approved experimental containment"
        )
        val hits = topics.mapIndexed { i, desc ->
            MicroWebSearch.RawSearchHit(
                title = "Fusion Report ${i + 1}",
                url = "https://source${i + 1}.example/article",
                snippet = "Fusion reactor milestone in 2026: $desc (${100 + i} MW output)."
            )
        }
        val bundle = MicroWebSearch.distillHits("fusion reactor milestone 2026", hits, tokenBudget = 2200)
        assertTrue(bundle.hasEvidence)
        assertTrue("Expected >= 9 sources, got ${bundle.sources.size}", bundle.sources.size >= 9)
        assertTrue("Expected <= 2250 tokens, got ${bundle.estimatedTokens}", bundle.estimatedTokens <= 2250)
    }

    @Test
    fun shortenCardPromptsMentionTargetAndMacros() {
        val sys = ContextCondenser.buildCardCondenseSystemPrompt(
            field = CardCondenseField.DESCRIPTION,
            level = CondenseLevel.TIGHT,
            keepMacros = listOf("{{char}}", "{{user}}")
        )
        assertTrue(sys.contains("{{char}}"))
        assertTrue(sys.contains("{{user}}"))
        assertTrue(sys.contains("45%"))
    }
}
