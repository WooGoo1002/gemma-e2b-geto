package com.example

import com.example.data.local.CharacterCardEntity
import com.example.model.AlternativeSwipeCodec
import com.example.model.CharacterCardCodec
import com.example.model.SwipeMetric
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AlternativeSwipeCodecTest {

    @Test
    fun roundTripsAlternativesAndFallback() {
        val list = listOf("First draft", "Second draft", "Third draft")
        val encoded = AlternativeSwipeCodec.encodeAlternatives(list)
        assertEquals(list, AlternativeSwipeCodec.decodeAlternatives(encoded, "ignored"))

        assertEquals(listOf("legacy text"), AlternativeSwipeCodec.decodeAlternatives("[]", "legacy text"))
        assertEquals(listOf("legacy text"), AlternativeSwipeCodec.decodeAlternatives("invalid", "legacy text"))
    }

    @Test
    fun roundTripsSwipeMetrics() {
        val metrics = listOf(
            SwipeMetric(backendMode = "CPU", decodeTps = 16.4, prefillTps = 140.0, ttftMs = 240L, tokenCount = 58),
            SwipeMetric(backendMode = "GPU", decodeTps = 11.2, prefillTps = 380.0, ttftMs = 110L, tokenCount = 42)
        )
        val encoded = AlternativeSwipeCodec.encodeMetrics(metrics)
        val decoded = AlternativeSwipeCodec.decodeMetrics(encoded)
        assertEquals(2, decoded.size)
        assertEquals("CPU", decoded[0].backendMode)
        assertEquals(58, decoded[0].tokenCount)
        assertEquals(11.2, decoded[1].decodeTps ?: 0.0, 0.001)
    }

    @Test
    fun buildsSessionTitleAndEstimatesTokens() {
        assertEquals("New Chat", AlternativeSwipeCodec.buildSessionTitle("   "))
        assertEquals("Hello Aria", AlternativeSwipeCodec.buildSessionTitle("Hello   Aria"))
        val long = AlternativeSwipeCodec.buildSessionTitle("This is a very long opening prompt that should be shortened neatly")
        assertTrue(long.endsWith("…"))
        assertTrue(long.length <= 36)
        assertEquals(0, AlternativeSwipeCodec.estimateTokens("   "))
        assertTrue(AlternativeSwipeCodec.estimateTokens("Hello world from Agnite RT") >= 5)
    }

    @Test
    fun injectsPersonaMemoryAndPinsIntoSystemPrompt() {
        val card = CharacterCardEntity(
            id = "c1",
            name = "Aria",
            description = "Starship navigator",
            scenario = "Orbiting Kepler"
        )
        val prompt = CharacterCardCodec.buildSystemPrompt(
            card = card,
            userName = "Vito",
            userPersonaDescription = "Calm chief engineer with a red jacket",
            memoryNote = "Fuel tank is at 18%.",
            pinnedMessages = listOf("assistant" to "I found the hidden star chart.")
        )
        assertTrue(prompt.contains("[User Persona: Vito]"))
        assertTrue(prompt.contains("Calm chief engineer"))
        assertTrue(prompt.contains("[Chat Memory]"))
        assertTrue(prompt.contains("Fuel tank is at 18%."))
        assertTrue(prompt.contains("[Pinned Key Moments]"))
        assertTrue(prompt.contains("hidden star chart"))
    }
}
