package com.example

import com.example.data.local.CharacterCardEntity
import com.example.engine.HybridOptimizer
import com.example.model.BandwidthMetrics
import com.example.model.CharacterCardCodec
import com.example.model.RoleplayBoostStyle
import com.example.model.SpeculativeMode
import com.example.model.TuningConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoleplayBoostTest {

    @Test
    fun roleplayBoostLayersOntoExistingCardPromptWithoutReplacingIt() {
        val card = CharacterCardEntity(
            id = "card-rp-1",
            name = "Seraphina",
            systemPrompt = "Always answer in strict Victorian etiquette while tending the clocktower.",
            description = "{{char}} guards the brass astrolabe.",
            postHistoryInstructions = "Keep a pocket watch ticking sound motif."
        )

        val rawPrompt = CharacterCardCodec.buildSystemPrompt(
            card = card,
            userName = "Julian",
            rpBoostEnabled = false
        )
        val boostedPrompt = CharacterCardCodec.buildSystemPrompt(
            card = card,
            userName = "Julian",
            rpBoostEnabled = true,
            rpBoostStyle = RoleplayBoostStyle.VIVID,
            rpSceneGrounding = true,
            rpAntiSlop = true
        )

        assertTrue(boostedPrompt.startsWith("Always answer in strict Victorian etiquette while tending the clocktower."))
        assertTrue(boostedPrompt.contains("Seraphina guards the brass astrolabe."))
        assertTrue(boostedPrompt.contains("Keep a pocket watch ticking sound motif."))
        assertTrue(boostedPrompt.contains("[Roleplay Boost (Vivid Novel)]"))
        assertTrue(boostedPrompt.contains("never speak, act, or narrate feelings for Julian"))
        assertFalse(boostedPrompt.contains("{{char}}"))
        assertFalse(boostedPrompt.contains("{{user}}"))
        assertTrue(boostedPrompt.length > rawPrompt.length)
        assertFalse(rawPrompt.contains("[Roleplay Boost"))
    }

    @Test
    fun roleplayCreativeSamplerUnlocksTopKPastL3GuardAndSetsNativeRepetitionConstraints() {
        val baseWithL3Guard = TuningConfig(
            temperature = 0.7f,
            topK = 12,
            topP = 0.9f,
            enableL3TopKGuard = true,
            rpBoostEnabled = true,
            rpBoostStyle = RoleplayBoostStyle.NATURAL,
            rpAntiSlopEnabled = true,
            rpCreativeSamplerEnabled = true
        )

        // Normal non-RP chat still respects L3 <= 12 Top-K guard and skips RP penalties
        val nonRp = HybridOptimizer.resolveChatSampler(baseWithL3Guard, isRoleplayMode = false)
        assertEquals(BandwidthMetrics.L3_CACHE_SAFE_TOP_K, nonRp.topK)
        assertNull(nonRp.repetitionPenalty)
        assertNull(nonRp.noRepeatNgramSize)

        // Roleplay mode unlocks creative vocabulary & enables native 4-gram + repetition penalty
        val rp = HybridOptimizer.resolveChatSampler(baseWithL3Guard, isRoleplayMode = true)
        assertEquals(RoleplayBoostStyle.NATURAL.targetTopK, rp.topK)
        assertEquals(RoleplayBoostStyle.NATURAL.targetTempFloor, rp.temperature, 0.001f)
        assertEquals(RoleplayBoostStyle.NATURAL.targetTopP.toDouble(), rp.topP, 0.001)
        assertEquals(RoleplayBoostStyle.NATURAL.repPenalty, rp.repetitionPenalty ?: 0f, 0.001f)
        assertEquals(4, rp.noRepeatNgramSize)

        // Card-level explicit temperature override takes precedence
        val cardOverride = HybridOptimizer.resolveChatSampler(
            config = baseWithL3Guard,
            isRoleplayMode = true,
            temperatureOverride = 0.62f,
            topKOverride = 20
        )
        assertEquals(0.62f, cardOverride.temperature, 0.001f)
        assertEquals(BandwidthMetrics.L3_CACHE_SAFE_TOP_K, cardOverride.topK)
    }

    @Test
    fun bandwidthUndoRestoresExactSnapshotOrCleanBaseline() {
        val original = TuningConfig(
            presetName = "Custom Chat",
            topK = 28,
            speculativeMode = SpeculativeMode.OFF,
            enableKvCloneCheckpoint = false,
            enableL3TopKGuard = false,
            rpBoostEnabled = true,
            rpBoostStyle = RoleplayBoostStyle.PUNCHY
        )
        val afterBwMax = HybridOptimizer.applyBandwidthMaxPreset(original, hasSpeculativeSupport = true)
        assertTrue(HybridOptimizer.isBandwidthOptimizationActive(afterBwMax))
        assertEquals(BandwidthMetrics.L3_CACHE_SAFE_TOP_K, afterBwMax.topK)

        // Restoring with in-memory backup preserves user's exact pre-bandwidth settings + current RP boost
        val restored = HybridOptimizer.revertBandwidthOptimization(afterBwMax, original)
        assertEquals(28, restored.topK)
        assertEquals("Custom Chat", restored.presetName)
        assertEquals(SpeculativeMode.OFF, restored.speculativeMode)
        assertFalse(restored.enableKvCloneCheckpoint)
        assertFalse(restored.enableL3TopKGuard)
        assertTrue(restored.rpBoostEnabled)

        // Baseline fallback when backup is null after app restart still cleanly turns off BW flags
        val fallback = HybridOptimizer.revertBandwidthOptimization(afterBwMax, backup = null)
        assertFalse(HybridOptimizer.isBandwidthOptimizationActive(fallback))
        assertFalse(fallback.enableKvCloneCheckpoint)
        assertFalse(fallback.enableL3TopKGuard)
        assertEquals(16, fallback.topK)
    }
}
