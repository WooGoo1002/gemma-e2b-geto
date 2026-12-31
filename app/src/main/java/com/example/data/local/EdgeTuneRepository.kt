package com.example.data.local

import com.example.model.AlternativeSwipeCodec
import com.example.model.RoleplayBoostStyle
import com.example.model.SwipeMetric
import com.example.model.WebSourceRef
import kotlinx.coroutines.flow.Flow

class EdgeTuneRepository(private val dao: EdgeTuneDao) {
    val runs: Flow<List<BenchmarkRun>> = dao.observeRuns()
    val presets: Flow<List<TuningPreset>> = dao.observePresets()
    val characters: Flow<List<CharacterCardEntity>> = dao.observeCharacters()

    suspend fun saveRun(run: BenchmarkRun) = dao.insertRun(run)

    suspend fun deleteRun(id: Long) = dao.deleteRunById(id)

    suspend fun clearAllRuns() = dao.clearAllRuns()

    suspend fun savePreset(preset: TuningPreset) = dao.insertPreset(preset)

    fun observeSessions(characterId: String): Flow<List<CharacterChatSessionEntity>> =
        dao.observeSessionsForCharacter(characterId)

    fun observeAllCharacterMessages(characterId: String): Flow<List<CharacterMessageEntity>> =
        dao.observeAllMessagesForCharacter(characterId)

    fun observeSessionMessages(characterId: String, sessionId: String): Flow<List<CharacterMessageEntity>> =
        dao.observeMessagesForSession(characterId, sessionId)

    suspend fun getCharacterById(id: String): CharacterCardEntity? = dao.getCharacterById(id)

    suspend fun getSessionsForCharacter(characterId: String): List<CharacterChatSessionEntity> =
        dao.getSessionsForCharacter(characterId)

    suspend fun getSessionById(sessionId: String): CharacterChatSessionEntity? =
        dao.getSessionById(sessionId)

    suspend fun saveSession(session: CharacterChatSessionEntity) = dao.upsertSession(session)

    suspend fun renameSession(sessionId: String, title: String) =
        dao.renameSession(sessionId, title.trim().ifEmpty { "Chat" }, System.currentTimeMillis())

    suspend fun updateSessionMemory(sessionId: String, memoryNote: String) =
        dao.updateSessionMemory(sessionId, memoryNote.trim(), System.currentTimeMillis())

    suspend fun touchSession(sessionId: String, timestampMs: Long = System.currentTimeMillis()) =
        dao.touchSession(sessionId, timestampMs)

    suspend fun deleteSession(sessionId: String) {
        dao.deleteMessagesBySessionId(sessionId)
        dao.deleteSessionById(sessionId)
    }

    suspend fun setCharacterActiveSession(characterId: String, sessionId: String?) =
        dao.updateCharacterActiveSession(characterId, sessionId, System.currentTimeMillis())

    suspend fun getSessionMessages(characterId: String, sessionId: String): List<CharacterMessageEntity> =
        dao.getMessagesForSession(characterId, sessionId)

    suspend fun getCharacterMessages(characterId: String): List<CharacterMessageEntity> =
        dao.getMessagesForCharacter(characterId)

    suspend fun getCharacterMessageById(id: Long): CharacterMessageEntity? =
        dao.getCharacterMessageById(id)

    suspend fun saveCharacter(card: CharacterCardEntity) = dao.upsertCharacter(card)

    suspend fun deleteCharacter(id: String) = dao.deleteCharacterById(id)

    suspend fun touchCharacter(id: String, timestampMs: Long = System.currentTimeMillis()) =
        dao.touchCharacterLastChatted(id, timestampMs)

    suspend fun updateCharacterTemperature(id: String, temp: Float?) =
        dao.updateCharacterTemperature(id, temp, System.currentTimeMillis())

    suspend fun updateCharacterFileSending(id: String, enabled: Boolean) =
        dao.updateCharacterFileSending(id, enabled, System.currentTimeMillis())

    suspend fun updateCharacterVoiceSettings(
        id: String,
        presetId: String?,
        pitch: Float?,
        rate: Float?,
        voiceName: String?,
        skipActions: Boolean
    ) = dao.updateCharacterVoiceSettings(
        id = id,
        presetId = presetId,
        pitch = pitch,
        rate = rate,
        voiceName = voiceName,
        skipActions = skipActions,
        updatedAtMs = System.currentTimeMillis()
    )

    suspend fun addCharacterMessage(msg: CharacterMessageEntity): Long = dao.insertCharacterMessage(msg)

    suspend fun addCharacterMessages(msgs: List<CharacterMessageEntity>) = dao.insertCharacterMessages(msgs)

    suspend fun updateCharacterMessageFull(
        id: Long,
        content: String,
        backendMode: String?,
        decodeTps: Double?,
        prefillTps: Double?,
        ttftMs: Long?,
        tokenCount: Int?,
        isError: Boolean,
        alternatives: List<String>,
        activeIndex: Int,
        metrics: List<SwipeMetric>,
        thinkingText: String? = null
    ) {
        val safeAlts = if (alternatives.isEmpty()) listOf(content) else alternatives
        val safeIdx = activeIndex.coerceIn(0, safeAlts.lastIndex)
        dao.updateCharacterMessageFull(
            id = id,
            content = content,
            backendMode = backendMode,
            decodeTps = decodeTps,
            prefillTps = prefillTps,
            ttftMs = ttftMs,
            tokenCount = tokenCount,
            isError = isError,
            alternativesJson = AlternativeSwipeCodec.encodeAlternatives(safeAlts),
            activeAlternativeIndex = safeIdx,
            alternativesMetaJson = AlternativeSwipeCodec.encodeMetrics(metrics),
            thinkingText = thinkingText
        )
    }

    suspend fun setCharacterMessagePinned(id: Long, pinned: Boolean) =
        dao.setCharacterMessagePinned(id, pinned)

    suspend fun deleteCharacterMessage(id: Long) = dao.deleteCharacterMessageById(id)

    suspend fun deleteMessagesAfter(characterId: String, sessionId: String, afterMessageId: Long) =
        dao.deleteMessagesAfter(characterId, sessionId, afterMessageId)

    suspend fun clearSessionMessages(characterId: String, sessionId: String) =
        dao.clearMessagesForSession(characterId, sessionId)

    suspend fun clearCharacterMessages(characterId: String) = dao.clearMessagesForCharacter(characterId)

    suspend fun updateCharacterRoleplayBoost(
        characterId: String,
        enabled: Boolean?,
        style: RoleplayBoostStyle?,
        sceneGrounding: Boolean?,
        antiSlop: Boolean?,
        creativeSampler: Boolean?,
        initiative: Boolean? = null,
        nsfw: Boolean? = null,
        dynamic: Boolean? = null
    ) = dao.updateCharacterRoleplayBoost(
        id = characterId,
        enabled = enabled,
        style = style?.name,
        sceneGrounding = sceneGrounding,
        antiSlop = antiSlop,
        creativeSampler = creativeSampler,
        initiative = initiative,
        nsfw = nsfw,
        dynamic = dynamic,
        updatedAtMs = System.currentTimeMillis()
    )

    // Standard AI Chat History
    val aiChatSessions: Flow<List<AiChatSessionEntity>> = dao.observeAiChatSessions()
    val allAiChatMessages: Flow<List<AiChatMessageEntity>> = dao.observeAllAiChatMessages()

    fun observeAiChatMessages(sessionId: String): Flow<List<AiChatMessageEntity>> =
        dao.observeAiChatMessages(sessionId)

    suspend fun getAiChatSessions(): List<AiChatSessionEntity> = dao.getAiChatSessions()

    suspend fun getAiChatSessionById(sessionId: String): AiChatSessionEntity? =
        dao.getAiChatSessionById(sessionId)

    suspend fun saveAiChatSession(session: AiChatSessionEntity) = dao.upsertAiChatSession(session)

    suspend fun renameAiChatSession(sessionId: String, title: String) =
        dao.renameAiChatSession(sessionId, title.trim().ifEmpty { "New Chat" }, System.currentTimeMillis())

    suspend fun touchAiChatSession(sessionId: String, timestampMs: Long = System.currentTimeMillis()) =
        dao.touchAiChatSession(sessionId, timestampMs)

    suspend fun deleteAiChatSession(sessionId: String) {
        dao.deleteAiChatMessagesBySessionId(sessionId)
        dao.deleteAiChatSessionById(sessionId)
    }

    suspend fun getAiChatMessages(sessionId: String): List<AiChatMessageEntity> =
        dao.getAiChatMessages(sessionId)

    suspend fun getAiChatMessageById(id: Long): AiChatMessageEntity? =
        dao.getAiChatMessageById(id)

    suspend fun addAiChatMessage(msg: AiChatMessageEntity): Long = dao.insertAiChatMessage(msg)

    suspend fun updateAiChatMessageFull(
        id: Long,
        content: String,
        backendMode: String?,
        decodeTps: Double?,
        prefillTps: Double?,
        ttftMs: Long?,
        tokenCount: Int?,
        isError: Boolean,
        alternatives: List<String>,
        activeIndex: Int,
        metrics: List<SwipeMetric>,
        sources: List<WebSourceRef>,
        thinkingText: String? = null
    ) {
        val safeAlts = if (alternatives.isEmpty()) listOf(content) else alternatives
        val safeIdx = activeIndex.coerceIn(0, safeAlts.lastIndex)
        dao.updateAiChatMessageFull(
            id = id,
            content = content,
            backendMode = backendMode,
            decodeTps = decodeTps,
            prefillTps = prefillTps,
            ttftMs = ttftMs,
            tokenCount = tokenCount,
            isError = isError,
            alternativesJson = AlternativeSwipeCodec.encodeAlternatives(safeAlts),
            activeAlternativeIndex = safeIdx,
            alternativesMetaJson = AlternativeSwipeCodec.encodeMetrics(metrics),
            sourcesJson = WebSourceCodec.encode(sources),
            thinkingText = thinkingText
        )
    }

    suspend fun deleteAiChatMessage(id: Long) = dao.deleteAiChatMessageById(id)

    suspend fun seedBuiltInPresetsIfNeeded() {
        if (dao.presetCount() > 0) return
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
                    name = "Hybrid • IR FP16 + YNN 3T",
                    preferredBackend = "HYBRID",
                    cpuThreads = 3,
                    maxContextTokens = 2048,
                    enableDiskCache = true,
                    enableSlidingWindowOpt = true,
                    enableMtpProjection = false,
                    temperature = 0.7f,
                    topK = 16,
                    topP = 0.9f,
                    notes = "GPU IR FP16 prefill burst + 3T YNNPACK AUTO decode with 1× A715 OS headroom.",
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
