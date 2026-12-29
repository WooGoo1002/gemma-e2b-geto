package com.example.data.local

import android.content.Context
import android.content.SharedPreferences
import com.example.model.BackendMode
import com.example.model.EngineActivationType
import com.example.model.LocalServerConfig
import com.example.model.ServerBindMode
import com.example.model.SpeculativeMode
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
            enableL3TopKGuard = prefs.getBoolean(KEY_ENABLE_L3_TOPK_GUARD, defaults.enableL3TopKGuard)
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

    fun loadChatFontSizeSp(): Int = prefs.getInt(KEY_CHAT_FONT_SIZE_SP, DEFAULT_CHAT_FONT_SIZE_SP).coerceIn(12, 24)

    fun saveChatFontSizeSp(fontSizeSp: Int) {
        prefs.edit().putInt(KEY_CHAT_FONT_SIZE_SP, fontSizeSp.coerceIn(12, 24)).apply()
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
        private const val KEY_CHAT_FONT_SIZE_SP = "chat_font_size_sp"
        const val DEFAULT_CHAT_FONT_SIZE_SP = 16
    }
}
