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

        // Roleplay mode unlocks creative vocabulary & enables gentle repetition penalty without Markdown-breaking 4-gram blocking
        val rp = HybridOptimizer.resolveChatSampler(baseWithL3Guard, isRoleplayMode = true)
        assertEquals(RoleplayBoostStyle.NATURAL.targetTopK, rp.topK)
        assertEquals(RoleplayBoostStyle.NATURAL.targetTempFloor, rp.temperature, 0.001f)
        assertEquals(RoleplayBoostStyle.NATURAL.targetTopP.toDouble(), rp.topP, 0.001)
        assertEquals(RoleplayBoostStyle.NATURAL.repPenalty, rp.repetitionPenalty ?: 0f, 0.001f)
        assertNull(rp.noRepeatNgramSize)
        assertNull(rp.ngramWindow)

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

    @Test
    fun roleplayBoostSupportsInitiativeNsfwAndDynamicMode() {
        val card = CharacterCardEntity(
            id = "card-rp-dyn",
            name = "Kira",
            systemPrompt = "You are a rogue navigator."
        )
        val prompt = CharacterCardCodec.buildSystemPrompt(
            card = card,
            userName = "Alex",
            rpBoostEnabled = true,
            rpBoostStyle = RoleplayBoostStyle.DYNAMIC,
            rpInitiative = true,
            rpNsfw = true,
            rpDynamic = true
        )
        assertTrue(prompt.contains("You are a rogue navigator."))
        assertTrue(prompt.contains("[Roleplay Boost (Dynamic)]"))
        assertTrue(prompt.contains("active narrative initiative"))
        assertTrue(prompt.contains("Mature / Adult Fiction Mode"))

        val dynamicCfg = TuningConfig(
            temperature = 0.7f,
            topK = 16,
            topP = 0.9f,
            rpBoostEnabled = true,
            rpBoostStyle = RoleplayBoostStyle.NATURAL,
            rpDynamicEnabled = true,
            rpCreativeSamplerEnabled = true,
            rpAntiSlopEnabled = true
        )
        val casual = HybridOptimizer.resolveChatSampler(
            config = dynamicCfg,
            isRoleplayMode = true,
            latestUserMessage = "Hey you."
        )
        val dramatic = HybridOptimizer.resolveChatSampler(
            config = dynamicCfg,
            isRoleplayMode = true,
            latestUserMessage = "*grabs your wrist in the dark hallway, breathless* We have to run before the airlock seals behind us and we lose our only chance off this station!"
        )
        assertTrue(dramatic.temperature > casual.temperature)
        assertTrue(dramatic.topK > casual.topK)
        assertTrue(dramatic.topP > casual.topP)
    }

    @Test
    fun depthZeroCueAndIntensitySamplerStackingUpgradeAllBoosters() {
        assertNull(
            CharacterCardCodec.buildDepthZeroCue(
                charName = "Kira",
                userName = "Alex",
                rpBoostEnabled = false,
                rpBoostStyle = RoleplayBoostStyle.VIVID,
                rpSceneGrounding = true,
                rpAntiSlop = true,
                rpInitiative = true,
                rpNsfw = true,
                rpDynamic = true
            )
        )

        val cue = CharacterCardCodec.buildDepthZeroCue(
            charName = "Kira",
            userName = "Alex",
            rpBoostEnabled = true,
            rpBoostStyle = RoleplayBoostStyle.DYNAMIC,
            rpSceneGrounding = true,
            rpAntiSlop = true,
            rpInitiative = true,
            rpNsfw = true,
            rpDynamic = true,
            latestUserMessage = "*pulls Kira closer, breath hot against her neck* You're not walking away this time."
        )!!
        assertTrue(cue.startsWith("[Scene Direction:"))
        assertTrue(cue.contains("High tension"))
        assertTrue(cue.contains("Act first"))
        assertTrue(cue.contains("Adult 18+ consensual"))
        assertTrue(cue.contains("Kira"))
        assertTrue(cue.contains("Alex"))
        assertFalse(cue.contains("{{char}}"))
        assertFalse(cue.contains("{{user}}"))

        val base = TuningConfig(
            temperature = 0.7f,
            topK = 16,
            topP = 0.9f,
            rpBoostEnabled = true,
            rpBoostStyle = RoleplayBoostStyle.NATURAL,
            rpCreativeSamplerEnabled = true,
            rpAntiSlopEnabled = true
        )
        val plainRp = HybridOptimizer.resolveChatSampler(base, isRoleplayMode = true)
        val intenseRp = HybridOptimizer.resolveChatSampler(
            base.copy(rpInitiativeEnabled = true, rpNsfwEnabled = true),
            isRoleplayMode = true
        )
        assertTrue(intenseRp.temperature > plainRp.temperature)
        assertTrue(intenseRp.topK > plainRp.topK)
        assertTrue(intenseRp.topP > plainRp.topP)
        assertTrue((intenseRp.repetitionPenalty ?: 0f) > (plainRp.repetitionPenalty ?: 0f))
        assertEquals(96, intenseRp.repPenaltyWindow)
        assertNull(intenseRp.noRepeatNgramSize)
        assertNull(intenseRp.ngramWindow)
    }

    @Test
    fun auditFixesCapStackedSamplersMirrorWarmBeatsAndProtectRecentTurns() {
        val maxStack = TuningConfig(
            temperature = 0.95f,
            topK = 64,
            topP = 0.96f,
            rpBoostEnabled = true,
            rpBoostStyle = RoleplayBoostStyle.VIVID,
            rpCreativeSamplerEnabled = true,
            rpAntiSlopEnabled = true,
            rpDynamicEnabled = true,
            rpInitiativeEnabled = true,
            rpNsfwEnabled = true
        )
        val intense = HybridOptimizer.resolveChatSampler(
            config = maxStack,
            isRoleplayMode = true,
            latestUserMessage = "*grabs your wrist and pulls you closer, breath hot against your neck* Don't move!"
        )
        assertTrue("Expected temp <= 1.03, got ${intense.temperature}", intense.temperature <= 1.031f)
        assertTrue("Expected rep <= 1.08, got ${intense.repetitionPenalty}", (intense.repetitionPenalty ?: 0f) <= 1.081f)
        assertTrue("Expected topK <= 72, got ${intense.topK}", intense.topK <= 72)
        assertNull(intense.noRepeatNgramSize)

        val warmMsg = "Let's just cuddle and eat curry together"
        assertEquals("warm", HybridOptimizer.classifyRoleplayBeat(warmMsg))
        val warmCue = CharacterCardCodec.buildDepthZeroCue(
            charName = "Yuki",
            userName = "Nen",
            rpBoostEnabled = true,
            rpBoostStyle = RoleplayBoostStyle.DYNAMIC,
            rpSceneGrounding = true,
            rpAntiSlop = true,
            rpInitiative = true,
            rpNsfw = true,
            rpDynamic = true,
            latestUserMessage = warmMsg
        )!!
        assertTrue(warmCue.contains("Warm beat"))
        assertTrue(warmCue.contains("POV"))
        assertTrue(warmCue.contains("predatory/possessive/absolute/consume/claim"))
        assertTrue(warmCue.contains("Act first gently"))

        val history = buildList {
            add("assistant" to "Welcome home!")
            for (i in 1..20) {
                add("user" to "Turn $i user dialogue talking about the shrine and dinner plans. ".repeat(3))
                add("assistant" to "Turn $i reply continuing the kitchen curry scene carefully. ".repeat(3))
            }
        }
        val shifted = HybridOptimizer.trimHistoryForContextBudget(
            systemPrompt = "Character prompt",
            fullHistory = history,
            newPrompt = "Let's stir the curry now.",
            maxContextTokens = 1024,
            smartTrimEnabled = true,
            keepFirstGreeting = true,
            discardPct = 50
        )
        assertTrue(shifted.didShiftNow)
        // Greeting + at least 6 recent turns preserved so active sub-scenes don't reset
        assertTrue("Expected >= 7 kept turns (greeting + 6 recent), got ${shifted.history.size}", shifted.history.size >= 7)
        assertEquals(history.last(), shifted.history.last())
    }

    @Test
    fun callModeRoleplayBoostIsSpokenFirstAndExcludesActionNarration() {
        val card = CharacterCardEntity(
            id = "card-call-rp",
            name = "Mina",
            description = "{{char}} is a witty night-shift radio host."
        )
        val callPrompt = CharacterCardCodec.buildSystemPrompt(
            card = card,
            userName = "Sam",
            rpBoostEnabled = true,
            rpBoostStyle = RoleplayBoostStyle.DYNAMIC,
            rpSceneGrounding = true,
            rpAntiSlop = true,
            rpInitiative = true,
            rpNsfw = true,
            rpDynamic = true,
            isCallMode = true
        )
        assertTrue(callPrompt.contains("[Voice Call Roleplay Boost (Dynamic)]"))
        assertTrue(callPrompt.contains("Pure spoken dialogue ONLY"))
        assertTrue(callPrompt.contains("Do NOT use *italics*"))
        assertFalse(callPrompt.contains("track exact spatial distance, posture, touch, held props"))
        assertFalse(callPrompt.contains("Use clean *actions/thoughts in italics*"))
        assertTrue(callPrompt.contains("Lead the call actively"))
        assertTrue(callPrompt.contains("Adult Fiction Mode"))

        val warmCallCue = CharacterCardCodec.buildDepthZeroCue(
            charName = "Mina",
            userName = "Sam",
            rpBoostEnabled = true,
            rpBoostStyle = RoleplayBoostStyle.DYNAMIC,
            rpSceneGrounding = true,
            rpAntiSlop = true,
            rpInitiative = true,
            rpNsfw = true,
            rpDynamic = true,
            latestUserMessage = "Let's just talk softly and unwind together.",
            isCallMode = true
        )!!
        assertTrue(warmCallCue.startsWith("[Voice Direction:"))
        assertTrue(warmCallCue.contains("Warm beat"))
        assertTrue(warmCallCue.contains("Spoken dialogue ONLY"))
        assertTrue(warmCallCue.contains("Lead the call warmly"))
        assertFalse(warmCallCue.contains("anchor positions, touch, and props"))
        assertFalse(warmCallCue.contains("clean *italics*"))
    }
}
