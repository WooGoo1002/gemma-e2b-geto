package com.example

import com.example.engine.HybridOptimizer
import com.example.model.BandwidthMetrics
import com.example.model.CharacterCardCodec
import com.example.model.SpeculativeMode
import com.example.model.TuningConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BandwidthMetricsTest {

    @Test
    fun kvTrafficShareGrowsWithLongContextAndDropsWithSlidingWindow() {
        val base = TuningConfig(enableSlidingWindowOpt = true, filterKvChannels = true)
        val shortReport = BandwidthMetrics.analyze(decodeTps = 18.0, contextTokensUsed = 256, config = base)
        val longReport = BandwidthMetrics.analyze(decodeTps = 18.0, contextTokensUsed = 4096, config = base)
        val noWindowReport = BandwidthMetrics.analyze(
            decodeTps = 18.0,
            contextTokensUsed = 4096,
            config = base.copy(enableSlidingWindowOpt = false)
        )

        assertTrue(shortReport.achievedGbps > 0.0)
        assertTrue(longReport.kvTrafficSharePct > shortReport.kvTrafficSharePct)
        assertTrue(longReport.estimatedKvActiveMb < noWindowReport.estimatedKvActiveMb)
    }

    @Test
    fun mtpAmortizationReducesEffectiveBytesPerTokenAndFlagsStalls() {
        val off = BandwidthMetrics.analyze(
            decodeTps = 20.0,
            contextTokensUsed = 1024,
            config = TuningConfig(speculativeMode = SpeculativeMode.OFF)
        )
        val adaptive = BandwidthMetrics.analyze(
            decodeTps = 20.0,
            contextTokensUsed = 1024,
            config = TuningConfig(speculativeMode = SpeculativeMode.ADAPTIVE)
        )
        val faulted = BandwidthMetrics.analyze(
            decodeTps = 20.0,
            contextTokensUsed = 1024,
            config = TuningConfig(),
            majorFaultDelta = 3L
        )
        val swapped = BandwidthMetrics.analyze(
            decodeTps = 20.0,
            contextTokensUsed = 1024,
            config = TuningConfig(),
            swapMb = 128L
        )

        assertFalse(off.mtpAmortizationApplied)
        assertTrue(adaptive.mtpAmortizationApplied)
        assertTrue(adaptive.weightBytesPerTokenGb < off.weightBytesPerTokenGb)
        assertTrue(faulted.hasMajorFaultRisk)
        assertTrue(faulted.bottleneckLabel.contains("Page-Fault"))
        assertTrue(swapped.hasSwapPressure)
        assertTrue(swapped.bottleneckLabel.contains("zRAM"))
    }

    @Test
    fun kvCloneRamGuardAndL3TopKGuardEnforceSafeLimits() {
        assertTrue(BandwidthMetrics.canKeepKvCloneCheckpoint(availableRamMb = 4500L, isLowMemory = false))
        assertFalse(BandwidthMetrics.canKeepKvCloneCheckpoint(availableRamMb = 1800L, isLowMemory = false))
        assertFalse(BandwidthMetrics.canKeepKvCloneCheckpoint(availableRamMb = 5000L, isLowMemory = true))

        assertEquals(BandwidthMetrics.L3_CACHE_SAFE_TOP_K, BandwidthMetrics.effectiveTopK(40, l3GuardEnabled = true))
        assertEquals(6, BandwidthMetrics.effectiveTopK(6, l3GuardEnabled = true))
        assertEquals(40, BandwidthMetrics.effectiveTopK(40, l3GuardEnabled = false))
    }

    @Test
    fun applyBandwidthMaxOnlyEnablesMtpWhenSupported() {
        val start = TuningConfig(topK = 40, speculativeMode = SpeculativeMode.OFF, enableThinking = true)
        val withoutMtp = HybridOptimizer.applyBandwidthMaxPreset(start, hasSpeculativeSupport = false)
        val withMtp = HybridOptimizer.applyBandwidthMaxPreset(start, hasSpeculativeSupport = true)

        assertEquals(SpeculativeMode.OFF, withoutMtp.speculativeMode)
        assertEquals(SpeculativeMode.ADAPTIVE, withMtp.speculativeMode)
        assertEquals(BandwidthMetrics.L3_CACHE_SAFE_TOP_K, withoutMtp.topK)
        assertTrue(withoutMtp.enableKvCloneCheckpoint)
        assertTrue(withoutMtp.enableL3TopKGuard)
        assertFalse(withoutMtp.enableThinking)
    }

    @Test
    fun compactSystemPromptRemovesWastedWhitespaceLosslessly() {
        val raw = "Line 1   \r\n\r\n\r\n\r\nLine 2\t \n\n\nLine 3  "
        assertEquals("Line 1\n\nLine 2\n\nLine 3", CharacterCardCodec.compactSystemPrompt(raw))
    }
}
