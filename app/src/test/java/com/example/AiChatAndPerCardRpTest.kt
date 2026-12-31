package com.example

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.CharacterCardEntity
import com.example.data.local.EdgeTuneDatabase
import com.example.data.local.WebSourceCodec
import com.example.data.local.resolveEffectiveRoleplayBoost
import com.example.model.CharacterCardCodec
import com.example.model.RoleplayBoostStyle
import com.example.model.TuningConfig
import com.example.model.WebSourceRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AiChatAndPerCardRpTest {

    @Test
    fun migration3To4PreservesCardsAddsNullOverridesAndCreatesAiChatTablesWithCascade() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dbName = "test_mig_3_4.db"
        ctx.deleteDatabase(dbName)

        val config = SupportSQLiteOpenHelper.Configuration.builder(ctx)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                override fun onCreate(db: SupportSQLiteDatabase) {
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
                            `activeSessionId` TEXT,
                            `createdAtMs` INTEGER NOT NULL,
                            `updatedAtMs` INTEGER NOT NULL,
                            `lastChattedAtMs` INTEGER NOT NULL,
                            PRIMARY KEY(`id`)
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        INSERT INTO `character_cards` (
                            `id`, `name`, `avatarPath`, `description`, `personality`, `scenario`,
                            `firstMes`, `mesExample`, `systemPrompt`, `postHistoryInstructions`,
                            `creatorNotes`, `creator`, `characterVersion`, `tagsCsv`,
                            `alternateGreetingsJson`, `temperatureOverride`, `topPOverride`, `topKOverride`,
                            `activeSessionId`, `createdAtMs`, `updatedAtMs`, `lastChattedAtMs`
                        ) VALUES (
                            'card_1', 'Lyra', NULL, 'Pilot', 'Calm', 'Orbital dock',
                            'Welcome aboard.', '', 'Stay in character.', '', '', '', '1.0', 'scifi',
                            '[]', NULL, NULL, NULL, 'sess_1', 100, 200, 300
                        )
                        """.trimIndent()
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val db = helper.writableDatabase
        try {
            db.execSQL("PRAGMA foreign_keys = ON")
            EdgeTuneDatabase.MIGRATION_3_4.migrate(db)

            db.query(
                "SELECT `name`, `systemPrompt`, `rpBoostEnabledOverride`, `rpBoostStyleOverride`, `rpAntiSlopOverride`, `rpCreativeSamplerOverride`, `rpSceneGroundingOverride` FROM `character_cards` WHERE `id` = 'card_1'"
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("Lyra", cursor.getString(0))
                assertEquals("Stay in character.", cursor.getString(1))
                assertTrue(cursor.isNull(2))
                assertTrue(cursor.isNull(3))
                assertTrue(cursor.isNull(4))
                assertTrue(cursor.isNull(5))
                assertTrue(cursor.isNull(6))
            }

            // Insert session and message, then verify MIGRATION_4_5 preserves it and adds nullable thinkingText
            db.execSQL(
                "INSERT INTO `ai_chat_sessions` (`id`, `title`, `createdAtMs`, `updatedAtMs`) VALUES ('ai_1', 'Kotlin Tips', 100, 200)"
            )
            db.execSQL(
                """
                INSERT INTO `ai_chat_messages` (
                    `sessionId`, `role`, `content`, `createdAtMs`, `isError`,
                    `alternativesJson`, `activeAlternativeIndex`, `alternativesMetaJson`, `sourcesJson`
                ) VALUES ('ai_1', 'user', 'Hello', 150, 0, '[]', 0, '[]', '[]')
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `character_messages` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `characterId` TEXT NOT NULL,
                    `sessionId` TEXT NOT NULL DEFAULT '',
                    `role` TEXT NOT NULL,
                    `content` TEXT NOT NULL,
                    `createdAtMs` INTEGER NOT NULL,
                    `backendMode` TEXT,
                    `decodeTps` REAL,
                    `prefillTps` REAL,
                    `ttftMs` INTEGER,
                    `tokenCount` INTEGER,
                    `isError` INTEGER NOT NULL,
                    `isPinned` INTEGER NOT NULL DEFAULT 0,
                    `alternativesJson` TEXT NOT NULL DEFAULT '[]',
                    `activeAlternativeIndex` INTEGER NOT NULL DEFAULT 0,
                    `alternativesMetaJson` TEXT NOT NULL DEFAULT '[]'
                )
                """.trimIndent()
            )
            EdgeTuneDatabase.MIGRATION_4_5.migrate(db)
            db.query("SELECT `content`, `thinkingText` FROM `ai_chat_messages` WHERE `sessionId` = 'ai_1'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("Hello", c.getString(0))
                assertTrue(c.isNull(1))
            }

            // Migrate 5 -> 6 and verify attachmentsJson & enableFileSending are added cleanly
            EdgeTuneDatabase.MIGRATION_5_6.migrate(db)
            db.query("SELECT `content`, `attachmentsJson` FROM `ai_chat_messages` WHERE `sessionId` = 'ai_1'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("Hello", c.getString(0))
                assertEquals("[]", c.getString(1))
            }
            db.query("SELECT `name`, `enableFileSending` FROM `character_cards` WHERE `id` = 'card_1'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("Lyra", c.getString(0))
                assertEquals(0, c.getInt(1))
            }

            // Migrate 6 -> 7 and verify per-character Call Mode voice columns are added cleanly
            EdgeTuneDatabase.MIGRATION_6_7.migrate(db)
            db.query(
                "SELECT `name`, `voicePresetId`, `voicePitchOverride`, `voiceRateOverride`, `voiceNameOverride`, `callSkipActions` FROM `character_cards` WHERE `id` = 'card_1'"
            ).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("Lyra", c.getString(0))
                assertTrue(c.isNull(1))
                assertTrue(c.isNull(2))
                assertTrue(c.isNull(3))
                assertTrue(c.isNull(4))
                assertEquals(1, c.getInt(5))
            }

            // Migrate 7 -> 8 and verify new per-card Roleplay Boost override columns are added cleanly
            EdgeTuneDatabase.MIGRATION_7_8.migrate(db)
            db.query(
                "SELECT `name`, `rpInitiativeOverride`, `rpNsfwOverride`, `rpDynamicOverride` FROM `character_cards` WHERE `id` = 'card_1'"
            ).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("Lyra", c.getString(0))
                assertTrue(c.isNull(1))
                assertTrue(c.isNull(2))
                assertTrue(c.isNull(3))
            }

            db.query("SELECT COUNT(*) FROM `ai_chat_messages` WHERE `sessionId` = 'ai_1'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
            }

            db.execSQL("DELETE FROM `ai_chat_sessions` WHERE `id` = 'ai_1'")
            db.query("SELECT COUNT(*) FROM `ai_chat_messages` WHERE `sessionId` = 'ai_1'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
        } finally {
            db.close()
            helper.close()
            ctx.deleteDatabase(dbName)
        }
    }

    @Test
    fun resolveEffectiveRoleplayBoostPrefersCardOverridesAndFallsBackToGlobal() {
        val global = TuningConfig(
            rpBoostEnabled = true,
            rpBoostStyle = RoleplayBoostStyle.NATURAL,
            rpSceneGroundingEnabled = true,
            rpAntiSlopEnabled = true,
            rpCreativeSamplerEnabled = false
        )

        val inheritedCard = CharacterCardEntity(id = "c1", name = "DefaultChar")
        val inherited = resolveEffectiveRoleplayBoost(inheritedCard, global)
        assertFalse(inherited.isCustomForCard)
        assertTrue(inherited.enabled)
        assertEquals(RoleplayBoostStyle.NATURAL, inherited.style)
        assertFalse(inherited.creativeSampler)

        val customCard = inheritedCard.copy(
            rpBoostEnabledOverride = false,
            rpBoostStyleOverride = RoleplayBoostStyle.PUNCHY.name,
            rpCreativeSamplerOverride = true
        )
        val custom = resolveEffectiveRoleplayBoost(customCard, global)
        assertTrue(custom.isCustomForCard)
        assertFalse(custom.enabled)
        assertEquals(RoleplayBoostStyle.PUNCHY, custom.style)
        assertTrue(custom.creativeSampler)
        assertTrue(custom.sceneGrounding) // falls back to global when null
        assertTrue(custom.antiSlop)

        val applied = custom.applyTo(global)
        assertFalse(applied.rpBoostEnabled)
        assertEquals(RoleplayBoostStyle.PUNCHY, applied.rpBoostStyle)
        assertTrue(applied.rpCreativeSamplerEnabled)

        val reset = resolveEffectiveRoleplayBoost(
            customCard.copy(
                rpBoostEnabledOverride = null,
                rpBoostStyleOverride = null,
                rpAntiSlopOverride = null,
                rpCreativeSamplerOverride = null,
                rpSceneGroundingOverride = null
            ),
            global
        )
        assertFalse(reset.isCustomForCard)
        assertEquals(RoleplayBoostStyle.NATURAL, reset.style)
        assertTrue(reset.enabled)
    }

    @Test
    fun characterCardCodecRoundTripsPerCardRoleplayBoostOverrides() {
        val original = CharacterCardEntity(
            id = "rp_1",
            name = "Vex",
            systemPrompt = "Original card prompt stays intact.",
            rpBoostEnabledOverride = true,
            rpBoostStyleOverride = RoleplayBoostStyle.VIVID.name,
            rpAntiSlopOverride = false,
            rpCreativeSamplerOverride = true,
            rpSceneGroundingOverride = false,
            rpInitiativeOverride = true,
            rpNsfwOverride = true,
            rpDynamicOverride = false
        )
        val json = CharacterCardCodec.encodeV2Json(original)
        val decoded = CharacterCardCodec.parseJson(json)
        assertEquals("Original card prompt stays intact.", decoded.systemPrompt)
        assertEquals(true, decoded.rpBoostEnabledOverride)
        assertEquals(RoleplayBoostStyle.VIVID.name, decoded.rpBoostStyleOverride)
        assertEquals(false, decoded.rpAntiSlopOverride)
        assertEquals(true, decoded.rpCreativeSamplerOverride)
        assertEquals(false, decoded.rpSceneGroundingOverride)
        assertEquals(true, decoded.rpInitiativeOverride)
        assertEquals(true, decoded.rpNsfwOverride)
        assertEquals(false, decoded.rpDynamicOverride)

        val plain = CharacterCardCodec.parseJson(
            CharacterCardCodec.encodeV2Json(CharacterCardEntity(id = "plain", name = "Plain"))
        )
        assertNull(plain.rpBoostEnabledOverride)
        assertNull(plain.rpBoostStyleOverride)
        assertNull(plain.rpInitiativeOverride)
        assertNull(plain.rpNsfwOverride)
        assertNull(plain.rpDynamicOverride)
        assertFalse(plain.hasCustomRpBoost)
    }

    @Test
    fun webSourceCodecFiltersUnsafeUrlsAndAutoTitlesPrompts() {
        val encoded = WebSourceCodec.encode(
            listOf(
                WebSourceRef(1, "Wiki", "https://en.wikipedia.org/wiki/AI", "en.wikipedia.org", "AI overview"),
                WebSourceRef(2, "Bad", "javascript:alert(1)", "evil", "bad"),
                WebSourceRef(3, "Docs", "http://example.com/docs", "example.com", "Docs snippet")
            )
        )
        val decoded = WebSourceCodec.decode(encoded)
        assertEquals(2, decoded.size)
        assertEquals("https://en.wikipedia.org/wiki/AI", decoded[0].url)
        assertEquals("http://example.com/docs", decoded[1].url)

        assertEquals("New Chat", WebSourceCodec.autoTitleFromPrompt("   "))
        assertEquals(
            "Compare Dimensity 8300 vs Snapdragon 8s",
            WebSourceCodec.autoTitleFromPrompt("Compare Dimensity 8300 vs Snapdragon 8s")
        )
        val longTitle = WebSourceCodec.autoTitleFromPrompt(
            "Explain in extreme detail how mobile LPDDR5X memory bandwidth impacts on-device token generation speeds"
        )
        assertTrue(longTitle.endsWith("…"))
        assertTrue(longTitle.length <= 45)
    }

    @Test
    fun parsesInstantAnswerRelatedTopicsAndWikipediaExtractsJson() {
        val iaJson = """
            {
              "AbstractText": "",
              "AbstractURL": "",
              "RelatedTopics": [
                {
                  "Text": "LiteRT - Google's on-device runtime for mobile ML inference.",
                  "FirstURL": "https://duckduckgo.com/LiteRT"
                },
                {
                  "Text": "Bad Link - Should be ignored",
                  "FirstURL": "javascript:alert(1)"
                }
              ]
            }
        """.trimIndent()
        val iaHits = com.example.engine.MicroWebSearch.parseDuckDuckGoInstantAnswerJson(iaJson)
        assertEquals(1, iaHits.size)
        assertEquals("LiteRT", iaHits.first().title)
        assertEquals("https://duckduckgo.com/LiteRT", iaHits.first().url)

        val wikiJson = """
            {
              "query": {
                "pages": {
                  "12345": {
                    "title": "MediaTek Dimensity",
                    "fullurl": "https://en.wikipedia.org/wiki/MediaTek_Dimensity",
                    "extract": "MediaTek Dimensity is a series of ARM-based SoCs for smartphones."
                  }
                }
              }
            }
        """.trimIndent()
        val wikiHits = com.example.engine.MicroWebSearch.parseWikipediaExtractsJson(wikiJson)
        assertEquals(1, wikiHits.size)
        assertEquals("MediaTek Dimensity", wikiHits.first().title)
        assertEquals("https://en.wikipedia.org/wiki/MediaTek_Dimensity", wikiHits.first().url)
    }
}
