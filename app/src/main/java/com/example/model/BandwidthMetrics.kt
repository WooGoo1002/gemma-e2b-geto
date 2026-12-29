package com.example.model

import kotlin.math.max
import kotlin.math.min

/**
 * Real kernel process-memory snapshot for detecting zRAM swap pressure and mmap page-fault stalls.
 */
data class ProcessMemoryStats(
    val rssMb: Long = 0L,
    val swapMb: Long = 0L,
    val minorFaults: Long = 0L,
    val majorFaults: Long = 0L
)

/**
 * Pure, JVM-testable LPDDR5X DRAM bandwidth breakdown for a measured or live decode step.
 *
 * Uses Gemma 4 E2B 4-bit architectural parameters (35 layers, 20 shared KV layers, 4:1 local/global
 * attention with 512-token sliding window) and Dimensity 8300-Ultra LPDDR5X-8533 specs
 * (68.2 GB/s peak, 50.0 GB/s sustained).
 */
data class BandwidthReport(
    val achievedGbps: Double,
    val peakUtilizationPct: Double,
    val sustainedUtilizationPct: Double,
    val weightBytesPerTokenGb: Double,
    val kvBytesPerTokenGb: Double,
    val kvTrafficSharePct: Double,
    val estimatedKvActiveMb: Double,
    val mtpAmortizationApplied: Boolean,
    val hasMajorFaultRisk: Boolean,
    val hasSwapPressure: Boolean,
    val bottleneckLabel: String
)

object BandwidthMetrics {

    const val L3_CACHE_SAFE_TOP_K = 12
    const val MIN_RAM_FOR_KV_CLONE_MB = 2200L

    /**
     * Computes real estimated DRAM bytes streamed per decoded token and effective GB/s.
     * Note: when MTP / speculative decoding is active, the multiplier divides effective bytes/tok
     * because multiple accepted tokens amortize a single weight sweep across LPDDR5X.
     */
    fun analyze(
        decodeTps: Double,
        contextTokensUsed: Int,
        config: TuningConfig,
        majorFaultDelta: Long = 0L,
        swapMb: Long = 0L
    ): BandwidthReport {
        val safeTps = decodeTps.coerceAtLeast(0.0)
        val safeCtx = contextTokensUsed.coerceAtLeast(0)

        val unsharedLayers = RecordBaselines.TOTAL_LAYERS - RecordBaselines.KV_SHARED_LAYERS // 15
        val globalLayers = max(1, unsharedLayers / 5) // 3
        val localLayers = unsharedLayers - globalLayers // 12
        val effectiveLocalTokens = if (config.enableSlidingWindowOpt) {
            min(safeCtx, RecordBaselines.SLIDING_WINDOW_TOKENS)
        } else {
            safeCtx
        }
        val bytesPerTokPerLayer = if (config.filterKvChannels) 1840.0 else 2048.0
        val activeKvBytes = (globalLayers * safeCtx + localLayers * effectiveLocalTokens) * bytesPerTokPerLayer
        val kvBytesPerTokGb = activeKvBytes / 1_000_000_000.0
        val estimatedKvActiveMb = activeKvBytes / (1024.0 * 1024.0)

        val actFactor = config.cpuActivationType.bandwidthFactor.coerceAtLeast(0.5)
        val rawWeightGb = RecordBaselines.ACTIVE_WEIGHTS_GB_PER_TOK * actFactor
        val mtpActive = config.speculativeMode != SpeculativeMode.OFF
        val mtpDivisor = if (mtpActive) config.speculativeMode.decodeMultiplier else 1.0

        val effectiveWeightGb = rawWeightGb / mtpDivisor
        val effectiveKvGb = kvBytesPerTokGb / mtpDivisor
        val totalGbPerTok = (effectiveWeightGb + effectiveKvGb).coerceAtLeast(0.001)

        val achievedGbps = safeTps * totalGbPerTok
        val peakPct = ((achievedGbps / RecordBaselines.PEAK_BANDWIDTH_GBPS) * 100.0).coerceIn(0.0, 100.0)
        val sustainedPct = ((achievedGbps / RecordBaselines.SUSTAINED_BANDWIDTH_GBPS) * 100.0).coerceIn(0.0, 100.0)
        val kvSharePct = ((effectiveKvGb / totalGbPerTok) * 100.0).coerceIn(0.0, 100.0)

        val hasMajorFaultRisk = majorFaultDelta > 0L
        val hasSwapPressure = swapMb >= 64L

        val bottleneckLabel = when {
            hasSwapPressure -> "zRAM Swap Pressure"
            hasMajorFaultRisk -> "Page-Fault Stall (+$majorFaultDelta majflt)"
            safeTps <= 0.0 -> "Waiting for run"
            sustainedPct >= 75.0 -> "DRAM-Bus Saturated"
            kvSharePct >= 12.0 -> "KV Scan Growing"
            else -> "Weight-Read Bound"
        }

        return BandwidthReport(
            achievedGbps = achievedGbps,
            peakUtilizationPct = peakPct,
            sustainedUtilizationPct = sustainedPct,
            weightBytesPerTokenGb = effectiveWeightGb,
            kvBytesPerTokenGb = effectiveKvGb,
            kvTrafficSharePct = kvSharePct,
            estimatedKvActiveMb = estimatedKvActiveMb,
            mtpAmortizationApplied = mtpActive,
            hasMajorFaultRisk = hasMajorFaultRisk,
            hasSwapPressure = hasSwapPressure,
            bottleneckLabel = bottleneckLabel
        )
    }

    /**
     * Checks whether the current process has enough free RAM to safely keep one cloned KV
     * snapshot without triggering Android OS Low Memory Killer or zRAM swap stalls.
     */
    fun canKeepKvCloneCheckpoint(availableRamMb: Long, isLowMemory: Boolean): Boolean =
        !isLowMemory && availableRamMb >= MIN_RAM_FOR_KV_CLONE_MB

    /**
     * Caps Top-K during decode to keep logits sorting hot inside Dimensity 8300-Ultra's 4 MB L3 cache.
     */
    fun effectiveTopK(requestedTopK: Int, l3GuardEnabled: Boolean): Int {
        val safe = requestedTopK.coerceIn(1, 128)
        return if (l3GuardEnabled) min(safe, L3_CACHE_SAFE_TOP_K) else safe
    }
}
