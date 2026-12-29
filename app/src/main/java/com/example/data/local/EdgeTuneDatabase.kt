package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        BenchmarkRun::class,
        TuningPreset::class,
        CharacterCardEntity::class,
        CharacterChatSessionEntity::class,
        CharacterMessageEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class EdgeTuneDatabase : RoomDatabase() {
    abstract fun edgeTuneDao(): EdgeTuneDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `character_cards` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `avatarPath` TEXT,
                        `description` TEXT NOT NULL,
                        `personality` TEXT NOT NULL,
                        `scenario` TEXT NOT NULL,
                        `firstMes` TEXT NOT NULL,
                        `mesExample` TEXT NOT NULL,
                        `systemPrompt` TEXT NOT NULL,
                        `postHistoryInstructions` TEXT NOT NULL,
                        `creatorNotes` TEXT NOT NULL,
                        `creator` TEXT NOT NULL,
                        `characterVersion` TEXT NOT NULL,
                        `tagsCsv` TEXT NOT NULL,
                        `alternateGreetingsJson` TEXT NOT NULL,
                        `temperatureOverride` REAL,
                        `topPOverride` REAL,
                        `topKOverride` INTEGER,
                        `createdAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        `lastChattedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `character_messages` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `characterId` TEXT NOT NULL,
                        `role` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        `backendMode` TEXT,
                        `decodeTps` REAL,
                        `prefillTps` REAL,
                        `ttftMs` INTEGER,
                        `isError` INTEGER NOT NULL,
                        FOREIGN KEY(`characterId`) REFERENCES `character_cards`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_character_messages_characterId` ON `character_messages` (`characterId`)"
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `character_cards` ADD COLUMN `activeSessionId` TEXT")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `character_chat_sessions` (
                        `id` TEXT NOT NULL,
                        `characterId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `memoryNote` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`characterId`) REFERENCES `character_cards`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_character_chat_sessions_characterId` ON `character_chat_sessions` (`characterId`)"
                )
                db.execSQL("ALTER TABLE `character_messages` ADD COLUMN `sessionId` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `character_messages` ADD COLUMN `tokenCount` INTEGER")
                db.execSQL("ALTER TABLE `character_messages` ADD COLUMN `isPinned` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `character_messages` ADD COLUMN `alternativesJson` TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE `character_messages` ADD COLUMN `activeAlternativeIndex` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `character_messages` ADD COLUMN `alternativesMetaJson` TEXT NOT NULL DEFAULT '[]'")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_character_messages_sessionId` ON `character_messages` (`sessionId`)"
                )
                // Preserve existing conversations by grouping each character's prior messages into a default session
                val now = System.currentTimeMillis()
                val cursor = db.query("SELECT DISTINCT `characterId` FROM `character_messages`")
                val charIds = mutableListOf<String>()
                cursor.use {
                    while (it.moveToNext()) {
                        charIds.add(it.getString(0))
                    }
                }
                for (cid in charIds) {
                    val sid = "default_$cid"
                    db.execSQL(
                        "INSERT OR IGNORE INTO `character_chat_sessions` (`id`, `characterId`, `title`, `memoryNote`, `createdAtMs`, `updatedAtMs`) VALUES (?, ?, ?, '', ?, ?)",
                        arrayOf<Any>(sid, cid, "Main Chat", now, now)
                    )
                    db.execSQL(
                        "UPDATE `character_messages` SET `sessionId` = ? WHERE `characterId` = ? AND (`sessionId` = '' OR `sessionId` IS NULL)",
                        arrayOf<Any>(sid, cid)
                    )
                    db.execSQL(
                        "UPDATE `character_cards` SET `activeSessionId` = ? WHERE `id` = ? AND `activeSessionId` IS NULL",
                        arrayOf<Any>(sid, cid)
                    )
                }
            }
        }

        @Volatile
        private var INSTANCE: EdgeTuneDatabase? = null

        fun getInstance(context: Context): EdgeTuneDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    EdgeTuneDatabase::class.java,
                    "edgetune_g4.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
