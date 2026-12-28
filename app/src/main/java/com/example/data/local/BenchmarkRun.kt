package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "benchmark_runs")
data class BenchmarkRun(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val backendMode: String, // CPU | GPU | HYBRID
    val modelName: String,
    val modelSizeBytes: Long,
    val cpuThreads: Int,
    val maxContextTokens: Int,
    val cacheEnabled: Boolean,
    val promptTokensEst: Int,
    val generatedTokens: Int,
    val prefillTps: Double,
    val decodeTps: Double,
    val ttftMs: Long,
    val loadTimeMs: Long,
    val handoffMs: Long?,
    val ramDeltaMb: Long,
    val tempStartC: Float,
    val tempEndC: Float,
    val thermalStatus: String,
    val isNativeBenchmark: Boolean,
    val beatsCpuRecord: Boolean,
    val beatsGpuRecord: Boolean,
    val outputSnippet: String,
    val timestampMs: Long = System.currentTimeMillis()
)
