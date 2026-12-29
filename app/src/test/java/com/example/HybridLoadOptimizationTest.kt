package com.example

import com.example.engine.CpuAffinityHelper
import com.example.engine.HybridOptimizer
import com.example.engine.canShareWarmEngine
import com.example.engine.resolveChatEngineBackend
import com.example.model.BackendMode
import com.example.model.EngineActivationType
import com.example.model.TuningConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HybridLoadOptimizationTest {

    @Test
    fun hybridResolvesToWarmCpuDecodeEngine() {
        assertEquals(BackendMode.CPU, resolveChatEngineBackend(BackendMode.HYBRID))
        assertEquals(BackendMode.CPU, resolveChatEngineBackend(BackendMode.CPU))
        assertEquals(BackendMode.GPU, resolveChatEngineBackend(BackendMode.GPU))
    }

    @Test
    fun cpuAndHybridShareWarmEngineWithoutReload() {
        assertTrue(canShareWarmEngine(BackendMode.CPU, BackendMode.HYBRID))
        assertTrue(canShareWarmEngine(BackendMode.HYBRID, BackendMode.CPU))
        assertTrue(canShareWarmEngine(BackendMode.GPU, BackendMode.GPU))
        assertFalse(canShareWarmEngine(BackendMode.CPU, BackendMode.GPU))
        assertFalse(canShareWarmEngine(BackendMode.HYBRID, BackendMode.GPU))
    }

    @Test
    fun hybridDecouplesIrFp16GpuFromYnn3tAutoCpu() {
        val base = TuningConfig(
            preferredBackend = BackendMode.HYBRID,
            gpuUseIrModel = true,
            gpuActivationType = EngineActivationType.FLOAT16,
            enableYnnpack = true,
            cpuThreads = 3,
            cpuActivationType = EngineActivationType.AUTO,
            activationType = EngineActivationType.INT8,
            filterKvChannels = true,
            pinBigCoresOnly = true,
            cpuAffinityMask = CpuAffinityHelper.MASK_BIG_4_CORES
        )

        val gpuCfg = HybridOptimizer.resolveGpuPrefillConfig(base)
        assertEquals(BackendMode.GPU, gpuCfg.preferredBackend)
        assertTrue(gpuCfg.gpuUseIrModel)
        assertEquals(EngineActivationType.FLOAT16, gpuCfg.activationType)
        assertFalse(gpuCfg.enableYnnpack)
        assertFalse(gpuCfg.pinBigCoresOnly)
        assertTrue(gpuCfg.filterKvChannels)

        val cpuCfg = HybridOptimizer.resolveCpuDecodeConfig(base)
        assertEquals(BackendMode.CPU, cpuCfg.preferredBackend)
        assertTrue(cpuCfg.enableYnnpack)
        assertEquals(3, cpuCfg.cpuThreads)
        assertEquals(EngineActivationType.AUTO, cpuCfg.activationType)
        assertTrue(cpuCfg.pinBigCoresOnly)
        assertTrue(cpuCfg.filterKvChannels)
    }

    @Test
    fun applyHybridWinnerPresetUsesVerifiedSweepWinners() {
        val custom = TuningConfig(
            presetName = "Old",
            preferredBackend = BackendMode.GPU,
            cpuThreads = 6,
            gpuUseIrModel = false,
            enableYnnpack = false,
            filterKvChannels = false,
            gpuActivationType = EngineActivationType.INT8,
            cpuActivationType = EngineActivationType.FLOAT16,
            smartContextTrim = false
        )
        val tuned = HybridOptimizer.applyHybridWinnerPreset(custom)
        assertEquals(BackendMode.HYBRID, tuned.preferredBackend)
        assertTrue(tuned.gpuUseIrModel)
        assertEquals(EngineActivationType.FLOAT16, tuned.gpuActivationType)
        assertTrue(tuned.enableYnnpack)
        assertEquals(3, tuned.cpuThreads)
        assertEquals(EngineActivationType.AUTO, tuned.cpuActivationType)
        assertTrue(tuned.filterKvChannels)
        assertTrue(tuned.pinBigCoresOnly)
        assertEquals(CpuAffinityHelper.MASK_BIG_4_CORES, tuned.cpuAffinityMask)
        assertTrue(tuned.smartContextTrim)
    }

    @Test
    fun rollingContextLeavesShortChatsUntouched() {
        val history = listOf(
            "user" to "Hello there!",
            "assistant" to "Hi! How can I help you today?"
        )
        val res = HybridOptimizer.trimHistoryForContextBudget(
            systemPrompt = "System prompt.",
            fullHistory = history,
            newPrompt = "What is Mali-G615?",
            maxContextTokens = 2048
        )
        assertEquals(history, res.history)
        assertEquals(0, res.trimmedTurnCount)
        assertFalse(res.didReuseAnchor)
    }

    @Test
    fun rollingContextTrimsWithHysteresisAndReusesWarmAnchor() {
        val longChunk = "word ".repeat(80) // ~80-100 tokens per turn
        val history = (0 until 20).map { i ->
            val role = if (i % 2 == 0) "user" else "assistant"
            role to "Turn $i $longChunk"
        }
        val firstTrim = HybridOptimizer.trimHistoryForContextBudget(
            systemPrompt = "Card + Memory + Pins.",
            fullHistory = history,
            newPrompt = "Next message.",
            maxContextTokens = 1024,
            smartTrimEnabled = true
        )
        assertTrue(firstTrim.trimmedTurnCount > 0)
        assertTrue(firstTrim.history.isNotEmpty())
        assertEquals("user", firstTrim.history.first().first)
        assertTrue(firstTrim.estimatedPromptTokens < 1024)

        // Append one more turn and pass previous trimmed history as the warm KV anchor.
        val nextHistory = history + ("user" to "Next message.") + ("assistant" to "Short reply.")
        val anchor = firstTrim.history + ("user" to "Next message.") + ("assistant" to "Short reply.")
        val secondPass = HybridOptimizer.trimHistoryForContextBudget(
            systemPrompt = "Card + Memory + Pins.",
            fullHistory = nextHistory,
            newPrompt = "Tiny follow-up?",
            maxContextTokens = 1024,
            smartTrimEnabled = true,
            warmAnchorHistory = anchor
        )
        assertTrue("Expected warm KV anchor reuse", secondPass.didReuseAnchor)
        assertEquals(anchor, secondPass.history)
    }

    @Test
    fun contextShiftLocksOpeningGreetingAndReusesPrefixAnchor() {
        val greeting = "assistant" to "Rain patters against the neon alley window as I slide a warm mug across the bar."
        val longChunk = "detail ".repeat(75)
        val turns = (0 until 18).map { i ->
            val role = if (i % 2 == 0) "user" else "assistant"
            role to "Scene $i $longChunk"
        }
        val history = listOf(greeting) + turns

        val shifted = HybridOptimizer.trimHistoryForContextBudget(
            systemPrompt = "Character card + Persona + Memory.",
            fullHistory = history,
            newPrompt = "Continue the scene.",
            maxContextTokens = 1024,
            smartTrimEnabled = true,
            keepFirstGreeting = true,
            discardPct = 35
        )
        assertTrue(shifted.didShiftNow)
        assertTrue(shifted.keptGreeting)
        assertTrue(shifted.trimmedTurnCount > 0)
        assertEquals("Opening greeting must remain locked in n_keep", greeting, shifted.history.first())
        assertTrue(shifted.history.size >= 2)
        assertEquals("user", shifted.history[1].first)
        assertTrue(shifted.keptPrefixTokens > 0)

        // Append a short turn; warm KV anchor matching [greeting] + tail must be reused verbatim.
        val nextHistory = history + ("user" to "Continue the scene.") + ("assistant" to "She nods quietly.")
        val warmAnchor = shifted.history + ("user" to "Continue the scene.") + ("assistant" to "She nods quietly.")
        val reused = HybridOptimizer.trimHistoryForContextBudget(
            systemPrompt = "Character card + Persona + Memory.",
            fullHistory = nextHistory,
            newPrompt = "Wait a second.",
            maxContextTokens = 1024,
            smartTrimEnabled = true,
            warmAnchorHistory = warmAnchor,
            keepFirstGreeting = true,
            discardPct = 35
        )
        assertTrue("Expected warm anchor hit with locked greeting", reused.didReuseAnchor)
        assertFalse(reused.didShiftNow)
        assertEquals(greeting, reused.history.first())
        assertEquals(warmAnchor, reused.history)
    }
}
