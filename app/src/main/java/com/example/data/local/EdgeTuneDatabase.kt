package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [BenchmarkRun::class, TuningPreset::class],
    version = 1,
    exportSchema = false
)
abstract class EdgeTuneDatabase : RoomDatabase() {
    abstract fun edgeTuneDao(): EdgeTuneDao

    companion object {
        @Volatile
        private var INSTANCE: EdgeTuneDatabase? = null

        fun getInstance(context: Context): EdgeTuneDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    EdgeTuneDatabase::class.java,
                    "edgetune_g4.db"
                ).build().also { INSTANCE = it }
            }
    }
}
