package com.example

import com.example.data.local.CharacterCardEntity
import com.example.model.CharacterCardCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CharacterCardCodecTest {

    @Test
    fun parsesV1FlatJson() {
        val v1Json = """
            {
              "name": "Aria",
              "description": "A curious librarian in {{char}}'s archive.",
              "personality": "Warm and witty",
              "scenario": "{{user}} visits after midnight.",
              "first_mes": "*Looks up from a ledger.* Welcome, {{user}}."
            }
        """.trimIndent()

        val card = CharacterCardCodec.parseJson(v1Json)
        assertEquals("Aria", card.name)
        assertTrue(card.description.contains("{{char}}"))
        assertEquals("Warm and witty", card.personality)
        assertEquals("{{user}} visits after midnight.", card.scenario)
    }

    @Test
    fun roundTripsV2JsonAndSamplerExtensions() {
        val original = CharacterCardEntity(
            id = "test-1",
            name = "Kaelen",
            description = "Starship navigator",
            personality = "Calm, dry humor",
            scenario = "Orbiting Europa",
            firstMes = "*Checks telemetry.* Ready, {{user}}?",
            mesExample = "<START>\n{{user}}: Status?\n{{char}}: Green across the board.",
            systemPrompt = "Stay concise.",
            postHistoryInstructions = "Keep sentences crisp.",
            creatorNotes = "Demo card",
            creator = "Pilot",
            tagsCsv = "sci-fi, crew",
            temperatureOverride = 0.95f,
            topPOverride = 0.88f,
            topKOverride = 24
        )

        val encoded = CharacterCardCodec.encodeV2Json(original, pretty = true)
        val parsed = CharacterCardCodec.parseJson(encoded)

        assertEquals(original.name, parsed.name)
        assertEquals(original.description, parsed.description)
        assertEquals(original.firstMes, parsed.firstMes)
        assertEquals(listOf("sci-fi", "crew"), parsed.tagsList)
        assertEquals(0.95f, parsed.temperatureOverride ?: 0f, 0.001f)
        assertEquals(0.88f, parsed.topPOverride ?: 0f, 0.001f)
        assertEquals(24, parsed.topKOverride)
    }

    @Test
    fun roundTripsPngWithEmbeddedCharaChunk() {
        val card = CharacterCardEntity(
            id = "png-card-1",
            name = "Nova",
            description = "Offline guide for {{user}}",
            firstMes = "Hello {{user}}!",
            temperatureOverride = 0.8f
        )

        val pngBytes = CharacterCardCodec.buildExportPngBytes(card)
        assertTrue(CharacterCardCodec.isPng(pngBytes))

        val extractedJson = CharacterCardCodec.extractCardJsonFromPng(pngBytes)
        assertNotNull(extractedJson)

        val imported = CharacterCardCodec.parseBytes(pngBytes)
        assertEquals("Nova", imported.card.name)
        assertEquals("Hello {{user}}!", imported.card.firstMes)
        assertEquals(0.8f, imported.card.temperatureOverride ?: 0f, 0.001f)
        assertNotNull(imported.embeddedPngBytes)
    }

    @Test
    fun buildsSystemPromptWithMacroReplacement() {
        val card = CharacterCardEntity(
            id = "macro-1",
            name = "Lyra",
            description = "{{char}} helps {{user}} solve riddles.",
            scenario = "{{user}} meets {{char}} in a lantern alley."
        )

        val sysPrompt = CharacterCardCodec.buildSystemPrompt(card, "Alex")
        assertTrue(sysPrompt.contains("Lyra helps Alex solve riddles."))
        assertTrue(sysPrompt.contains("Alex meets Lyra in a lantern alley."))
    }
}
