package com.example.engine

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.example.model.CallTurnBudget
import com.example.model.CallVoiceSettings
import com.example.model.CleanSystemVoice
import com.example.model.InstalledVoiceOption
import com.example.model.RawSystemVoiceInput
import com.example.model.SpeechStreamUtils
import com.example.model.SystemVoiceFormatter
import com.example.model.VoiceCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

sealed interface CallTarget {
    val displayName: String
    val isCharacter: Boolean

    data object TempChat : CallTarget {
        override val displayName: String = "Agnite RT"
        override val isCharacter: Boolean = false
    }

    data class Character(
        val cardId: String,
        val name: String,
        val avatarPath: String?
    ) : CallTarget {
        override val displayName: String get() = name
        override val isCharacter: Boolean = true
    }
}

enum class CallPhase(val label: String) {
    PREPARING("Preparing…"),
    CONNECTING("Connecting…"),
    LISTENING("Listening"),
    THINKING("Thinking…"),
    SPEAKING("Speaking"),
    MUTED("Muted"),
    ERROR("Mic notice")
}

data class CallTurnResult(
    val userText: String,
    val assistantText: String,
    val decodeTps: Double?,
    val prefillTps: Double?,
    val ttftMs: Long?,
    val ttfaMs: Long?,
    val tokenCount: Int,
    val maxOutputTokens: Int
)

data class VoiceCallUiState(
    val isActive: Boolean = false,
    val target: CallTarget = CallTarget.TempChat,
    val phase: CallPhase = CallPhase.CONNECTING,
    val elapsedMs: Long = 0L,
    val micLevel: Float = 0.08f,
    val ttsSpeakingLevel: Float = 0.08f,
    val userCaption: String = "",
    val assistantCaption: String = "",
    val activeTokenCap: Int = 0,
    val lastTtftMs: Long? = null,
    val lastTtfaMs: Long? = null,
    val lastDecodeTps: Double? = null,
    val isMuted: Boolean = false,
    val voiceSettings: CallVoiceSettings = CallVoiceSettings.standardTempDefault(),
    val installedVoices: List<InstalledVoiceOption> = emptyList(),
    val cleanSystemVoices: List<CleanSystemVoice> = emptyList(),
    val activeEngineLabel: String = "Standard TTS",
    val isUsingNeuralVoice: Boolean = false,
    val previewingVoiceKey: String? = null,
    val ttsReady: Boolean = false,
    val onDeviceSttAvailable: Boolean = false,
    val preparingStatus: String? = null,
    val errorMessage: String? = null
)

/**
 * Low-latency local voice call controller modeled after pipelined local voice agent loops:
 * - Character Call Mode automatically uses on-device Kokoro-82M Neural TTS (24 kHz PCM streaming)
 *   when installed, with seamless fallback to cleaned Android System TTS.
 * - Temporary/AI Chat Call Mode stays on fast Standard TTS by default.
 * - Pipelined sentence/clause streaming synthesis while LiteRT-LM decodes subsequent sentences in parallel.
 * - Real-time PCM RMS energy drives the reactive avatar glow ring during neural speech.
 * - Zero-lag barge-in interruption stops both ONNX synthesis and AudioTrack playback cleanly.
 */
class VoiceCallController(
    private val context: Context,
    private val scope: CoroutineScope,
    val neuralModelManager: NeuralTtsModelManager = NeuralTtsModelManager(context, scope),
    private val kokoroEngine: KokoroNeuralTtsEngine = KokoroNeuralTtsEngine(scope, context)
) {
    private val _state = MutableStateFlow(
        VoiceCallUiState(
            onDeviceSttAvailable = LiveTranscriberController.checkOnDeviceSpeechAvailable(context)
        )
    )
    val state: StateFlow<VoiceCallUiState> = _state.asStateFlow()

    val neuralPackState: StateFlow<NeuralPackState> = neuralModelManager.state

    private var tts: TextToSpeech? = null
    private var ttsInitStarted = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var timerJob: Job? = null
    private var prepareJob: Job? = null
    private var turnJob: Job? = null
    private var restartJob: Job? = null
    private var fillerJob: Job? = null
    private var speakingAnimJob: Job? = null

    private var callStartMs = 0L
    private var turnStartMs = 0L
    private var firstAudioRecorded = false
    private var bargeInArmedAtMs = 0L
    private var bargeInHotFrames = 0
    private var activeVoiceSettings: CallVoiceSettings = CallVoiceSettings.standardTempDefault()
    private var bargeInEnabled: Boolean = true
    private var fillerEnabled: Boolean = false
    private var llmTurnHandler: (suspend (
        userText: String,
        maxOutputTokens: Int,
        onDelta: (String) -> Unit,
        onTtft: (Long) -> Unit
    ) -> CallTurnResult)? = null

    private val pendingUtterances = AtomicInteger(0)
    private val utteranceSeq = AtomicInteger(0)
    private val activeTurnToken = AtomicInteger(0)
    private val activeCallToken = AtomicInteger(0)
    private var cachedVoices: List<Voice> = emptyList()
    private var cachedCleanVoices: List<CleanSystemVoice> = emptyList()
    private var pendingPreview: Pair<CallVoiceSettings, String>? = null

    fun ensureTtsInitialized() {
        kokoroEngine.consumePreviousNativeCrashStep()?.let { step ->
            _state.update {
                it.copy(
                    errorMessage = "Previous neural voice preview stopped unexpectedly during '$step'. Try re-downloading the voice pack or switch to Device TTS."
                )
            }
        }
        if (ttsInitStarted) return
        ttsInitStarted = true
        scope.launch(Dispatchers.Main) {
            runCatching {
                tts = TextToSpeech(context.applicationContext) { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        configureTtsEngine()
                    } else {
                        _state.update {
                            it.copy(
                                ttsReady = false,
                                errorMessage = "Text-to-speech engine unavailable on this device."
                            )
                        }
                    }
                }
            }.onFailure {
                ttsInitStarted = false
                _state.update { it.copy(ttsReady = false, errorMessage = "Could not start TTS engine.") }
            }
        }
    }

    private fun configureTtsEngine() {
        val engine = tts ?: return
        runCatching {
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA) // Always use normal loudspeaker
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
        }
        val deviceLocale = Locale.getDefault()
        val langResult = runCatching { engine.setLanguage(deviceLocale) }.getOrDefault(TextToSpeech.LANG_MISSING_DATA)
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            runCatching { engine.setLanguage(Locale.US) }
        }
        val voices = runCatching { engine.voices?.toList().orEmpty() }.getOrDefault(emptyList())
            .filter { !it.locale.language.isNullOrBlank() }
        val rawInputs = voices.map { v ->
            RawSystemVoiceInput(
                name = v.name,
                languageTag = v.locale.toLanguageTag(),
                isNetworkRequired = v.isNetworkConnectionRequired
            )
        }
        val cleanVoices = SystemVoiceFormatter.format(rawInputs, deviceLocale)
        val voiceByName = voices.associateBy { it.name }
        cachedVoices = cleanVoices.mapNotNull { voiceByName[it.rawName] }
        cachedCleanVoices = cleanVoices

        val options = cleanVoices.map { cv ->
            InstalledVoiceOption(
                name = cv.rawName,
                label = cv.displayName,
                localeTag = cv.localeTag,
                isFemaleHint = cv.isFemaleHint,
                isNetwork = !cv.isOffline
            )
        }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (utteranceId == null || utteranceId.startsWith("preview_")) return
                if (!firstAudioRecorded && utteranceId.startsWith("turn_") && !utteranceId.contains("_filler_")) {
                    firstAudioRecorded = true
                    val ttfa = (System.currentTimeMillis() - turnStartMs).coerceAtLeast(1L)
                    _state.update { it.copy(lastTtfaMs = ttfa) }
                }
                _state.update { st ->
                    if (st.isActive) st.copy(phase = CallPhase.SPEAKING) else st
                }
                startSpeakingPulse()
            }

            override fun onDone(utteranceId: String?) {
                if (utteranceId != null && utteranceId.startsWith("preview_")) {
                    _state.update { it.copy(previewingVoiceKey = null) }
                    return
                }
                handleUtteranceFinished(utteranceId)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId != null && utteranceId.startsWith("preview_")) {
                    _state.update { it.copy(previewingVoiceKey = null) }
                    return
                }
                handleUtteranceFinished(utteranceId)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                if (utteranceId != null && utteranceId.startsWith("preview_")) {
                    _state.update { it.copy(previewingVoiceKey = null) }
                    return
                }
                handleUtteranceFinished(utteranceId)
            }
        })
        _state.update { it.copy(ttsReady = true, installedVoices = options, cleanSystemVoices = cleanVoices) }
        applyVoiceToEngine(activeVoiceSettings)
        refreshActiveEngineLabel()
        pendingPreview?.let { (settings, sample) ->
            pendingPreview = null
            playSystemPreviewNow(settings, sample)
        }
    }

    private fun handleUtteranceFinished(utteranceId: String?) {
        if (utteranceId == null || utteranceId.startsWith("preview_")) return
        val remaining = pendingUtterances.updateAndGet { (it - 1).coerceAtLeast(0) }
        if (remaining == 0) {
            stopSpeakingPulse()
            val turnStillRunning = turnJob?.isActive == true
            val st = _state.value
            if (st.isActive && !turnStillRunning) {
                if (st.isMuted) {
                    _state.update { it.copy(phase = CallPhase.MUTED, ttsSpeakingLevel = 0.08f) }
                } else {
                    scheduleListenRestart(delayMs = 140L)
                }
            }
        }
    }

    fun startCall(
        target: CallTarget,
        voiceSettings: CallVoiceSettings,
        bargeIn: Boolean,
        fillerCue: Boolean,
        prepareBeforeListening: (suspend (onStatus: (String) -> Unit) -> Unit)? = null,
        onUserUtterance: suspend (
            userText: String,
            maxOutputTokens: Int,
            onDelta: (String) -> Unit,
            onTtft: (Long) -> Unit
        ) -> CallTurnResult
    ) {
        stopCallInternals(clearActive = false)
        val callToken = activeCallToken.incrementAndGet()
        activeVoiceSettings = voiceSettings
        bargeInEnabled = bargeIn
        fillerEnabled = fillerCue
        llmTurnHandler = onUserUtterance
        callStartMs = System.currentTimeMillis()
        pendingUtterances.set(0)
        firstAudioRecorded = false

        ensureTtsInitialized()
        applyVoiceToEngine(voiceSettings)

        val installedPack = currentInstalledNeuralPack()
        val useNeural = shouldUseNeural(target, voiceSettings, installedPack)
        val (engineLabel, isNeuralActive) = computeEngineLabel(target, voiceSettings, installedPack)

        val initialPhase = if (prepareBeforeListening != null) CallPhase.PREPARING else CallPhase.CONNECTING
        val initialStatus = if (prepareBeforeListening != null) {
            if (target is CallTarget.Character) "Loading ${target.name}…" else "Loading model engine…"
        } else {
            null
        }

        _state.update {
            it.copy(
                isActive = true,
                target = target,
                phase = initialPhase,
                preparingStatus = initialStatus,
                elapsedMs = 0L,
                micLevel = 0.08f,
                ttsSpeakingLevel = 0.08f,
                userCaption = "",
                assistantCaption = "",
                activeTokenCap = 0,
                lastTtftMs = null,
                lastTtfaMs = null,
                lastDecodeTps = null,
                isMuted = false,
                voiceSettings = voiceSettings,
                activeEngineLabel = engineLabel,
                isUsingNeuralVoice = isNeuralActive,
                errorMessage = null
            )
        }

        val neuralWarmupJob = if (useNeural && installedPack != null) {
            scope.launch(Dispatchers.IO) {
                kokoroEngine.warmup(installedPack)
            }
        } else {
            null
        }

        if (prepareBeforeListening == null) {
            startTimer()
            prepareJob = scope.launch(Dispatchers.Main) {
                delay(180L)
                if (activeCallToken.get() == callToken && _state.value.isActive && !_state.value.isMuted) {
                    beginListening()
                }
            }
            return
        }

        prepareJob = scope.launch(Dispatchers.IO) {
            try {
                prepareBeforeListening { status ->
                    if (activeCallToken.get() == callToken && _state.value.isActive) {
                        _state.update { it.copy(preparingStatus = status) }
                    }
                }
                if (neuralWarmupJob != null && neuralWarmupJob.isActive) {
                    if (activeCallToken.get() == callToken && _state.value.isActive) {
                        _state.update { it.copy(preparingStatus = "Warming voice synthesizer…") }
                    }
                    neuralWarmupJob.join()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Proceed to call even if pre-warm hit a transient error; Turn 1 will retry normally.
            }
            if (activeCallToken.get() != callToken || !_state.value.isActive) return@launch
            callStartMs = System.currentTimeMillis()
            _state.update {
                it.copy(
                    phase = CallPhase.CONNECTING,
                    preparingStatus = null,
                    elapsedMs = 0L
                )
            }
            startTimer()
            scope.launch(Dispatchers.Main) {
                delay(100L)
                if (activeCallToken.get() == callToken && _state.value.isActive && !_state.value.isMuted) {
                    beginListening()
                }
            }
        }
    }

    fun updateRuntimeOptions(bargeIn: Boolean, fillerCue: Boolean) {
        bargeInEnabled = bargeIn
        fillerEnabled = fillerCue
    }

    fun applyVoiceSettings(settings: CallVoiceSettings) {
        activeVoiceSettings = settings
        val pack = currentInstalledNeuralPack()
        val (engineLabel, isNeuralActive) = computeEngineLabel(_state.value.target, settings, pack)
        _state.update {
            it.copy(
                voiceSettings = settings,
                activeEngineLabel = engineLabel,
                isUsingNeuralVoice = isNeuralActive
            )
        }
        applyVoiceToEngine(settings)
    }

    fun refreshActiveEngineLabel() {
        val pack = currentInstalledNeuralPack()
        val (engineLabel, isNeuralActive) = computeEngineLabel(_state.value.target, activeVoiceSettings, pack)
        _state.update {
            it.copy(
                activeEngineLabel = engineLabel,
                isUsingNeuralVoice = isNeuralActive
            )
        }
    }

    fun clearErrorMessage() {
        _state.update { it.copy(errorMessage = null) }
    }

    fun previewVoice(settings: CallVoiceSettings, sampleText: String) {
        val pack = currentInstalledNeuralPack()
        if (pack != null && !settings.isStandardTts &&
            (settings.voiceName == null || VoiceCatalog.isNeuralVoiceId(settings.voiceName))
        ) {
            pendingPreview = null
            val sid = VoiceCatalog.resolveNeuralSpeakerId(settings, pack.variant)
            val key = "neural:$sid"
            _state.update { it.copy(previewingVoiceKey = key, errorMessage = null) }
            runCatching { tts?.stop() }
            kokoroEngine.preview(
                text = sampleText,
                sid = sid,
                speed = settings.safeRate,
                pack = pack,
                onAmplitude = { rms ->
                    if (_state.value.isActive && _state.value.phase == CallPhase.SPEAKING) {
                        _state.update { it.copy(ttsSpeakingLevel = rms) }
                    }
                },
                onDone = {
                    _state.update { st ->
                        if (st.previewingVoiceKey == key) st.copy(previewingVoiceKey = null) else st
                    }
                },
                onError = { msg ->
                    _state.update { st ->
                        st.copy(previewingVoiceKey = null, errorMessage = msg)
                    }
                }
            )
            return
        }

        // Device System TTS preview
        val key = "sys:${settings.voiceName ?: "auto"}"
        _state.update { it.copy(previewingVoiceKey = key, errorMessage = null) }
        kokoroEngine.stop()
        if (!_state.value.ttsReady) {
            pendingPreview = settings to sampleText
            ensureTtsInitialized()
            return
        }
        playSystemPreviewNow(settings, sampleText)
    }

    private fun playSystemPreviewNow(settings: CallVoiceSettings, sampleText: String) {
        val key = "sys:${settings.voiceName ?: "auto"}"
        scope.launch(Dispatchers.Main) {
            applyVoiceToEngine(settings)
            val engine = tts ?: run {
                _state.update {
                    it.copy(
                        previewingVoiceKey = null,
                        errorMessage = "Device TTS is not ready yet. Please try again in a moment."
                    )
                }
                return@launch
            }
            val id = "preview_${utteranceSeq.incrementAndGet()}"
            val res = runCatching {
                engine.speak(sampleText, TextToSpeech.QUEUE_FLUSH, null, id)
            }.getOrDefault(TextToSpeech.ERROR)
            if (res == TextToSpeech.ERROR) {
                _state.update {
                    it.copy(
                        previewingVoiceKey = null,
                        errorMessage = "Could not play preview with this device voice."
                    )
                }
            }
        }
    }

    fun stopPreview() {
        pendingPreview = null
        kokoroEngine.stop()
        runCatching { tts?.stop() }
        _state.update { it.copy(previewingVoiceKey = null) }
    }

    fun unloadNeuralEngine() {
        kokoroEngine.unload()
        refreshActiveEngineLabel()
    }

    fun toggleMute() {
        if (_state.value.phase == CallPhase.PREPARING) return
        val nextMuted = !_state.value.isMuted
        _state.update {
            it.copy(
                isMuted = nextMuted,
                phase = if (nextMuted && it.phase == CallPhase.LISTENING) CallPhase.MUTED else it.phase,
                micLevel = if (nextMuted) 0.06f else it.micLevel
            )
        }
        if (nextMuted) {
            restartJob?.cancel()
            scope.launch(Dispatchers.Main) {
                runCatching { speechRecognizer?.stopListening() }
                runCatching { speechRecognizer?.destroy() }
                speechRecognizer = null
            }
        } else if (_state.value.isActive && _state.value.phase != CallPhase.SPEAKING && _state.value.phase != CallPhase.THINKING) {
            scheduleListenRestart(delayMs = 80L)
        }
    }

    fun interruptAndListen() {
        if (!_state.value.isActive || _state.value.phase == CallPhase.PREPARING) return
        activeTurnToken.incrementAndGet()
        turnJob?.cancel()
        turnJob = null
        fillerJob?.cancel()
        fillerJob = null
        pendingUtterances.set(0)
        stopSpeakingPulse()
        kokoroEngine.stop()
        runCatching { tts?.stop() }
        _state.update {
            it.copy(
                isMuted = false,
                phase = CallPhase.LISTENING,
                assistantCaption = "",
                ttsSpeakingLevel = 0.08f
            )
        }
        scheduleListenRestart(delayMs = 60L)
    }

    fun submitTypedTurn(text: String) {
        val clean = text.trim()
        if (clean.isEmpty() || !_state.value.isActive) return
        processUserUtterance(clean)
    }

    fun endCall() {
        stopCallInternals(clearActive = true)
    }

    fun release() {
        stopCallInternals(clearActive = true)
        kokoroEngine.release()
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        ttsInitStarted = false
    }

    private fun stopCallInternals(clearActive: Boolean) {
        activeCallToken.incrementAndGet()
        activeTurnToken.incrementAndGet()
        prepareJob?.cancel()
        prepareJob = null
        timerJob?.cancel()
        timerJob = null
        turnJob?.cancel()
        turnJob = null
        restartJob?.cancel()
        restartJob = null
        fillerJob?.cancel()
        fillerJob = null
        stopSpeakingPulse()
        pendingUtterances.set(0)
        kokoroEngine.stop()
        runCatching { tts?.stop() }
        scope.launch(Dispatchers.Main) {
            runCatching { speechRecognizer?.stopListening() }
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
        }
        if (clearActive) {
            llmTurnHandler = null
            _state.update {
                it.copy(
                    isActive = false,
                    phase = CallPhase.CONNECTING,
                    preparingStatus = null,
                    micLevel = 0.08f,
                    ttsSpeakingLevel = 0.08f,
                    userCaption = "",
                    assistantCaption = "",
                    previewingVoiceKey = null,
                    errorMessage = null
                )
            }
        }
    }

    private fun applyVoiceToEngine(settings: CallVoiceSettings) {
        val engine = tts ?: return
        runCatching {
            engine.setPitch(settings.safePitch)
            engine.setSpeechRate(settings.safeRate)
            if (settings.voiceName != null && !VoiceCatalog.isNeuralVoiceId(settings.voiceName)) {
                cachedVoices.firstOrNull { it.name == settings.voiceName }?.let { engine.voice = it }
            } else if (!settings.isStandardTts && settings.preset != null && cachedVoices.isNotEmpty()) {
                val wantFemale = settings.preset.preferFemale
                val offlineMatch = cachedVoices.firstOrNull {
                    !it.isNetworkConnectionRequired && SystemVoiceFormatter.isLikelyFemale(it.name) == wantFemale
                } ?: cachedVoices.firstOrNull { !it.isNetworkConnectionRequired }
                offlineMatch?.let { engine.voice = it }
            }
        }
    }

    private fun currentInstalledNeuralPack(): InstalledKokoroPack? =
        (neuralModelManager.state.value as? NeuralPackState.Ready)?.pack

    private fun shouldUseNeural(
        target: CallTarget,
        settings: CallVoiceSettings,
        pack: InstalledKokoroPack?
    ): Boolean = target.isCharacter &&
        !settings.isStandardTts &&
        pack != null &&
        (settings.voiceName == null || VoiceCatalog.isNeuralVoiceId(settings.voiceName))

    private fun computeEngineLabel(
        target: CallTarget,
        settings: CallVoiceSettings,
        pack: InstalledKokoroPack?
    ): Pair<String, Boolean> {
        if (shouldUseNeural(target, settings, pack) && pack != null) {
            val name = VoiceCatalog.resolveNeuralDisplayName(settings, pack.variant)
            val engineTag = if (pack.variant == KokoroPackVariant.KITTEN_NANO_V0_8) "KittenTTS Fast" else "Kokoro Studio"
            return "$engineTag • $name" to true
        }
        val cleanVoice = if (settings.voiceName != null && !VoiceCatalog.isNeuralVoiceId(settings.voiceName)) {
            cachedCleanVoices.firstOrNull { it.rawName == settings.voiceName }?.displayName
        } else {
            null
        }
        val label = if (target.isCharacter) {
            if (cleanVoice != null) "Device TTS • $cleanVoice" else "Device TTS (fallback)"
        } else {
            if (cleanVoice != null) "Standard TTS • $cleanVoice" else "Standard TTS"
        }
        return label to false
    }

    private fun beginListening() {
        if (!_state.value.isActive || _state.value.isMuted) return
        scope.launch(Dispatchers.Main) {
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
            val useOnDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
            val rec = runCatching {
                if (useOnDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                else SpeechRecognizer.createSpeechRecognizer(context)
            }.getOrElse {
                runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
            }
            if (rec == null) {
                _state.update {
                    it.copy(
                        phase = CallPhase.ERROR,
                        errorMessage = "Speech recognition unavailable on this device."
                    )
                }
                return@launch
            }
            rec.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    val now = System.currentTimeMillis()
                    bargeInArmedAtMs = now + 750L
                    bargeInHotFrames = 0
                    if (_state.value.isActive && !_state.value.isMuted && turnJob?.isActive != true && pendingUtterances.get() == 0) {
                        _state.update { it.copy(phase = CallPhase.LISTENING, errorMessage = null) }
                    }
                }

                override fun onBeginningOfSpeech() {
                    // Do NOT interrupt immediately on onBeginningOfSpeech(): on the normal loudspeaker,
                    // SpeechRecognizer picks up the phone's own voice and cuts words off mid-sentence.
                    // Barge-in is handled cleanly by sustained high-RMS frames below or the Interrupt button.
                }

                override fun onRmsChanged(rmsdB: Float) {
                    val norm = ((rmsdB + 2f) / 12f).coerceIn(0.06f, 1f)
                    _state.update { st ->
                        if (st.phase == CallPhase.LISTENING) st.copy(micLevel = norm) else st
                    }
                    // Strict sustained RMS barge-in guard tuned for loudspeaker playback
                    if (bargeInEnabled && _state.value.phase == CallPhase.SPEAKING &&
                        System.currentTimeMillis() >= bargeInArmedAtMs && norm > 0.86f
                    ) {
                        bargeInHotFrames++
                        if (bargeInHotFrames >= 6) {
                            bargeInHotFrames = 0
                            interruptAndListen()
                        }
                    } else {
                        bargeInHotFrames = 0
                    }
                }

                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit

                override fun onError(error: Int) {
                    if (!_state.value.isActive || _state.value.isMuted) return
                    if (turnJob?.isActive == true || pendingUtterances.get() > 0) return
                    when (error) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                            _state.update {
                                it.copy(phase = CallPhase.ERROR, errorMessage = "Microphone permission required.")
                            }
                        }
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                        SpeechRecognizer.ERROR_CLIENT -> scheduleListenRestart(delayMs = 180L)
                        else -> scheduleListenRestart(delayMs = 360L)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim().orEmpty()
                    if (partial.isNotEmpty() && _state.value.phase == CallPhase.LISTENING) {
                        _state.update { it.copy(userCaption = partial) }
                    }
                }

                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim().orEmpty()
                    if (text.isNotEmpty()) {
                        processUserUtterance(text)
                    } else if (_state.value.isActive && !_state.value.isMuted && pendingUtterances.get() == 0) {
                        scheduleListenRestart(delayMs = 140L)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            speechRecognizer = rec

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            }
            runCatching { rec.startListening(intent) }.onFailure {
                scheduleListenRestart(delayMs = 350L)
            }
        }
    }

    private fun processUserUtterance(userText: String) {
        val handler = llmTurnHandler ?: return
        val target = _state.value.target
        val myTurn = activeTurnToken.incrementAndGet()
        turnJob?.cancel()
        fillerJob?.cancel()
        pendingUtterances.set(0)
        firstAudioRecorded = false
        turnStartMs = System.currentTimeMillis()
        val dynamicCap = CallTurnBudget.computeDynamicCap(userText, isCharacterMode = target.isCharacter)

        // Pause recognizer while thinking/speaking unless barge-in wants it hot
        if (!bargeInEnabled) {
            scope.launch(Dispatchers.Main) {
                runCatching { speechRecognizer?.stopListening() }
            }
        }

        _state.update {
            it.copy(
                phase = CallPhase.THINKING,
                userCaption = userText,
                assistantCaption = "",
                activeTokenCap = dynamicCap,
                errorMessage = null
            )
        }

        val activePack = currentInstalledNeuralPack()
        val useNeuralNow = shouldUseNeural(target, activeVoiceSettings, activePack)
        val characterNameFilter = (target as? CallTarget.Character)?.name
        val splitter = when {
            useNeuralNow && activePack?.variant == KokoroPackVariant.KITTEN_NANO_V0_8 -> {
                // KittenTTS Nano runs faster than real-time: stream brisk natural phrases with zero stalls
                SpeechStreamUtils.StreamingSentenceSplitter(firstClauseMinWords = 4, maxClauseWords = 14)
            }
            useNeuralNow -> {
                // Kokoro-82M is heavier: send clean full sentences so prosody stays smooth and gap-free
                SpeechStreamUtils.StreamingSentenceSplitter(firstClauseMinWords = 6, maxClauseWords = Int.MAX_VALUE)
            }
            else -> {
                SpeechStreamUtils.StreamingSentenceSplitter(firstClauseMinWords = 5)
            }
        }
        var gotFirstToken = false

        // Optional low-latency thinking filler cue to mask slow TTFT
        val hasAnyVoiceEngine = _state.value.ttsReady || useNeuralNow
        if (fillerEnabled && hasAnyVoiceEngine) {
            fillerJob = scope.launch(Dispatchers.Main) {
                delay(1550L)
                if (!gotFirstToken && activeTurnToken.get() == myTurn && _state.value.isActive) {
                    val cue = if (target.isCharacter) "Hmm..." else "One sec."
                    enqueueSpeak(cue, myTurn, isFiller = true)
                }
            }
        }

        turnJob = scope.launch {
            val accCaption = StringBuilder()
            try {
                val res = handler(
                    userText,
                    dynamicCap,
                    { delta ->
                        if (activeTurnToken.get() != myTurn) return@handler
                        if (!gotFirstToken) {
                            gotFirstToken = true
                            fillerJob?.cancel()
                        }
                        accCaption.append(delta)
                        _state.update { it.copy(assistantCaption = accCaption.toString()) }
                        val readySentences = splitter.pushDelta(
                            delta = delta,
                            skipActions = activeVoiceSettings.skipActions,
                            characterName = characterNameFilter
                        )
                        for (sentence in readySentences) {
                            enqueueSpeak(sentence, myTurn, isFiller = false)
                        }
                    },
                    { ttftMs ->
                        if (activeTurnToken.get() == myTurn) {
                            _state.update { it.copy(lastTtftMs = ttftMs) }
                        }
                    }
                )
                if (activeTurnToken.get() != myTurn) return@launch
                fillerJob?.cancel()
                val tailSentences = splitter.flush(
                    skipActions = activeVoiceSettings.skipActions,
                    characterName = characterNameFilter
                )
                for (sentence in tailSentences) {
                    enqueueSpeak(sentence, myTurn, isFiller = false)
                }
                _state.update {
                    it.copy(
                        lastDecodeTps = res.decodeTps ?: it.lastDecodeTps,
                        lastTtftMs = res.ttftMs ?: it.lastTtftMs
                    )
                }
                // If TTS wasn't ready or nothing speakable remained, return straight to Listening
                if (pendingUtterances.get() == 0 && _state.value.isActive && !_state.value.isMuted) {
                    scheduleListenRestart(delayMs = 200L)
                }
            } catch (_: CancellationException) {
                // Interrupted by user barge-in or hangup
            } catch (e: Throwable) {
                if (activeTurnToken.get() != myTurn) return@launch
                fillerJob?.cancel()
                _state.update {
                    it.copy(
                        phase = CallPhase.ERROR,
                        errorMessage = e.localizedMessage ?: "Could not generate voice reply."
                    )
                }
                delay(1800L)
                if (_state.value.isActive && !_state.value.isMuted && activeTurnToken.get() == myTurn) {
                    scheduleListenRestart(delayMs = 150L)
                }
            }
        }
    }

    private fun enqueueSpeak(text: String, turnId: Int, isFiller: Boolean) {
        val clean = text.trim()
        if (clean.isEmpty() || !_state.value.isActive) return

        val pack = currentInstalledNeuralPack()
        val useNeural = shouldUseNeural(_state.value.target, activeVoiceSettings, pack)
        if (useNeural && pack != null) {
            val sid = VoiceCatalog.resolveNeuralSpeakerId(activeVoiceSettings, pack.variant)
            val utteranceFinished = AtomicBoolean(false)
            fun finishNeuralUtterance() {
                if (utteranceFinished.compareAndSet(false, true) && activeTurnToken.get() == turnId) {
                    handleUtteranceFinished("turn_${turnId}_neural")
                }
            }
            pendingUtterances.incrementAndGet()
            kokoroEngine.enqueue(
                text = clean,
                sid = sid,
                speed = activeVoiceSettings.safeRate,
                pack = pack,
                onStart = {
                    if (activeTurnToken.get() != turnId || !_state.value.isActive) return@enqueue
                    if (!firstAudioRecorded && !isFiller) {
                        firstAudioRecorded = true
                        val ttfa = (System.currentTimeMillis() - turnStartMs).coerceAtLeast(1L)
                        _state.update { it.copy(lastTtfaMs = ttfa) }
                    }
                    _state.update { st ->
                        if (st.isActive) st.copy(phase = CallPhase.SPEAKING) else st
                    }
                },
                onAmplitude = { rms ->
                    if (activeTurnToken.get() == turnId && _state.value.isActive) {
                        _state.update { it.copy(ttsSpeakingLevel = rms) }
                    }
                },
                onDone = {
                    finishNeuralUtterance()
                },
                onError = { err ->
                    if (activeTurnToken.get() == turnId && _state.value.isActive) {
                        // Graceful fallback notice if neural pack fails mid-call
                        _state.update { it.copy(errorMessage = err) }
                    }
                    finishNeuralUtterance()
                }
            )
            return
        }

        // Standard / Device System TTS path
        val engine = tts ?: return
        if (!_state.value.ttsReady) return
        val kind = if (isFiller) "filler" else "seg"
        val uid = "turn_${turnId}_${kind}_${utteranceSeq.incrementAndGet()}"
        pendingUtterances.incrementAndGet()
        scope.launch(Dispatchers.Main) {
            if (activeTurnToken.get() != turnId || !_state.value.isActive) {
                pendingUtterances.updateAndGet { (it - 1).coerceAtLeast(0) }
                return@launch
            }
            applyVoiceToEngine(activeVoiceSettings)
            runCatching {
                engine.speak(clean, TextToSpeech.QUEUE_ADD, null, uid)
            }.onFailure {
                pendingUtterances.updateAndGet { (it - 1).coerceAtLeast(0) }
            }
        }
    }

    private fun scheduleListenRestart(delayMs: Long) {
        restartJob?.cancel()
        restartJob = scope.launch(Dispatchers.Main) {
            delay(delayMs)
            if (_state.value.isActive && !_state.value.isMuted && turnJob?.isActive != true && pendingUtterances.get() == 0) {
                beginListening()
            }
        }
    }

    private fun startTimer() {
        timerJob?.cancel()
        timerJob = scope.launch {
            while (isActive && _state.value.isActive) {
                val elapsed = (System.currentTimeMillis() - callStartMs).coerceAtLeast(0L)
                _state.update { it.copy(elapsedMs = elapsed) }
                delay(500L)
            }
        }
    }

    private fun startSpeakingPulse() {
        if (speakingAnimJob?.isActive == true) return
        speakingAnimJob = scope.launch {
            var tick = 0
            while (isActive && _state.value.isActive && _state.value.phase == CallPhase.SPEAKING) {
                tick++
                val wave = 0.35f + 0.55f * kotlin.math.abs(kotlin.math.sin(tick * 0.65)).toFloat()
                _state.update { it.copy(ttsSpeakingLevel = wave) }
                delay(90L)
            }
        }
    }

    private fun stopSpeakingPulse() {
        speakingAnimJob?.cancel()
        speakingAnimJob = null
    }
}
