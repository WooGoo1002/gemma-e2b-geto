package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface EdgeTuneDao {
    @Query("SELECT * FROM benchmark_runs ORDER BY timestampMs DESC")
    fun observeRuns(): Flow<List<BenchmarkRun>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRun(run: BenchmarkRun): Long

    @Query("DELETE FROM benchmark_runs WHERE id = :id")
    suspend fun deleteRunById(id: Long)

    @Query("DELETE FROM benchmark_runs")
    suspend fun clearAllRuns()

    @Query("SELECT * FROM tuning_presets ORDER BY isBuiltIn DESC, id ASC")
    fun observePresets(): Flow<List<TuningPreset>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPresets(presets: List<TuningPreset>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPreset(preset: TuningPreset): Long

    @Query("SELECT COUNT(*) FROM tuning_presets")
    suspend fun presetCount(): Int
}
