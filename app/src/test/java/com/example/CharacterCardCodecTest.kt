package com.example

import com.example.data.local.CharacterCardEntity
import com.example.model.CharacterCardCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.CRC32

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

    @Test
    fun streamExtractorSkipsLargeIdatAndPrefersCcv3OverChara() {
        val pngSig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        fun chunk(type: String, data: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            val typeBytes = type.toByteArray(StandardCharsets.US_ASCII)
            out.write(ByteBuffer.allocate(4).putInt(data.size).array())
            out.write(typeBytes)
            out.write(data)
            val crc = CRC32().apply {
                update(typeBytes)
                update(data)
            }.value.toInt()
            out.write(ByteBuffer.allocate(4).putInt(crc).array())
            return out.toByteArray()
        }

        val charaJson = """{"name":"OldChara","description":"v2"}"""
        val ccv3Json = """{"spec":"chara_card_v3","data":{"name":"NewCcv3","description":"v3"}}"""
        val charaB64 = Base64.getEncoder().encodeToString(charaJson.toByteArray(StandardCharsets.UTF_8))
        val ccv3B64 = Base64.getEncoder().encodeToString(ccv3Json.toByteArray(StandardCharsets.UTF_8))

        val out = ByteArrayOutputStream()
        out.write(pngSig)
        out.write(chunk("IHDR", ByteArray(13)))
        out.write(chunk("tEXt", "chara\u0000$charaB64".toByteArray(StandardCharsets.ISO_8859_1)))
        // Large dummy image payload that the streaming parser skips without loading into RAM
        out.write(chunk("IDAT", ByteArray(256 * 1024) { 0x42 }))
        out.write(chunk("iTXt", "ccv3\u0000\u0000\u0000\u0000\u0000$ccv3B64".toByteArray(StandardCharsets.UTF_8)))
        out.write(chunk("IEND", ByteArray(0)))

        val extracted = CharacterCardCodec.extractCardJsonFromPngStream(ByteArrayInputStream(out.toByteArray()))
        assertNotNull(extracted)
        val parsed = CharacterCardCodec.parseJson(extracted!!)
        assertEquals("NewCcv3", parsed.name)
        assertEquals("v3", parsed.description)

        // Non-PNG stream returns null cleanly
        assertNull(CharacterCardCodec.extractCardJsonFromPngStream(ByteArrayInputStream("not-a-png".toByteArray())))
    }
}
