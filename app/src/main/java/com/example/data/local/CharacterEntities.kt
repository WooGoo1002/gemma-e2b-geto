package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.model.AlternativeSwipeCodec
import com.example.model.SwipeMetric

@Entity(tableName = "character_cards")
data class CharacterCardEntity(
    @PrimaryKey val id: String,
    val name: String,
    val avatarPath: String? = null,
    val description: String = "",
    val personality: String = "",
    val scenario: String = "",
    val firstMes: String = "",
    val mesExample: String = "",
    val systemPrompt: String = "",
    val postHistoryInstructions: String = "",
    val creatorNotes: String = "",
    val creator: String = "",
    val characterVersion: String = "1.0",
    val tagsCsv: String = "",
    val alternateGreetingsJson: String = "[]",
    val temperatureOverride: Float? = null,
    val topPOverride: Float? = null,
    val topKOverride: Int? = null,
    val activeSessionId: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val lastChattedAtMs: Long = 0L
) {
    val tagsList: List<String>
        get() = tagsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
}

@Entity(
    tableName = "character_chat_sessions",
    foreignKeys = [
        ForeignKey(
            entity = CharacterCardEntity::class,
            parentColumns = ["id"],
            childColumns = ["characterId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["characterId"])]
)
data class CharacterChatSessionEntity(
    @PrimaryKey val id: String,
    val characterId: String,
    val title: String = "Main Chat",
    val memoryNote: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

/**
 * Lightweight summary projection used by the Chat History sub-page.
 */
data class CharacterSessionSummary(
    val session: CharacterChatSessionEntity,
    val messageCount: Int,
    val lastPreview: String,
    val lastRole: String?
)

@Entity(
    tableName = "character_messages",
    foreignKeys = [
        ForeignKey(
            entity = CharacterCardEntity::class,
            parentColumns = ["id"],
            childColumns = ["characterId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["characterId"]), Index(value = ["sessionId"])]
)
data class CharacterMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val characterId: String,
    val sessionId: String = "",
    val role: String, // "user" or "assistant"
    val content: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val backendMode: String? = null,
    val decodeTps: Double? = null,
    val prefillTps: Double? = null,
    val ttftMs: Long? = null,
    val tokenCount: Int? = null,
    val isError: Boolean = false,
    val isPinned: Boolean = false,
    val alternativesJson: String = "[]",
    val activeAlternativeIndex: Int = 0,
    val alternativesMetaJson: String = "[]"
) {
    val alternativesList: List<String>
        get() = AlternativeSwipeCodec.decodeAlternatives(alternativesJson, content)

    val safeActiveIndex: Int
        get() = activeAlternativeIndex.coerceIn(0, (alternativesList.size - 1).coerceAtLeast(0))

    val alternativesMetrics: List<SwipeMetric>
        get() = AlternativeSwipeCodec.decodeMetrics(alternativesMetaJson)
}
