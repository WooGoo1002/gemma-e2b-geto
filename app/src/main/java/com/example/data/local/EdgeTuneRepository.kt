package com.example.data.local

import kotlinx.coroutines.flow.Flow

class EdgeTuneRepository(private val dao: EdgeTuneDao) {
    val runs: Flow<List<BenchmarkRun>> = dao.observeRuns()
    val presets: Flow<List<TuningPreset>> = dao.observePresets()

    suspend fun saveRun(run: BenchmarkRun) = dao.insertRun(run)

    suspend fun deleteRun(id: Long) = dao.deleteRunById(id)

    suspend fun clearAllRuns() = dao.clearAllRuns()

    suspend fun savePreset(preset: TuningPreset) = dao.insertPreset(preset)

    suspend fun seedBuiltInPresetsIfNeeded() {
        if (dao.presetCount() > 0) return
        // Seed only tuning configuration profiles — never fake benchmark results.
        dao.insertPresets(
            listOf(
                TuningPreset(
                    name = "Peak Decode • 4x A715",
                    preferredBackend = "CPU",
                    cpuThreads = 4,
                    maxContextTokens = 2048,
                    enableDiskCache = true,
                    enableSlidingWindowOpt = true,
                    enableMtpProjection = false,
                    temperature = 0.6f,
                    topK = 16,
                    topP = 0.9f,
                    notes = "Pins work to all 4 Cortex-A715 cores avoiding A510 stragglers & L3 thrashing.",
                    isBuiltIn = true
                ),
                TuningPreset(
                    name = "Ultra TTFT • Mali OpenCL",
                    preferredBackend = "GPU",
                    cpuThreads = 4,
                    maxContextTokens = 2048,
                    enableDiskCache = true,
                    enableSlidingWindowOpt = true,
                    enableMtpProjection = false,
                    temperature = 0.7f,
                    topK = 20,
                    topP = 0.92f,
                    notes = "Maximizes parallel prefill on Mali-G615 MC6 using persistent OpenCL shader cache.",
                    isBuiltIn = true
                ),
                TuningPreset(
                    name = "Balanced Hybrid",
                    preferredBackend = "HYBRID",
                    cpuThreads = 4,
                    maxContextTokens = 2048,
                    enableDiskCache = true,
                    enableSlidingWindowOpt = true,
                    enableMtpProjection = false,
                    temperature = 0.7f,
                    topK = 16,
                    topP = 0.9f,
                    notes = "GPU handles heavy prompt prefill burst; 4x A715 CPU runs low-latency decode.",
                    isBuiltIn = true
                ),
                TuningPreset(
                    name = "Thermal Safe • 2x A715",
                    preferredBackend = "CPU",
                    cpuThreads = 2,
                    maxContextTokens = 1024,
                    enableDiskCache = true,
                    enableSlidingWindowOpt = true,
                    enableMtpProjection = false,
                    temperature = 0.5f,
                    topK = 12,
                    topP = 0.85f,
                    notes = "Keeps battery below 40 °C during extended sessions with minimal clock throttling.",
                    isBuiltIn = true
                )
            )
        )
    }
}
