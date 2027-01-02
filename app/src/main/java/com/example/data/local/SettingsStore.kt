package com.example.data.local

import android.content.Context
import android.content.SharedPreferences
import com.example.model.AppColorTheme
import com.example.model.AppThemeMode
import com.example.model.BackendMode
import com.example.model.EngineActivationType
import com.example.model.LiveMonitorConfig
import com.example.model.LocalServerConfig
import com.example.model.NpuDispatchSource
import com.example.model.RoleplayBoostStyle
import com.example.model.SearchSmartSettings
import com.example.model.ServerBindMode
import com.example.model.SpeculativeMode
import com.example.model.TranscribeEngineMode
import com.example.model.TranscribeRecordMode
import com.example.model.TuningConfig

/**
 * Durable local settings store backed by SharedPreferences so all tuning parameters,
 * chat backend/temperature, persona name, lab collapse states, and server config survive
 * app restarts and APK updates.
 */
class SettingsStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadTuningConfig(): TuningConfig {
        val defaults = TuningConfig()
        val backend = runCatching {
            BackendMode.valueOf(prefs.getString(KEY_PREFERRED_BACKEND, defaults.preferredBackend.name) ?: defaults.preferredBackend.name)
        }.getOrDefault(defaults.preferredBackend)
        val activation = runCatching {
            EngineActivationType.valueOf(prefs.getString(KEY_ACTIVATION_TYPE, defaults.activationType.name) ?: defaults.activationType.name)
        }.getOrDefault(defaults.activationType)
        val speculative = runCatching {
            SpeculativeMode.valueOf(prefs.getString(KEY_SPECULATIVE_MODE, defaults.speculativeMode.name) ?: defaults.speculativeMode.name)
        }.getOrDefault(defaults.speculativeMode)

        val gpuActivation = runCatching {
            EngineActivationType.valueOf(prefs.getString(KEY_GPU_ACTIVATION_TYPE, defaults.gpuActivationType.name) ?: defaults.gpuActivationType.name)
        }.getOrDefault(defaults.gpuActivationType)
        val cpuActivation = runCatching {
            EngineActivationType.valueOf(prefs.getString(KEY_CPU_ACTIVATION_TYPE, defaults.cpuActivationType.name) ?: defaults.cpuActivationType.name)
        }.getOrDefault(defaults.cpuActivationType)
        val rpStyle = runCatching {
            RoleplayBoostStyle.valueOf(prefs.getString(KEY_RP_BOOST_STYLE, defaults.rpBoostStyle.name) ?: defaults.rpBoostStyle.name)
        }.getOrDefault(defaults.rpBoostStyle)
        val npuDispatchSource = runCatching {
            NpuDispatchSource.valueOf(prefs.getString(KEY_NPU_DISPATCH_SOURCE, defaults.npuDispatchSource.name) ?: defaults.npuDispatchSource.name)
        }.getOrDefault(defaults.npuDispatchSource)

        return TuningConfig(
            presetName = prefs.getString(KEY_PRESET_NAME, defaults.presetName) ?: defaults.presetName,
            preferredBackend = backend,
            cpuThreads = prefs.getInt(KEY_CPU_THREADS, defaults.cpuThreads).coerceIn(1, 8),
            maxContextTokens = prefs.getInt(KEY_MAX_CONTEXT_TOKENS, defaults.maxContextTokens).coerceIn(512, 8192),
            promptTokensModel = prefs.getInt(KEY_PROMPT_TOKENS_MODEL, defaults.promptTokensModel).coerceIn(64, 4096),
            enableDiskCache = prefs.getBoolean(KEY_ENABLE_DISK_CACHE, defaults.enableDiskCache),
            enableSlidingWindowOpt = prefs.getBoolean(KEY_ENABLE_SLIDING_WINDOW, defaults.enableSlidingWindowOpt),
            enableYnnpack = prefs.getBoolean(KEY_ENABLE_YNNPACK, defaults.enableYnnpack),
            gpuUseIrModel = prefs.getBoolean(KEY_GPU_USE_IR_MODEL, defaults.gpuUseIrModel),
            filterKvChannels = prefs.getBoolean(KEY_FILTER_KV_CHANNELS, defaults.filterKvChannels),
            activationType = activation,
            gpuActivationType = gpuActivation,
            cpuActivationType = cpuActivation,
            smartContextTrim = prefs.getBoolean(KEY_SMART_CONTEXT_TRIM, defaults.smartContextTrim),
            contextShiftKeepGreeting = prefs.getBoolean(KEY_CONTEXT_SHIFT_KEEP_GREETING, defaults.contextShiftKeepGreeting),
            contextShiftDiscardPct = prefs.getInt(KEY_CONTEXT_SHIFT_DISCARD_PCT, defaults.contextShiftDiscardPct).coerceIn(15, 50),
            speculativeMode = speculative,
            speculativeLenience = prefs.getFloat(KEY_SPECULATIVE_LENIENCE, defaults.speculativeLenience).coerceIn(0f, 1f),
            boostWorkerPriority = prefs.getBoolean(KEY_BOOST_WORKER_PRIORITY, defaults.boostWorkerPriority),
            pinBigCoresOnly = prefs.getBoolean(KEY_PIN_BIG_CORES, defaults.pinBigCoresOnly),
            cpuAffinityMask = prefs.getString(KEY_CPU_AFFINITY_MASK, defaults.cpuAffinityMask) ?: defaults.cpuAffinityMask,
            useRawSessionPath = prefs.getBoolean(KEY_USE_RAW_SESSION, defaults.useRawSessionPath),
            benchmarkPrefillTokens = prefs.getInt(KEY_BENCH_PREFILL_TOKENS, defaults.benchmarkPrefillTokens).coerceIn(64, 4096),
            benchmarkDecodeTokens = prefs.getInt(KEY_BENCH_DECODE_TOKENS, defaults.benchmarkDecodeTokens).coerceIn(16, 2048),
            temperature = prefs.getFloat(KEY_TEMPERATURE, defaults.temperature).coerceIn(0f, 2f),
            topK = prefs.getInt(KEY_TOP_K, defaults.topK).coerceIn(1, 128),
            topP = prefs.getFloat(KEY_TOP_P, defaults.topP).coerceIn(0.1f, 1f),
            enableThinking = prefs.getBoolean(KEY_ENABLE_THINKING, defaults.enableThinking),
            enableKvCloneCheckpoint = prefs.getBoolean(KEY_ENABLE_KV_CLONE, defaults.enableKvCloneCheckpoint),
            enableL3TopKGuard = prefs.getBoolean(KEY_ENABLE_L3_TOPK_GUARD, defaults.enableL3TopKGuard),
            offloadVisionAudioToNpu = prefs.getBoolean(KEY_OFFLOAD_VISION_AUDIO_NPU, defaults.offloadVisionAudioToNpu),
            npuDispatchSource = npuDispatchSource,
            rpBoostEnabled = prefs.getBoolean(KEY_RP_BOOST_ENABLED, defaults.rpBoostEnabled),
            rpBoostStyle = rpStyle,
            rpAntiSlopEnabled = prefs.getBoolean(KEY_RP_ANTI_SLOP, defaults.rpAntiSlopEnabled),
            rpCreativeSamplerEnabled = prefs.getBoolean(KEY_RP_CREATIVE_SAMPLER, defaults.rpCreativeSamplerEnabled),
            rpSceneGroundingEnabled = prefs.getBoolean(KEY_RP_SCENE_GROUNDING, defaults.rpSceneGroundingEnabled),
            rpInitiativeEnabled = prefs.getBoolean(KEY_RP_INITIATIVE, defaults.rpInitiativeEnabled),
            rpNsfwEnabled = prefs.getBoolean(KEY_RP_NSFW, defaults.rpNsfwEnabled),
            rpDynamicEnabled = prefs.getBoolean(KEY_RP_DYNAMIC, defaults.rpDynamicEnabled)
        )
    }

    fun saveTuningConfig(cfg: TuningConfig) {
        prefs.edit()
            .putString(KEY_PRESET_NAME, cfg.presetName)
            .putString(KEY_PREFERRED_BACKEND, cfg.preferredBackend.name)
            .putInt(KEY_CPU_THREADS, cfg.cpuThreads)
            .putInt(KEY_MAX_CONTEXT_TOKENS, cfg.maxContextTokens)
            .putInt(KEY_PROMPT_TOKENS_MODEL, cfg.promptTokensModel)
            .putBoolean(KEY_ENABLE_DISK_CACHE, cfg.enableDiskCache)
            .putBoolean(KEY_ENABLE_SLIDING_WINDOW, cfg.enableSlidingWindowOpt)
            .putBoolean(KEY_ENABLE_YNNPACK, cfg.enableYnnpack)
            .putBoolean(KEY_GPU_USE_IR_MODEL, cfg.gpuUseIrModel)
            .putBoolean(KEY_FILTER_KV_CHANNELS, cfg.filterKvChannels)
            .putString(KEY_ACTIVATION_TYPE, cfg.activationType.name)
            .putString(KEY_GPU_ACTIVATION_TYPE, cfg.gpuActivationType.name)
            .putString(KEY_CPU_ACTIVATION_TYPE, cfg.cpuActivationType.name)
            .putBoolean(KEY_SMART_CONTEXT_TRIM, cfg.smartContextTrim)
            .putBoolean(KEY_CONTEXT_SHIFT_KEEP_GREETING, cfg.contextShiftKeepGreeting)
            .putInt(KEY_CONTEXT_SHIFT_DISCARD_PCT, cfg.contextShiftDiscardPct.coerceIn(15, 50))
            .putString(KEY_SPECULATIVE_MODE, cfg.speculativeMode.name)
            .putFloat(KEY_SPECULATIVE_LENIENCE, cfg.speculativeLenience)
            .putBoolean(KEY_BOOST_WORKER_PRIORITY, cfg.boostWorkerPriority)
            .putBoolean(KEY_PIN_BIG_CORES, cfg.pinBigCoresOnly)
            .putString(KEY_CPU_AFFINITY_MASK, cfg.cpuAffinityMask)
            .putBoolean(KEY_USE_RAW_SESSION, cfg.useRawSessionPath)
            .putInt(KEY_BENCH_PREFILL_TOKENS, cfg.benchmarkPrefillTokens)
            .putInt(KEY_BENCH_DECODE_TOKENS, cfg.benchmarkDecodeTokens)
            .putFloat(KEY_TEMPERATURE, cfg.temperature)
            .putInt(KEY_TOP_K, cfg.topK)
            .putFloat(KEY_TOP_P, cfg.topP)
            .putBoolean(KEY_ENABLE_THINKING, cfg.enableThinking)
            .putBoolean(KEY_ENABLE_KV_CLONE, cfg.enableKvCloneCheckpoint)
            .putBoolean(KEY_ENABLE_L3_TOPK_GUARD, cfg.enableL3TopKGuard)
            .putBoolean(KEY_OFFLOAD_VISION_AUDIO_NPU, cfg.offloadVisionAudioToNpu)
            .putString(KEY_NPU_DISPATCH_SOURCE, cfg.npuDispatchSource.name)
            .putBoolean(KEY_RP_BOOST_ENABLED, cfg.rpBoostEnabled)
            .putString(KEY_RP_BOOST_STYLE, cfg.rpBoostStyle.name)
            .putBoolean(KEY_RP_ANTI_SLOP, cfg.rpAntiSlopEnabled)
            .putBoolean(KEY_RP_CREATIVE_SAMPLER, cfg.rpCreativeSamplerEnabled)
            .putBoolean(KEY_RP_SCENE_GROUNDING, cfg.rpSceneGroundingEnabled)
            .putBoolean(KEY_RP_INITIATIVE, cfg.rpInitiativeEnabled)
            .putBoolean(KEY_RP_NSFW, cfg.rpNsfwEnabled)
            .putBoolean(KEY_RP_DYNAMIC, cfg.rpDynamicEnabled)
            .apply()
    }

    fun loadServerConfig(): LocalServerConfig {
        val defaults = LocalServerConfig()
        val bindMode = runCatching {
            ServerBindMode.valueOf(prefs.getString(KEY_SERVER_BIND_MODE, defaults.bindMode.name) ?: defaults.bindMode.name)
        }.getOrDefault(defaults.bindMode)
        val backend = runCatching {
            BackendMode.valueOf(prefs.getString(KEY_SERVER_BACKEND, defaults.backendMode.name) ?: defaults.backendMode.name)
        }.getOrDefault(defaults.backendMode)

        return LocalServerConfig(
            port = prefs.getInt(KEY_SERVER_PORT, defaults.port).coerceIn(1024, 65535),
            bindMode = bindMode,
            backendMode = backend,
            spoofLlamaCpp = prefs.getBoolean(KEY_SERVER_SPOOF, defaults.spoofLlamaCpp),
            spoofedModelId = prefs.getString(KEY_SERVER_MODEL_ID, defaults.spoofedModelId) ?: defaults.spoofedModelId,
            acceptAnyModelAlias = prefs.getBoolean(KEY_SERVER_ACCEPT_ANY_MODEL, defaults.acceptAnyModelAlias),
            apiKey = prefs.getString(KEY_SERVER_API_KEY, defaults.apiKey) ?: defaults.apiKey
        )
    }

    fun saveServerConfig(cfg: LocalServerConfig) {
        prefs.edit()
            .putInt(KEY_SERVER_PORT, cfg.port)
            .putString(KEY_SERVER_BIND_MODE, cfg.bindMode.name)
            .putString(KEY_SERVER_BACKEND, cfg.backendMode.name)
            .putBoolean(KEY_SERVER_SPOOF, cfg.spoofLlamaCpp)
            .putString(KEY_SERVER_MODEL_ID, cfg.spoofedModelId)
            .putBoolean(KEY_SERVER_ACCEPT_ANY_MODEL, cfg.acceptAnyModelAlias)
            .putString(KEY_SERVER_API_KEY, cfg.apiKey)
            .apply()
    }

    fun loadChatBackend(): BackendMode =
        runCatching {
            BackendMode.valueOf(prefs.getString(KEY_CHAT_BACKEND, BackendMode.CPU.name) ?: BackendMode.CPU.name)
        }.getOrDefault(BackendMode.CPU)

    fun saveChatBackend(mode: BackendMode) {
        prefs.edit().putString(KEY_CHAT_BACKEND, mode.name).apply()
    }

    fun loadUserPersonaName(): String =
        prefs.getString(KEY_USER_PERSONA_NAME, "User")?.trim().takeUnless { it.isNullOrEmpty() } ?: "User"

    fun saveUserPersonaName(name: String) {
        val clean = name.trim().ifEmpty { "User" }
        prefs.edit().putString(KEY_USER_PERSONA_NAME, clean).apply()
    }

    fun loadUserPersonaDescription(): String =
        prefs.getString(KEY_USER_PERSONA_DESC, "")?.trim().orEmpty()

    fun saveUserPersonaDescription(description: String) {
        prefs.edit().putString(KEY_USER_PERSONA_DESC, description.trim()).apply()
    }

    fun loadGpuLabExpanded(): Boolean = prefs.getBoolean(KEY_GPU_LAB_EXPANDED, false)

    fun saveGpuLabExpanded(expanded: Boolean) {
        prefs.edit().putBoolean(KEY_GPU_LAB_EXPANDED, expanded).apply()
    }

    fun loadCpuLabExpanded(): Boolean = prefs.getBoolean(KEY_CPU_LAB_EXPANDED, false)

    fun saveCpuLabExpanded(expanded: Boolean) {
        prefs.edit().putBoolean(KEY_CPU_LAB_EXPANDED, expanded).apply()
    }

    fun loadNpuLabExpanded(): Boolean = prefs.getBoolean(KEY_NPU_LAB_EXPANDED, false)

    fun saveNpuLabExpanded(expanded: Boolean) {
        prefs.edit().putBoolean(KEY_NPU_LAB_EXPANDED, expanded).apply()
    }

    fun loadChatFontSizeSp(): Int = prefs.getInt(KEY_CHAT_FONT_SIZE_SP, DEFAULT_CHAT_FONT_SIZE_SP).coerceIn(12, 24)

    fun saveChatFontSizeSp(fontSizeSp: Int) {
        prefs.edit().putInt(KEY_CHAT_FONT_SIZE_SP, fontSizeSp.coerceIn(12, 24)).apply()
    }

    fun loadAppThemeMode(): AppThemeMode =
        runCatching {
            AppThemeMode.valueOf(prefs.getString(KEY_APP_THEME_MODE, AppThemeMode.SYSTEM.name) ?: AppThemeMode.SYSTEM.name)
        }.getOrDefault(AppThemeMode.SYSTEM)

    fun saveAppThemeMode(mode: AppThemeMode) {
        prefs.edit().putString(KEY_APP_THEME_MODE, mode.name).apply()
    }

    fun loadAppColorTheme(): AppColorTheme =
        runCatching {
            AppColorTheme.valueOf(prefs.getString(KEY_APP_COLOR_THEME, AppColorTheme.DYNAMIC.name) ?: AppColorTheme.DYNAMIC.name)
        }.getOrDefault(AppColorTheme.DYNAMIC)

    fun saveAppColorTheme(theme: AppColorTheme) {
        prefs.edit().putString(KEY_APP_COLOR_THEME, theme.name).apply()
    }

    fun loadWebSearchEnabled(): Boolean = prefs.getBoolean(KEY_WEB_SEARCH_ENABLED, false)

    fun saveWebSearchEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WEB_SEARCH_ENABLED, enabled).apply()
    }

    fun loadFrontierModeEnabled(): Boolean = prefs.getBoolean(KEY_FRONTIER_MODE_ENABLED, true)

    fun saveFrontierModeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_FRONTIER_MODE_ENABLED, enabled).apply()
    }

    fun loadSearchSmartSettings(): SearchSmartSettings = SearchSmartSettings(
        tokenBudget = prefs.getInt(KEY_SEARCH_TOKEN_BUDGET, SearchSmartSettings.DEFAULT_TOKEN_BUDGET)
            .coerceIn(SearchSmartSettings.MIN_TOKEN_BUDGET, SearchSmartSettings.MAX_TOKEN_BUDGET),
        smartCondenseEnabled = prefs.getBoolean(KEY_SEARCH_SMART_CONDENSE, false),
        deepPageFetchEnabled = prefs.getBoolean(KEY_SEARCH_DEEP_FETCH, false),
        readerFallbackEnabled = prefs.getBoolean(KEY_SEARCH_READER_FALLBACK, false)
    )

    fun saveSearchSmartSettings(settings: SearchSmartSettings) {
        prefs.edit()
            .putInt(KEY_SEARCH_TOKEN_BUDGET, settings.safeTokenBudget)
            .putBoolean(KEY_SEARCH_SMART_CONDENSE, settings.smartCondenseEnabled)
            .putBoolean(KEY_SEARCH_DEEP_FETCH, settings.deepPageFetchEnabled)
            .putBoolean(KEY_SEARCH_READER_FALLBACK, settings.readerFallbackEnabled)
            .apply()
    }

    fun loadActiveAiChatSessionId(): String? =
        prefs.getString(KEY_ACTIVE_AI_CHAT_SESSION_ID, null)?.takeIf { it.isNotBlank() }

    fun saveActiveAiChatSessionId(sessionId: String?) {
        prefs.edit().putString(KEY_ACTIVE_AI_CHAT_SESSION_ID, sessionId).apply()
    }

    fun loadImageMaxEdgePx(): Int =
        prefs.getInt(KEY_IMAGE_MAX_EDGE_PX, 768).coerceIn(256, 2048)

    fun saveImageMaxEdgePx(px: Int) {
        prefs.edit().putInt(KEY_IMAGE_MAX_EDGE_PX, px.coerceIn(256, 2048)).apply()
    }

    fun loadTranscribeEngineMode(): TranscribeEngineMode =
        runCatching {
            TranscribeEngineMode.valueOf(
                prefs.getString(KEY_TRANSCRIBE_ENGINE_MODE, TranscribeEngineMode.LIVE_FAST.name)
                    ?: TranscribeEngineMode.LIVE_FAST.name
            )
        }.getOrDefault(TranscribeEngineMode.LIVE_FAST)

    fun saveTranscribeEngineMode(mode: TranscribeEngineMode) {
        prefs.edit().putString(KEY_TRANSCRIBE_ENGINE_MODE, mode.name).apply()
    }

    fun loadTranscribeRecordMode(): TranscribeRecordMode =
        runCatching {
            TranscribeRecordMode.valueOf(
                prefs.getString(KEY_TRANSCRIBE_RECORD_MODE, TranscribeRecordMode.TOGGLE.name)
                    ?: TranscribeRecordMode.TOGGLE.name
            )
        }.getOrDefault(TranscribeRecordMode.TOGGLE)

    fun saveTranscribeRecordMode(mode: TranscribeRecordMode) {
        prefs.edit().putString(KEY_TRANSCRIBE_RECORD_MODE, mode.name).apply()
    }

    fun loadTranscribeNoiseGateEnabled(): Boolean =
        prefs.getBoolean(KEY_TRANSCRIBE_NOISE_GATE, true)

    fun saveTranscribeNoiseGateEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_TRANSCRIBE_NOISE_GATE, enabled).apply()
    }

    fun loadTranscribeMaxChunkSec(): Int =
        prefs.getInt(KEY_TRANSCRIBE_MAX_CHUNK_SEC, 18).coerceIn(6, 30)

    fun saveTranscribeMaxChunkSec(sec: Int) {
        prefs.edit().putInt(KEY_TRANSCRIBE_MAX_CHUNK_SEC, sec.coerceIn(6, 30)).apply()
    }

    fun loadListeningModelPath(): String? =
        prefs.getString(KEY_LISTENING_MODEL_PATH, null)?.takeIf { it.isNotBlank() }

    fun saveListeningModelPath(path: String?) {
        prefs.edit().putString(KEY_LISTENING_MODEL_PATH, path).apply()
    }

    fun loadTempCallPitch(): Float =
        prefs.getFloat(KEY_TEMP_CALL_PITCH, 1.0f).coerceIn(0.6f, 1.5f)

    fun saveTempCallPitch(pitch: Float) {
        prefs.edit().putFloat(KEY_TEMP_CALL_PITCH, pitch.coerceIn(0.6f, 1.5f)).apply()
    }

    fun loadTempCallRate(): Float =
        prefs.getFloat(KEY_TEMP_CALL_RATE, 1.0f).coerceIn(0.7f, 1.45f)

    fun saveTempCallRate(rate: Float) {
        prefs.edit().putFloat(KEY_TEMP_CALL_RATE, rate.coerceIn(0.7f, 1.45f)).apply()
    }

    fun loadTempCallVoiceName(): String? =
        prefs.getString(KEY_TEMP_CALL_VOICE_NAME, null)?.takeIf { it.isNotBlank() }

    fun saveTempCallVoiceName(voiceName: String?) {
        prefs.edit().putString(KEY_TEMP_CALL_VOICE_NAME, voiceName?.takeIf { it.isNotBlank() }).apply()
    }

    fun loadCallBargeInEnabled(): Boolean =
        prefs.getBoolean(KEY_CALL_BARGE_IN, true)

    fun saveCallBargeInEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CALL_BARGE_IN, enabled).apply()
    }

    fun loadCallFillerEnabled(): Boolean =
        prefs.getBoolean(KEY_CALL_FILLER, false)

    fun saveCallFillerEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CALL_FILLER, enabled).apply()
    }

    fun loadCallShowCaptions(): Boolean =
        prefs.getBoolean(KEY_CALL_SHOW_CAPTIONS, true)

    fun saveCallShowCaptions(show: Boolean) {
        prefs.edit().putBoolean(KEY_CALL_SHOW_CAPTIONS, show).apply()
    }

    fun loadCharacterFolderUri(): String? =
        prefs.getString(KEY_CHARACTER_FOLDER_URI, null)?.takeIf { it.isNotBlank() }

    fun saveCharacterFolderUri(uri: String?) {
        val editor = prefs.edit()
        if (uri.isNullOrBlank()) editor.remove(KEY_CHARACTER_FOLDER_URI)
        else editor.putString(KEY_CHARACTER_FOLDER_URI, uri)
        editor.apply()
    }

    fun loadLiveMonitorConfig(): LiveMonitorConfig {
        val d = LiveMonitorConfig()
        return LiveMonitorConfig(
            visible = prefs.getBoolean(KEY_LIVE_MONITOR_VISIBLE, d.visible),
            showTps = prefs.getBoolean(KEY_LIVE_MONITOR_TPS, d.showTps),
            showTokenCount = prefs.getBoolean(KEY_LIVE_MONITOR_TOKENS, d.showTokenCount),
            showTtft = prefs.getBoolean(KEY_LIVE_MONITOR_TTFT, d.showTtft),
            showBandwidth = prefs.getBoolean(KEY_LIVE_MONITOR_BANDWIDTH, d.showBandwidth),
            showKvCloneBadge = prefs.getBoolean(KEY_LIVE_MONITOR_KV_CLONE, d.showKvCloneBadge),
            showShiftBadge = prefs.getBoolean(KEY_LIVE_MONITOR_SHIFT, d.showShiftBadge),
            showContextCounter = prefs.getBoolean(KEY_LIVE_MONITOR_CTX_COUNTER, d.showContextCounter),
            showContextBar = prefs.getBoolean(KEY_LIVE_MONITOR_CTX_BAR, d.showContextBar)
        )
    }

    fun saveLiveMonitorConfig(cfg: LiveMonitorConfig) {
        prefs.edit()
            .putBoolean(KEY_LIVE_MONITOR_VISIBLE, cfg.visible)
            .putBoolean(KEY_LIVE_MONITOR_TPS, cfg.showTps)
            .putBoolean(KEY_LIVE_MONITOR_TOKENS, cfg.showTokenCount)
            .putBoolean(KEY_LIVE_MONITOR_TTFT, cfg.showTtft)
            .putBoolean(KEY_LIVE_MONITOR_BANDWIDTH, cfg.showBandwidth)
            .putBoolean(KEY_LIVE_MONITOR_KV_CLONE, cfg.showKvCloneBadge)
            .putBoolean(KEY_LIVE_MONITOR_SHIFT, cfg.showShiftBadge)
            .putBoolean(KEY_LIVE_MONITOR_CTX_COUNTER, cfg.showContextCounter)
            .putBoolean(KEY_LIVE_MONITOR_CTX_BAR, cfg.showContextBar)
            .apply()
    }

    companion object {
        const val PREFS_NAME = "edgetune_settings_v1"

        private const val KEY_PRESET_NAME = "tuning_preset_name"
        private const val KEY_PREFERRED_BACKEND = "tuning_preferred_backend"
        private const val KEY_CPU_THREADS = "tuning_cpu_threads"
        private const val KEY_MAX_CONTEXT_TOKENS = "tuning_max_context_tokens"
        private const val KEY_PROMPT_TOKENS_MODEL = "tuning_prompt_tokens_model"
        private const val KEY_ENABLE_DISK_CACHE = "tuning_enable_disk_cache"
        private const val KEY_ENABLE_SLIDING_WINDOW = "tuning_enable_sliding_window"
        private const val KEY_ENABLE_YNNPACK = "tuning_enable_ynnpack"
        private const val KEY_GPU_USE_IR_MODEL = "tuning_gpu_use_ir_model"
        private const val KEY_FILTER_KV_CHANNELS = "tuning_filter_kv_channels"
        private const val KEY_ACTIVATION_TYPE = "tuning_activation_type"
        private const val KEY_GPU_ACTIVATION_TYPE = "tuning_gpu_activation_type"
        private const val KEY_CPU_ACTIVATION_TYPE = "tuning_cpu_activation_type"
        private const val KEY_SMART_CONTEXT_TRIM = "tuning_smart_context_trim"
        private const val KEY_CONTEXT_SHIFT_KEEP_GREETING = "tuning_context_shift_keep_greeting"
        private const val KEY_CONTEXT_SHIFT_DISCARD_PCT = "tuning_context_shift_discard_pct"
        private const val KEY_SPECULATIVE_MODE = "tuning_speculative_mode"
        private const val KEY_SPECULATIVE_LENIENCE = "tuning_speculative_lenience"
        private const val KEY_BOOST_WORKER_PRIORITY = "tuning_boost_worker_priority"
        private const val KEY_PIN_BIG_CORES = "tuning_pin_big_cores"
        private const val KEY_CPU_AFFINITY_MASK = "tuning_cpu_affinity_mask"
        private const val KEY_USE_RAW_SESSION = "tuning_use_raw_session"
        private const val KEY_BENCH_PREFILL_TOKENS = "tuning_bench_prefill_tokens"
        private const val KEY_BENCH_DECODE_TOKENS = "tuning_bench_decode_tokens"
        private const val KEY_TEMPERATURE = "tuning_temperature"
        private const val KEY_TOP_K = "tuning_top_k"
        private const val KEY_TOP_P = "tuning_top_p"
        private const val KEY_ENABLE_THINKING = "tuning_enable_thinking"
        private const val KEY_ENABLE_KV_CLONE = "tuning_enable_kv_clone"
        private const val KEY_ENABLE_L3_TOPK_GUARD = "tuning_enable_l3_topk_guard"
        private const val KEY_OFFLOAD_VISION_AUDIO_NPU = "tuning_offload_vision_audio_npu"
        private const val KEY_NPU_DISPATCH_SOURCE = "tuning_npu_dispatch_source"
        private const val KEY_RP_BOOST_ENABLED = "tuning_rp_boost_enabled"
        private const val KEY_RP_BOOST_STYLE = "tuning_rp_boost_style"
        private const val KEY_RP_ANTI_SLOP = "tuning_rp_anti_slop"
        private const val KEY_RP_CREATIVE_SAMPLER = "tuning_rp_creative_sampler"
        private const val KEY_RP_SCENE_GROUNDING = "tuning_rp_scene_grounding"
        private const val KEY_RP_INITIATIVE = "tuning_rp_initiative"
        private const val KEY_RP_NSFW = "tuning_rp_nsfw"
        private const val KEY_RP_DYNAMIC = "tuning_rp_dynamic"

        private const val KEY_LIVE_MONITOR_VISIBLE = "live_monitor_visible"
        private const val KEY_LIVE_MONITOR_TPS = "live_monitor_show_tps"
        private const val KEY_LIVE_MONITOR_TOKENS = "live_monitor_show_tokens"
        private const val KEY_LIVE_MONITOR_TTFT = "live_monitor_show_ttft"
        private const val KEY_LIVE_MONITOR_BANDWIDTH = "live_monitor_show_bandwidth"
        private const val KEY_LIVE_MONITOR_KV_CLONE = "live_monitor_show_kv_clone"
        private const val KEY_LIVE_MONITOR_SHIFT = "live_monitor_show_shift"
        private const val KEY_LIVE_MONITOR_CTX_COUNTER = "live_monitor_show_ctx_counter"
        private const val KEY_LIVE_MONITOR_CTX_BAR = "live_monitor_show_ctx_bar"

        private const val KEY_SERVER_PORT = "server_port"
        private const val KEY_SERVER_BIND_MODE = "server_bind_mode"
        private const val KEY_SERVER_BACKEND = "server_backend"
        private const val KEY_SERVER_SPOOF = "server_spoof_llamacpp"
        private const val KEY_SERVER_MODEL_ID = "server_model_id"
        private const val KEY_SERVER_ACCEPT_ANY_MODEL = "server_accept_any_model"
        private const val KEY_SERVER_API_KEY = "server_api_key"

        private const val KEY_CHAT_BACKEND = "chat_backend"
        private const val KEY_USER_PERSONA_NAME = "user_persona_name"
        private const val KEY_USER_PERSONA_DESC = "user_persona_desc"
        private const val KEY_GPU_LAB_EXPANDED = "gpu_lab_expanded"
        private const val KEY_CPU_LAB_EXPANDED = "cpu_lab_expanded"
        private const val KEY_NPU_LAB_EXPANDED = "npu_lab_expanded"
        private const val KEY_CHAT_FONT_SIZE_SP = "chat_font_size_sp"
        private const val KEY_APP_THEME_MODE = "app_theme_mode"
        private const val KEY_APP_COLOR_THEME = "app_color_theme"
        private const val KEY_WEB_SEARCH_ENABLED = "ai_chat_web_search_enabled"
        private const val KEY_FRONTIER_MODE_ENABLED = "ai_chat_frontier_mode_enabled"
        private const val KEY_SEARCH_TOKEN_BUDGET = "ai_chat_search_token_budget"
        private const val KEY_SEARCH_SMART_CONDENSE = "ai_chat_search_smart_condense"
        private const val KEY_SEARCH_DEEP_FETCH = "ai_chat_search_deep_fetch"
        private const val KEY_SEARCH_READER_FALLBACK = "ai_chat_search_reader_fallback"
        private const val KEY_ACTIVE_AI_CHAT_SESSION_ID = "ai_chat_active_session_id"
        private const val KEY_IMAGE_MAX_EDGE_PX = "multimodal_image_max_edge_px"
        private const val KEY_TRANSCRIBE_ENGINE_MODE = "transcribe_engine_mode"
        private const val KEY_TRANSCRIBE_RECORD_MODE = "transcribe_record_mode"
        private const val KEY_TRANSCRIBE_NOISE_GATE = "transcribe_noise_gate_enabled"
        private const val KEY_TRANSCRIBE_MAX_CHUNK_SEC = "transcribe_max_chunk_sec"
        private const val KEY_LISTENING_MODEL_PATH = "transcribe_listening_model_path"
        private const val KEY_TEMP_CALL_PITCH = "call_temp_pitch"
        private const val KEY_TEMP_CALL_RATE = "call_temp_rate"
        private const val KEY_TEMP_CALL_VOICE_NAME = "call_temp_voice_name"
        private const val KEY_CALL_BARGE_IN = "call_barge_in_enabled"
        private const val KEY_CALL_FILLER = "call_filler_enabled"
        private const val KEY_CALL_SHOW_CAPTIONS = "call_show_captions"
        private const val KEY_CHARACTER_FOLDER_URI = "character_cards_folder_uri"
        const val DEFAULT_CHAT_FONT_SIZE_SP = 16
    }
}
