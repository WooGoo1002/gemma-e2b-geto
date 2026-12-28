package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "tuning_presets")
data class TuningPreset(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val preferredBackend: String, // CPU | GPU | HYBRID
    val cpuThreads: Int,
    val maxContextTokens: Int,
    val enableDiskCache: Boolean,
    val enableSlidingWindowOpt: Boolean,
    val enableMtpProjection: Boolean,
    val temperature: Float,
    val topK: Int,
    val topP: Float,
    val notes: String,
    val isBuiltIn: Boolean = false
)
