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

    // Character Cards
    @Query("SELECT * FROM character_cards ORDER BY lastChattedAtMs DESC, updatedAtMs DESC")
    fun observeCharacters(): Flow<List<CharacterCardEntity>>

    @Query("SELECT * FROM character_cards WHERE id = :id LIMIT 1")
    suspend fun getCharacterById(id: String): CharacterCardEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCharacter(card: CharacterCardEntity)

    @Query("DELETE FROM character_cards WHERE id = :id")
    suspend fun deleteCharacterById(id: String)

    @Query("UPDATE character_cards SET lastChattedAtMs = :timestampMs WHERE id = :id")
    suspend fun touchCharacterLastChatted(id: String, timestampMs: Long)

    @Query("UPDATE character_cards SET temperatureOverride = :temp, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun updateCharacterTemperature(id: String, temp: Float?, updatedAtMs: Long)

    @Query("UPDATE character_cards SET activeSessionId = :sessionId, lastChattedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun updateCharacterActiveSession(id: String, sessionId: String?, updatedAtMs: Long)

    @Query("UPDATE character_cards SET enableFileSending = :enabled, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun updateCharacterFileSending(id: String, enabled: Boolean, updatedAtMs: Long)

    @Query(
        """
        UPDATE character_cards
        SET voicePresetId = :presetId,
            voicePitchOverride = :pitch,
            voiceRateOverride = :rate,
            voiceNameOverride = :voiceName,
            callSkipActions = :skipActions,
            updatedAtMs = :updatedAtMs
        WHERE id = :id
        """
    )
    suspend fun updateCharacterVoiceSettings(
        id: String,
        presetId: String?,
        pitch: Float?,
        rate: Float?,
        voiceName: String?,
        skipActions: Boolean,
        updatedAtMs: Long
    )

    // Character Chat Sessions (Chat History)
    @Query("SELECT * FROM character_chat_sessions WHERE characterId = :characterId ORDER BY updatedAtMs DESC")
    fun observeSessionsForCharacter(characterId: String): Flow<List<CharacterChatSessionEntity>>

    @Query("SELECT * FROM character_chat_sessions WHERE characterId = :characterId ORDER BY updatedAtMs DESC")
    suspend fun getSessionsForCharacter(characterId: String): List<CharacterChatSessionEntity>

    @Query("SELECT * FROM character_chat_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getSessionById(sessionId: String): CharacterChatSessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: CharacterChatSessionEntity)

    @Query("UPDATE character_chat_sessions SET title = :title, updatedAtMs = :updatedAtMs WHERE id = :sessionId")
    suspend fun renameSession(sessionId: String, title: String, updatedAtMs: Long)

    @Query("UPDATE character_chat_sessions SET memoryNote = :memoryNote, updatedAtMs = :updatedAtMs WHERE id = :sessionId")
    suspend fun updateSessionMemory(sessionId: String, memoryNote: String, updatedAtMs: Long)

    @Query("UPDATE character_chat_sessions SET updatedAtMs = :updatedAtMs WHERE id = :sessionId")
    suspend fun touchSession(sessionId: String, updatedAtMs: Long)

    @Query("DELETE FROM character_chat_sessions WHERE id = :sessionId")
    suspend fun deleteSessionById(sessionId: String)

    // Character Messages (per session + all per character for summaries)
    @Query("SELECT * FROM character_messages WHERE characterId = :characterId ORDER BY createdAtMs ASC, id ASC")
    fun observeAllMessagesForCharacter(characterId: String): Flow<List<CharacterMessageEntity>>

    @Query("SELECT * FROM character_messages WHERE characterId = :characterId AND sessionId = :sessionId ORDER BY createdAtMs ASC, id ASC")
    fun observeMessagesForSession(characterId: String, sessionId: String): Flow<List<CharacterMessageEntity>>

    @Query("SELECT * FROM character_messages WHERE characterId = :characterId AND sessionId = :sessionId ORDER BY createdAtMs ASC, id ASC")
    suspend fun getMessagesForSession(characterId: String, sessionId: String): List<CharacterMessageEntity>

    @Query("SELECT * FROM character_messages WHERE characterId = :characterId ORDER BY createdAtMs ASC, id ASC")
    suspend fun getMessagesForCharacter(characterId: String): List<CharacterMessageEntity>

    @Query("SELECT * FROM character_messages WHERE id = :id LIMIT 1")
    suspend fun getCharacterMessageById(id: Long): CharacterMessageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCharacterMessage(msg: CharacterMessageEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCharacterMessages(msgs: List<CharacterMessageEntity>)

    @Query(
        """
        UPDATE character_messages
        SET content = :content,
            backendMode = :backendMode,
            decodeTps = :decodeTps,
            prefillTps = :prefillTps,
            ttftMs = :ttftMs,
            tokenCount = :tokenCount,
            isError = :isError,
            alternativesJson = :alternativesJson,
            activeAlternativeIndex = :activeAlternativeIndex,
            alternativesMetaJson = :alternativesMetaJson,
            thinkingText = :thinkingText
        WHERE id = :id
        """
    )
    suspend fun updateCharacterMessageFull(
        id: Long,
        content: String,
        backendMode: String?,
        decodeTps: Double?,
        prefillTps: Double?,
        ttftMs: Long?,
        tokenCount: Int?,
        isError: Boolean,
        alternativesJson: String,
        activeAlternativeIndex: Int,
        alternativesMetaJson: String,
        thinkingText: String? = null
    )

    @Query("UPDATE character_messages SET isPinned = :pinned WHERE id = :id")
    suspend fun setCharacterMessagePinned(id: Long, pinned: Boolean)

    @Query("DELETE FROM character_messages WHERE id = :id")
    suspend fun deleteCharacterMessageById(id: Long)

    @Query("DELETE FROM character_messages WHERE characterId = :characterId AND sessionId = :sessionId")
    suspend fun clearMessagesForSession(characterId: String, sessionId: String)

    @Query("DELETE FROM character_messages WHERE characterId = :characterId AND sessionId = :sessionId AND id > :afterMessageId")
    suspend fun deleteMessagesAfter(characterId: String, sessionId: String, afterMessageId: Long)

    @Query("DELETE FROM character_messages WHERE sessionId = :sessionId")
    suspend fun deleteMessagesBySessionId(sessionId: String)

    @Query("DELETE FROM character_messages WHERE characterId = :characterId")
    suspend fun clearMessagesForCharacter(characterId: String)

    @Query(
        """
        UPDATE character_cards
        SET rpBoostEnabledOverride = :enabled,
            rpBoostStyleOverride = :style,
            rpSceneGroundingOverride = :sceneGrounding,
            rpAntiSlopOverride = :antiSlop,
            rpCreativeSamplerOverride = :creativeSampler,
            rpInitiativeOverride = :initiative,
            rpNsfwOverride = :nsfw,
            rpDynamicOverride = :dynamic,
            updatedAtMs = :updatedAtMs
        WHERE id = :id
        """
    )
    suspend fun updateCharacterRoleplayBoost(
        id: String,
        enabled: Boolean?,
        style: String?,
        sceneGrounding: Boolean?,
        antiSlop: Boolean?,
        creativeSampler: Boolean?,
        initiative: Boolean?,
        nsfw: Boolean?,
        dynamic: Boolean?,
        updatedAtMs: Long
    )

    // Standard AI Chat Sessions & Messages
    @Query("SELECT * FROM ai_chat_sessions ORDER BY updatedAtMs DESC")
    fun observeAiChatSessions(): Flow<List<AiChatSessionEntity>>

    @Query("SELECT * FROM ai_chat_sessions ORDER BY updatedAtMs DESC")
    suspend fun getAiChatSessions(): List<AiChatSessionEntity>

    @Query("SELECT * FROM ai_chat_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getAiChatSessionById(sessionId: String): AiChatSessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAiChatSession(session: AiChatSessionEntity)

    @Query("UPDATE ai_chat_sessions SET title = :title, updatedAtMs = :updatedAtMs WHERE id = :sessionId")
    suspend fun renameAiChatSession(sessionId: String, title: String, updatedAtMs: Long)

    @Query("UPDATE ai_chat_sessions SET updatedAtMs = :updatedAtMs WHERE id = :sessionId")
    suspend fun touchAiChatSession(sessionId: String, updatedAtMs: Long)

    @Query("DELETE FROM ai_chat_sessions WHERE id = :sessionId")
    suspend fun deleteAiChatSessionById(sessionId: String)

    @Query("SELECT * FROM ai_chat_messages ORDER BY createdAtMs ASC, id ASC")
    fun observeAllAiChatMessages(): Flow<List<AiChatMessageEntity>>

    @Query("SELECT * FROM ai_chat_messages WHERE sessionId = :sessionId ORDER BY createdAtMs ASC, id ASC")
    fun observeAiChatMessages(sessionId: String): Flow<List<AiChatMessageEntity>>

    @Query("SELECT * FROM ai_chat_messages WHERE sessionId = :sessionId ORDER BY createdAtMs ASC, id ASC")
    suspend fun getAiChatMessages(sessionId: String): List<AiChatMessageEntity>

    @Query("SELECT * FROM ai_chat_messages WHERE id = :id LIMIT 1")
    suspend fun getAiChatMessageById(id: Long): AiChatMessageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAiChatMessage(msg: AiChatMessageEntity): Long

    @Query(
        """
        UPDATE ai_chat_messages
        SET content = :content,
            backendMode = :backendMode,
            decodeTps = :decodeTps,
            prefillTps = :prefillTps,
            ttftMs = :ttftMs,
            tokenCount = :tokenCount,
            isError = :isError,
            alternativesJson = :alternativesJson,
            activeAlternativeIndex = :activeAlternativeIndex,
            alternativesMetaJson = :alternativesMetaJson,
            sourcesJson = :sourcesJson,
            thinkingText = :thinkingText
        WHERE id = :id
        """
    )
    suspend fun updateAiChatMessageFull(
        id: Long,
        content: String,
        backendMode: String?,
        decodeTps: Double?,
        prefillTps: Double?,
        ttftMs: Long?,
        tokenCount: Int?,
        isError: Boolean,
        alternativesJson: String,
        activeAlternativeIndex: Int,
        alternativesMetaJson: String,
        sourcesJson: String,
        thinkingText: String? = null
    )

    @Query("DELETE FROM ai_chat_messages WHERE sessionId = :sessionId")
    suspend fun deleteAiChatMessagesBySessionId(sessionId: String)

    @Query("DELETE FROM ai_chat_messages WHERE id = :id")
    suspend fun deleteAiChatMessageById(id: Long)
}
