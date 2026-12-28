package com.example.model

import kotlin.math.max
import kotlin.math.min

/**
 * Analytical LPDDR5X roofline model for Gemma 4 E2B (4-bit LiteRT-LM)
 * on MediaTek Dimensity 8300-Ultra (Poco X6 Pro 5G).
 *
 * All outputs from this object are ESTIMATES grounded in hardware specs
 * and must always be badged ESTIMATED in the UI.
 */
object RooflineCalculator {

    fun calculate(config: TuningConfig): RooflineReport {
        val activeGbPerToken = RecordBaselines.ACTIVE_WEIGHTS_GB_PER_TOK
        val theoreticalCeiling = RecordBaselines.PEAK_BANDWIDTH_GBPS / activeGbPerToken
        val practicalCeiling = RecordBaselines.SUSTAINED_BANDWIDTH_GBPS / activeGbPerToken

        val unsharedLayers = RecordBaselines.TOTAL_LAYERS - RecordBaselines.KV_SHARED_LAYERS // 15
        val globalLayers = max(1, (unsharedLayers / 5))
        val localLayers = unsharedLayers - globalLayers
        val localSeq = if (config.enableSlidingWindowOpt) {
            min(config.maxContextTokens, RecordBaselines.SLIDING_WINDOW_TOKENS)
        } else {
            config.maxContextTokens
        }
        val bytesPerTokPerLayer = if (config.filterKvChannels) 1840.0 else 2048.0
        val kvBytes = (globalLayers * config.maxContextTokens + localLayers * localSeq) * bytesPerTokPerLayer
        val kvCacheMb = kvBytes / (1024.0 * 1024.0)
        val pleFootprintGb = 1.26

        val ctxPenalty = 1.0 + ((kvCacheMb / 1024.0) * 0.14)
        val actFactor = config.activationType.bandwidthFactor
        val effectiveBytesFactor = activeGbPerToken * ctxPenalty * actFactor

        val cacheBonusPrefill = if (config.enableDiskCache) 1.0 else 0.72
        val ynnpackCpuBonus = if (config.enableYnnpack) 1.18 else 1.0
        val ynnpackPrefillBonus = if (config.enableYnnpack) 1.24 else 1.0
        val gpuIrBonus = if (config.gpuUseIrModel) 1.14 else 1.0
        val mtpMult = config.speculativeMode.decodeMultiplier
        val cacheLabel = if (config.enableDiskCache) "Warm cache" else "Cold shader build"

        // Thread scaling for Dimensity 8300-Ultra (4x A715 + 4x A510)
        val cpuDecodeBwEfficiency = when (config.cpuThreads) {
            1 -> 0.27
            2 -> 0.43
            3 -> 0.56
            4 -> 0.65
            5 -> 0.60
            6 -> 0.55
            7 -> 0.50
            else -> 0.45
        }
        val cpuPrefillComputeFactor = when (config.cpuThreads) {
            1 -> 0.34
            2 -> 0.58
            3 -> 0.80
            4 -> 1.00
            5 -> 0.98
            6 -> 0.96
            7 -> 0.92
            else -> 0.88
        }

        val cpuDecodeBw = RecordBaselines.SUSTAINED_BANDWIDTH_GBPS * cpuDecodeBwEfficiency
        val cpuDecodeTps = (cpuDecodeBw / effectiveBytesFactor) * ynnpackCpuBonus * mtpMult
        val cpuPrefillTps = 315.0 * cpuPrefillComputeFactor * cacheBonusPrefill * ynnpackPrefillBonus
        val cpuTtftMs = (config.promptTokensModel / max(1.0, cpuPrefillTps)) * 1000.0
        val cpuThermal = when {
            config.cpuThreads >= 6 -> "High"
            config.cpuThreads == 4 -> "Moderate"
            else -> "Low"
        }

        val gpuDecodeBwEfficiency = 0.41
        val gpuDecodeBw = RecordBaselines.SUSTAINED_BANDWIDTH_GBPS * gpuDecodeBwEfficiency
        val gpuDecodeTps = (gpuDecodeBw / effectiveBytesFactor) * gpuIrBonus *
            (if (config.speculativeMode != SpeculativeMode.OFF) 1.24 else 1.0)
        val gpuPrefillTps = 1040.0 * cacheBonusPrefill * gpuIrBonus *
            (if (config.promptTokensModel >= 256) 1.06 else 0.78)
        val gpuTtftMs = (config.promptTokensModel / max(1.0, gpuPrefillTps)) * 1000.0

        val handoffPenaltyMs = if (config.enableDiskCache) 42.0 else 95.0
        val hybridPrefillTps = gpuPrefillTps * 0.94
        val hybridDecodeTps = cpuDecodeTps * 1.04
        val hybridTtftMs = ((config.promptTokensModel / max(1.0, hybridPrefillTps)) * 1000.0) + handoffPenaltyMs
        val hybridDecodeBw = hybridDecodeTps * effectiveBytesFactor

        return RooflineReport(
            cpu = BackendEstimate(
                mode = BackendMode.CPU,
                prefillTps = cpuPrefillTps,
                decodeTps = cpuDecodeTps,
                ttftMs = cpuTtftMs,
                effectiveBandwidthGbps = min(RecordBaselines.PEAK_BANDWIDTH_GBPS, cpuDecodeBw * ynnpackCpuBonus),
                bandwidthEfficiencyPct = min(100.0, ((cpuDecodeBw * ynnpackCpuBonus) / RecordBaselines.PEAK_BANDWIDTH_GBPS) * 100.0),
                arithmeticIntensity = 1.85,
                thermalRisk = cpuThermal,
                note = "${config.cpuThreads}T • ${if (config.enableYnnpack) "YNNPACK" else "XNNPACK"} • $cacheLabel"
            ),
            gpu = BackendEstimate(
                mode = BackendMode.GPU,
                prefillTps = gpuPrefillTps,
                decodeTps = gpuDecodeTps,
                ttftMs = gpuTtftMs,
                effectiveBandwidthGbps = min(RecordBaselines.PEAK_BANDWIDTH_GBPS, gpuDecodeBw * gpuIrBonus),
                bandwidthEfficiencyPct = min(100.0, ((gpuDecodeBw * gpuIrBonus) / RecordBaselines.PEAK_BANDWIDTH_GBPS) * 100.0),
                arithmeticIntensity = 12.4,
                thermalRisk = if (config.promptTokensModel >= 1024) "High" else "Moderate",
                note = "Mali-G615 • ${if (config.gpuUseIrModel) "IR Graph" else "Std"} • $cacheLabel"
            ),
            hybrid = BackendEstimate(
                mode = BackendMode.HYBRID,
                prefillTps = hybridPrefillTps,
                decodeTps = hybridDecodeTps,
                ttftMs = hybridTtftMs,
                effectiveBandwidthGbps = min(RecordBaselines.PEAK_BANDWIDTH_GBPS, hybridDecodeBw),
                bandwidthEfficiencyPct = min(100.0, (hybridDecodeBw / RecordBaselines.PEAK_BANDWIDTH_GBPS) * 100.0),
                arithmeticIntensity = 8.9,
                thermalRisk = if (config.cpuThreads >= 6) "Moderate" else "Low-Mod",
                note = "GPU prefill + ${config.cpuThreads}T CPU decode • MTP ${config.speculativeMode.label}"
            ),
            theoreticalDecodeCeilingTps = theoreticalCeiling,
            practicalDecodeCeilingTps = practicalCeiling,
            kvCacheMb = kvCacheMb,
            pleFootprintGb = pleFootprintGb
        )
    }
}
