package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.model.AlternativeSwipeCodec
import com.example.model.RoleplayBoostStyle
import com.example.model.SwipeMetric
import com.example.model.TuningConfig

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
    val rpBoostEnabledOverride: Boolean? = null,
    val rpBoostStyleOverride: String? = null,
    val rpAntiSlopOverride: Boolean? = null,
    val rpCreativeSamplerOverride: Boolean? = null,
    val rpSceneGroundingOverride: Boolean? = null,
    val rpInitiativeOverride: Boolean? = null,
    val rpNsfwOverride: Boolean? = null,
    val rpDynamicOverride: Boolean? = null,
    val activeSessionId: String? = null,
    val enableFileSending: Boolean = false,
    val voicePresetId: String? = null,
    val voicePitchOverride: Float? = null,
    val voiceRateOverride: Float? = null,
    val voiceNameOverride: String? = null,
    val callSkipActions: Boolean = true,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val lastChattedAtMs: Long = 0L
) {
    val tagsList: List<String>
        get() = tagsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    val isShortened: Boolean
        get() = tagsList.any { it.equals("shorten", ignoreCase = true) || it.equals("shortened", ignoreCase = true) }

    val hasCustomRpBoost: Boolean
        get() = rpBoostEnabledOverride != null ||
            rpBoostStyleOverride != null ||
            rpAntiSlopOverride != null ||
            rpCreativeSamplerOverride != null ||
            rpSceneGroundingOverride != null ||
            rpInitiativeOverride != null ||
            rpNsfwOverride != null ||
            rpDynamicOverride != null
}

data class ResolvedRoleplayBoost(
    val enabled: Boolean,
    val style: RoleplayBoostStyle,
    val sceneGrounding: Boolean,
    val antiSlop: Boolean,
    val creativeSampler: Boolean,
    val initiative: Boolean = false,
    val nsfw: Boolean = false,
    val dynamic: Boolean = false,
    val isCustomForCard: Boolean
) {
    fun applyTo(globalConfig: TuningConfig): TuningConfig = globalConfig.copy(
        rpBoostEnabled = enabled,
        rpBoostStyle = style,
        rpSceneGroundingEnabled = sceneGrounding,
        rpAntiSlopEnabled = antiSlop,
        rpCreativeSamplerEnabled = creativeSampler,
        rpInitiativeEnabled = initiative,
        rpNsfwEnabled = nsfw,
        rpDynamicEnabled = dynamic
    )
}

fun resolveEffectiveRoleplayBoost(
    card: CharacterCardEntity?,
    globalConfig: TuningConfig
): ResolvedRoleplayBoost {
    if (card == null || !card.hasCustomRpBoost) {
        return ResolvedRoleplayBoost(
            enabled = globalConfig.rpBoostEnabled,
            style = globalConfig.rpBoostStyle,
            sceneGrounding = globalConfig.rpSceneGroundingEnabled,
            antiSlop = globalConfig.rpAntiSlopEnabled,
            creativeSampler = globalConfig.rpCreativeSamplerEnabled,
            initiative = globalConfig.rpInitiativeEnabled,
            nsfw = globalConfig.rpNsfwEnabled,
            dynamic = globalConfig.rpDynamicEnabled,
            isCustomForCard = false
        )
    }
    val parsedStyle = card.rpBoostStyleOverride?.let { raw ->
        runCatching { RoleplayBoostStyle.valueOf(raw) }.getOrNull()
    } ?: globalConfig.rpBoostStyle
    return ResolvedRoleplayBoost(
        enabled = card.rpBoostEnabledOverride ?: globalConfig.rpBoostEnabled,
        style = parsedStyle,
        sceneGrounding = card.rpSceneGroundingOverride ?: globalConfig.rpSceneGroundingEnabled,
        antiSlop = card.rpAntiSlopOverride ?: globalConfig.rpAntiSlopEnabled,
        creativeSampler = card.rpCreativeSamplerOverride ?: globalConfig.rpCreativeSamplerEnabled,
        initiative = card.rpInitiativeOverride ?: globalConfig.rpInitiativeEnabled,
        nsfw = card.rpNsfwOverride ?: globalConfig.rpNsfwEnabled,
        dynamic = card.rpDynamicOverride ?: globalConfig.rpDynamicEnabled,
        isCustomForCard = true
    )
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
    val alternativesMetaJson: String = "[]",
    val thinkingText: String? = null,
    val attachmentsJson: String = "[]"
) {
    val alternativesList: List<String>
        get() = AlternativeSwipeCodec.decodeAlternatives(alternativesJson, content)

    val safeActiveIndex: Int
        get() = activeAlternativeIndex.coerceIn(0, (alternativesList.size - 1).coerceAtLeast(0))

    val alternativesMetrics: List<SwipeMetric>
        get() = AlternativeSwipeCodec.decodeMetrics(alternativesMetaJson)

    val attachmentsList: List<com.example.model.ChatAttachment>
        get() = com.example.model.AttachmentCodec.decode(attachmentsJson)
}
