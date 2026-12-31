package com.example.engine

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.example.model.BackendMode
import com.example.model.TranscribeEngineMode
import com.example.model.TuningConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

enum class ChunkStatus {
    QUEUED,
    TRANSCRIBING,
    DONE,
    ERROR
}

data class TranscriptChunkUi(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val durationMs: Long,
    val noiseCutPct: Int,
    val status: ChunkStatus,
    val text: String = "",
    val wavPath: String? = null,
    val errorMessage: String? = null
)

data class TranscribeUiState(
    val isRecording: Boolean = false,
    val isFinalizing: Boolean = false,
    val elapsedMs: Long = 0L,
    val livePartialText: String = "",
    val finalVerbatimText: String = "",
    val rawVerbatimText: String = "",
    val isCleanedUp: Boolean = false,
    val isPolishingWithModel: Boolean = false,
    val chunks: List<TranscriptChunkUi> = emptyList(),
    val waveformBars: List<Float> = List(BAR_COUNT) { 0.08f },
    val activeNoiseCutPct: Int = 0,
    val isSpeechActive: Boolean = false,
    val usingHardwareNoiseSuppressor: Boolean = false,
    val statusLabel: String = "Ready",
    val errorBanner: String? = null,
    val onDeviceSpeechAvailable: Boolean = false
) {
    companion object {
        const val BAR_COUNT = 40
    }
}

class LiveTranscriberController(
    private val context: Context,
    private val runner: LiteRtLmRunner,
    private val scope: CoroutineScope
) {
    private val _state = MutableStateFlow(
        TranscribeUiState(onDeviceSpeechAvailable = checkOnDeviceSpeechAvailable(context))
    )
    val state: StateFlow<TranscribeUiState> = _state.asStateFlow()

    private val chunksDir: File
        get() = File(context.filesDir, "transcribe_chunks").apply { mkdirs() }

    private var timerJob: Job? = null
    private var captureJob: Job? = null
    private var consumerJob: Job? = null
    private var speechRestartJob: Job? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var chunkChannel: Channel<AudioChunkMath.AudioChunk>? = null
    private var sessionStartMs = 0L
    private var liveChunkSeq = 0
    private var activeStopRequested = false
    private var sessionFinalized = false
    private var lastLiveModeStartMs = 0L

    private var activeModelPath: String? = null
    private var activeBackendMode: BackendMode = BackendMode.CPU
    private var activeTuningConfig: TuningConfig = TuningConfig()

    fun clearAll() {
        stopInternal(discardPending = true)
        runCatching { chunksDir.listFiles()?.forEach { it.delete() } }
        liveChunkSeq = 0
        sessionFinalized = false
        _state.value = TranscribeUiState(
            onDeviceSpeechAvailable = checkOnDeviceSpeechAvailable(context),
            statusLabel = "Ready"
        )
    }

    fun toggleCleanUp() {
        val current = _state.value
        if (current.isRecording || current.isPolishingWithModel) return
        val sourceRaw = current.rawVerbatimText.ifBlank { current.finalVerbatimText }.trim()
        if (sourceRaw.isEmpty()) return
        if (current.isCleanedUp) {
            _state.update {
                it.copy(
                    finalVerbatimText = sourceRaw,
                    isCleanedUp = false,
                    statusLabel = "Original wording restored"
                )
            }
        } else {
            val cleaned = AudioChunkMath.cleanUpVerbatimText(sourceRaw)
            _state.update {
                it.copy(
                    rawVerbatimText = sourceRaw,
                    finalVerbatimText = cleaned.ifBlank { sourceRaw },
                    isCleanedUp = true,
                    statusLabel = "Cleaned (wording kept)"
                )
            }
        }
    }

    fun polishWithModel(
        modelPath: String?,
        backendMode: BackendMode,
        tuningConfig: TuningConfig
    ) {
        val current = _state.value
        if (current.isRecording || current.isFinalizing || current.isPolishingWithModel) return
        val sourceRaw = current.rawVerbatimText.ifBlank { current.finalVerbatimText }.trim()
        if (sourceRaw.isEmpty() || modelPath.isNullOrBlank()) return

        _state.update {
            it.copy(
                rawVerbatimText = sourceRaw,
                isPolishingWithModel = true,
                errorBanner = null,
                statusLabel = "Punctuating verbatim…"
            )
        }
        scope.launch {
            try {
                val polished = runner.polishTranscriptConservative(
                    modelPath = modelPath,
                    rawText = sourceRaw,
                    backendMode = backendMode,
                    config = tuningConfig
                )
                val safeOut = polished.trim().ifBlank { sourceRaw }
                _state.update {
                    it.copy(
                        finalVerbatimText = safeOut,
                        isCleanedUp = true,
                        isPolishingWithModel = false,
                        statusLabel = "Punctuated (Original available)"
                    )
                }
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        isPolishingWithModel = false,
                        errorBanner = "Punctuate skipped: ${e.localizedMessage ?: "model busy"}",
                        statusLabel = "Done"
                    )
                }
            }
        }
    }

    fun start(
        engineMode: TranscribeEngineMode,
        noiseGateEnabled: Boolean,
        maxChunkSec: Int,
        modelPath: String?,
        backendMode: BackendMode,
        tuningConfig: TuningConfig
    ) {
        if (_state.value.isRecording || _state.value.isFinalizing) return
        activeStopRequested = false
        sessionFinalized = false
        activeModelPath = modelPath
        activeBackendMode = backendMode
        activeTuningConfig = tuningConfig
        sessionStartMs = System.currentTimeMillis()
        startTimer()

        when (engineMode) {
            TranscribeEngineMode.LIVE_FAST -> startLiveSpeechLoop()
            TranscribeEngineMode.CHUNK_EXACT -> {
                if (modelPath.isNullOrBlank()) {
                    stopTimer()
                    _state.update {
                        it.copy(
                            errorBanner = "Load a multimodal Gemma 4 .litertlm model (or switch to Live Fast) to transcribe chunks."
                        )
                    }
                    return
                }
                startChunkedAudioCapture(noiseGateEnabled, maxChunkSec)
            }
        }
    }

    fun stop() {
        if (!_state.value.isRecording) return
        activeStopRequested = true
        stopTimer()
        _state.update {
            it.copy(
                isRecording = false,
                isFinalizing = true,
                statusLabel = "Finalizing transcript…"
            )
        }
        speechRestartJob?.cancel()
        speechRestartJob = null
        val rec = speechRecognizer
        if (rec != null) {
            scope.launch(Dispatchers.Main) {
                runCatching { rec.stopListening() }
                delay(450L)
                finalizeSpeechIfIdle()
            }
        }
        // For AudioRecord mode, captureJob checks activeStopRequested, flushes tail chunk, and closes channel.
    }

    fun retryChunk(
        chunkIndex: Int,
        modelPath: String?,
        backendMode: BackendMode,
        tuningConfig: TuningConfig
    ) {
        val target = _state.value.chunks.firstOrNull { it.index == chunkIndex } ?: return
        val path = target.wavPath ?: return
        val file = File(path)
        if (!file.exists() || modelPath.isNullOrBlank()) return

        scope.launch {
            updateChunk(chunkIndex) { it.copy(status = ChunkStatus.TRANSCRIBING, errorMessage = null) }
            try {
                val wavBytes = withContext(Dispatchers.IO) { file.readBytes() }
                val text = runner.transcribeAudioChunk(
                    modelPath = modelPath,
                    wavBytes = wavBytes,
                    backendMode = backendMode,
                    config = tuningConfig,
                    onPartial = { partial ->
                        updateChunk(chunkIndex) { it.copy(text = partial) }
                        recomputeFinalText()
                    }
                )
                updateChunk(chunkIndex) {
                    it.copy(status = ChunkStatus.DONE, text = text, errorMessage = null)
                }
                recomputeFinalText()
            } catch (e: Throwable) {
                updateChunk(chunkIndex) {
                    it.copy(
                        status = ChunkStatus.ERROR,
                        errorMessage = e.localizedMessage ?: "Retry failed"
                    )
                }
            }
        }
    }

    fun release() {
        stopInternal(discardPending = true)
    }

    private fun startTimer() {
        timerJob?.cancel()
        timerJob = scope.launch {
            while (isActive) {
                val elapsed = (System.currentTimeMillis() - sessionStartMs).coerceAtLeast(0L)
                _state.update { it.copy(elapsedMs = elapsed) }
                delay(120L)
            }
        }
    }

    private fun stopTimer() {
        timerJob?.cancel()
        timerJob = null
    }

    private fun startLiveSpeechLoop() {
        _state.update {
            it.copy(
                isRecording = true,
                isFinalizing = false,
                errorBanner = null,
                statusLabel = if (it.onDeviceSpeechAvailable) "Listening offline…" else "Listening live…"
            )
        }
        scope.launch(Dispatchers.Main) {
            createOrResetRecognizer()
            beginSingleUtterance()
        }
    }

    private fun createOrResetRecognizer() {
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
        val useOnDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
        val recognizer = runCatching {
            if (useOnDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            else SpeechRecognizer.createSpeechRecognizer(context)
        }.getOrElse {
            runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
        }
        if (recognizer == null) {
            stopInternal(discardPending = false)
            _state.update {
                it.copy(
                    errorBanner = "Speech recognition service is unavailable on this device. Use Chunk Exact with Gemma 4 instead."
                )
            }
            return
        }
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                lastLiveModeStartMs = System.currentTimeMillis() - sessionStartMs
                _state.update { it.copy(statusLabel = if (it.onDeviceSpeechAvailable) "Listening offline…" else "Listening live…") }
            }

            override fun onBeginningOfSpeech() {
                _state.update { it.copy(isSpeechActive = true) }
            }

            override fun onRmsChanged(rmsdB: Float) {
                val level = ((rmsdB + 2f) / 12f).coerceIn(0.06f, 1f)
                pushWaveformSample(level)
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                _state.update { it.copy(isSpeechActive = false) }
            }

            override fun onError(error: Int) {
                if (activeStopRequested) {
                    finalizeSpeechIfIdle()
                    return
                }
                val restartable = error == SpeechRecognizer.ERROR_NO_MATCH ||
                    error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                    error == SpeechRecognizer.ERROR_CLIENT
                if (restartable && _state.value.isRecording) {
                    scheduleLiveRestart(delayMs = 120L)
                } else if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    stopInternal(discardPending = false)
                    _state.update { it.copy(errorBanner = "Microphone permission is required for live transcription.") }
                } else if (error == SpeechRecognizer.ERROR_AUDIO || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                    scheduleLiveRestart(delayMs = 260L)
                } else {
                    _state.update {
                        it.copy(errorBanner = "Speech engine notice (code $error). Retrying…")
                    }
                    scheduleLiveRestart(delayMs = 400L)
                }
            }

            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    appendCompletedLiveUtterance(text)
                }
                if (activeStopRequested) {
                    finalizeSpeechIfIdle()
                } else if (_state.value.isRecording) {
                    scheduleLiveRestart(delayMs = 80L)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim().orEmpty()
                _state.update { it.copy(livePartialText = partial, isSpeechActive = partial.isNotEmpty()) }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        speechRecognizer = recognizer
    }

    private fun beginSingleUtterance() {
        val rec = speechRecognizer ?: return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
        }
        runCatching { rec.startListening(intent) }.onFailure {
            _state.update { st -> st.copy(errorBanner = "Could not start microphone listener.") }
        }
    }

    private fun scheduleLiveRestart(delayMs: Long) {
        speechRestartJob?.cancel()
        speechRestartJob = scope.launch(Dispatchers.Main) {
            delay(delayMs)
            if (_state.value.isRecording && !activeStopRequested) {
                beginSingleUtterance()
            }
        }
    }

    private fun appendCompletedLiveUtterance(text: String) {
        val nowMs = (System.currentTimeMillis() - sessionStartMs).coerceAtLeast(0L)
        val startMs = lastLiveModeStartMs.coerceIn(0L, nowMs)
        val chunk = TranscriptChunkUi(
            index = liveChunkSeq++,
            startMs = startMs,
            endMs = nowMs,
            durationMs = (nowMs - startMs).coerceAtLeast(300L),
            noiseCutPct = 0,
            status = ChunkStatus.DONE,
            text = text
        )
        _state.update { st ->
            val updated = st.chunks + chunk
            val joined = AudioChunkMath.joinVerbatimChunks(updated.map { it.text })
            st.copy(
                chunks = updated,
                livePartialText = "",
                rawVerbatimText = joined,
                finalVerbatimText = joined,
                isCleanedUp = false
            )
        }
    }

    private fun finalizeSpeechIfIdle() {
        if (sessionFinalized) return
        sessionFinalized = true
        val trailingPartial = _state.value.livePartialText.trim()
        if (trailingPartial.isNotEmpty()) {
            appendCompletedLiveUtterance(trailingPartial)
        }
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
        _state.update {
            it.copy(
                isRecording = false,
                isFinalizing = false,
                isSpeechActive = false,
                livePartialText = "",
                waveformBars = List(TranscribeUiState.BAR_COUNT) { 0.08f },
                statusLabel = if (it.finalVerbatimText.isBlank()) "Ready" else "Done"
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun startChunkedAudioCapture(noiseGateEnabled: Boolean, maxChunkSec: Int) {
        val sampleRate = AudioChunkMath.SAMPLE_RATE
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(AudioChunkMath.FRAME_SAMPLES * 8)

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        } catch (e: Throwable) {
            stopTimer()
            _state.update {
                it.copy(errorBanner = "Microphone could not open (${e.localizedMessage ?: "AudioRecord error"}). ")
            }
            return
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record.release() }
            stopTimer()
            _state.update { it.copy(errorBanner = "Microphone initialization failed.") }
            return
        }

        val sessionId = record.audioSessionId
        val ns = if (NoiseSuppressor.isAvailable()) runCatching { NoiseSuppressor.create(sessionId) }.getOrNull() else null
        val aec = if (AcousticEchoCanceler.isAvailable()) runCatching { AcousticEchoCanceler.create(sessionId) }.getOrNull() else null
        val agc = if (AutomaticGainControl.isAvailable()) runCatching { AutomaticGainControl.create(sessionId) }.getOrNull() else null
        val usingNs = ns != null

        val channel = Channel<AudioChunkMath.AudioChunk>(capacity = Channel.UNLIMITED)
        chunkChannel = channel

        _state.update {
            it.copy(
                isRecording = true,
                isFinalizing = false,
                errorBanner = null,
                usingHardwareNoiseSuppressor = usingNs,
                statusLabel = if (usingNs) "Recording • HW Noise Cut" else "Recording • DSP Noise Cut"
            )
        }

        consumerJob?.cancel()
        consumerJob = scope.launch(Dispatchers.IO) {
            for (chunk in channel) {
                val wavBytes = chunk.toWavBytes()
                val wavFile = File(chunksDir, "chunk_${chunk.index}.wav")
                runCatching { wavFile.writeBytes(wavBytes) }

                updateChunk(chunk.index) { it.copy(status = ChunkStatus.TRANSCRIBING, wavPath = wavFile.absolutePath) }
                val modelPath = activeModelPath
                if (modelPath.isNullOrBlank()) {
                    updateChunk(chunk.index) {
                        it.copy(status = ChunkStatus.ERROR, errorMessage = "No multimodal model loaded")
                    }
                    continue
                }
                try {
                    val verbatim = runner.transcribeAudioChunk(
                        modelPath = modelPath,
                        wavBytes = wavBytes,
                        backendMode = activeBackendMode,
                        config = activeTuningConfig,
                        onPartial = { partial ->
                            updateChunk(chunk.index) { it.copy(text = partial) }
                            recomputeFinalText()
                        }
                    )
                    updateChunk(chunk.index) {
                        it.copy(status = ChunkStatus.DONE, text = verbatim, errorMessage = null)
                    }
                    recomputeFinalText()
                } catch (e: Throwable) {
                    updateChunk(chunk.index) {
                        it.copy(
                            status = ChunkStatus.ERROR,
                            errorMessage = e.localizedMessage ?: "Audio decode failed"
                        )
                    }
                }
            }
            _state.update {
                it.copy(
                    isFinalizing = false,
                    isSpeechActive = false,
                    waveformBars = List(TranscribeUiState.BAR_COUNT) { 0.08f },
                    statusLabel = if (it.finalVerbatimText.isBlank()) "Ready" else "Done"
                )
            }
        }

        val chunker = AudioChunkMath.DynamicAudioChunker(
            noiseGateEnabled = noiseGateEnabled,
            maxChunkSec = maxChunkSec
        )
        captureJob?.cancel()
        captureJob = scope.launch(Dispatchers.IO) {
            val buf = ShortArray(AudioChunkMath.FRAME_SAMPLES)
            var uiTick = 0
            try {
                record.startRecording()
                while (isActive && !activeStopRequested) {
                    val read = record.read(buf, 0, buf.size)
                    if (read > 0) {
                        val frame = if (read == buf.size) buf.copyOf() else buf.copyOf(read)
                        val (analysis, emitted) = chunker.pushFrame(frame)
                        uiTick++
                        if (uiTick % 2 == 0) {
                            pushWaveformSample(analysis.normalizedLevel, analysis.isSpeech, chunker.overallNoiseCutPct)
                        }
                        if (emitted != null) {
                            enqueueChunk(emitted, channel)
                        }
                    } else {
                        delay(10L)
                    }
                }
                chunker.flushFinal()?.let { tail ->
                    enqueueChunk(tail, channel)
                }
            } finally {
                runCatching { record.stop() }
                runCatching { record.release() }
                runCatching { ns?.release() }
                runCatching { aec?.release() }
                runCatching { agc?.release() }
                channel.close()
            }
        }
    }

    private fun enqueueChunk(
        chunk: AudioChunkMath.AudioChunk,
        channel: Channel<AudioChunkMath.AudioChunk>
    ) {
        val ui = TranscriptChunkUi(
            index = chunk.index,
            startMs = chunk.startMs,
            endMs = chunk.endMs,
            durationMs = chunk.durationMs,
            noiseCutPct = chunk.noiseCutPct,
            status = ChunkStatus.QUEUED
        )
        _state.update { it.copy(chunks = it.chunks + ui) }
        channel.trySend(chunk)
    }

    private fun updateChunk(index: Int, transform: (TranscriptChunkUi) -> TranscriptChunkUi) {
        _state.update { st ->
            st.copy(
                chunks = st.chunks.map { if (it.index == index) transform(it) else it }
            )
        }
    }

    private fun recomputeFinalText() {
        _state.update { st ->
            val joined = AudioChunkMath.joinVerbatimChunks(
                st.chunks.sortedBy { it.index }.map { it.text }
            )
            st.copy(
                rawVerbatimText = joined,
                finalVerbatimText = joined,
                isCleanedUp = false
            )
        }
    }

    private fun pushWaveformSample(
        level: Float,
        speechActive: Boolean? = null,
        noiseCutPct: Int? = null
    ) {
        _state.update { st ->
            val nextBars = st.waveformBars.drop(1) + level.coerceIn(0.06f, 1f)
            st.copy(
                waveformBars = nextBars,
                isSpeechActive = speechActive ?: st.isSpeechActive,
                activeNoiseCutPct = noiseCutPct ?: st.activeNoiseCutPct
            )
        }
    }

    private fun stopInternal(discardPending: Boolean) {
        activeStopRequested = true
        stopTimer()
        speechRestartJob?.cancel()
        speechRestartJob = null
        captureJob?.cancel()
        captureJob = null
        if (discardPending) {
            consumerJob?.cancel()
            consumerJob = null
        }
        runCatching { chunkChannel?.close() }
        chunkChannel = null
        scope.launch(Dispatchers.Main) {
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
        }
    }

    companion object {
        fun checkOnDeviceSpeechAvailable(context: Context): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
            } else {
                false
            }
    }
}
