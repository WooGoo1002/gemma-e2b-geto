package com.example.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKittenModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt

/**
 * High-speed on-device neural speech synthesis engine (Sherpa-ONNX 1.13.2 with built-in espeak-ng):
 * - Routes audio to the normal media loudspeaker (USAGE_MEDIA + CONTENT_TYPE_SPEECH) with safe
 *   AudioTrack fallback if low-latency mode is rejected by the device HAL.
 * - Serializes all native OfflineTts calls under a single mutex (OfflineTts is not thread-safe).
 * - Uses direct generate() for KittenTTS Nano v0.8 (single-batch per sentence, avoids JNI callback
 *   trampoline issues) while keeping decoupled producer-consumer streaming across sentences/clauses.
 * - Pre-validates espeak-ng-data tables and model files in Kotlin before calling into native C++ so
 *   incomplete packs produce a readable error instead of triggering SHERPA_ONNX_EXIT(-1).
 */
class KokoroNeuralTtsEngine(
    private val scope: CoroutineScope,
    context: Context? = null
) {
    private data class SpeakRequest(
        val text: String,
        val sid: Int,
        val speed: Float,
        val pack: InstalledKokoroPack,
        val generation: Int,
        val isPreview: Boolean,
        val onStart: () -> Unit,
        val onAmplitude: (Float) -> Unit,
        val onDone: () -> Unit,
        val onError: (String) -> Unit
    )

    private data class PcmPacket(
        val samples: ShortArray?,
        val rms: Float,
        val generation: Int,
        val isFirst: Boolean,
        val isLast: Boolean,
        val onStart: () -> Unit,
        val onAmplitude: (Float) -> Unit,
        val onDone: () -> Unit
    )

    private val prefs = context?.applicationContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val nativeMutex = Mutex()
    private val audioLock = Any()

    private var offlineTts: OfflineTts? = null
    private var loadedKey: String? = null
    private var loadedSampleRate: Int = 24000
    private var activeTrack: AudioTrack? = null

    private val playbackGen = AtomicInteger(0)
    private val cancelCurrent = AtomicBoolean(false)

    private val synthQueue = Channel<SpeakRequest>(capacity = Channel.UNLIMITED)
    // Bounded lookahead buffer so synthesis stays ahead of playback without unbounded RAM growth
    private val pcmQueue = Channel<PcmPacket>(capacity = 12)

    private var synthJob: Job? = null
    private var playJob: Job? = null

    init {
        ensureWorkersStarted()
    }

    /**
     * Returns a human-readable hint if the previous process terminated mid-native-call.
     */
    fun consumePreviousNativeCrashStep(): String? {
        val step = prefs?.getString(KEY_ACTIVE_NATIVE_STEP, null)?.takeIf { it.isNotBlank() }
        if (step != null) {
            prefs?.edit()?.remove(KEY_ACTIVE_NATIVE_STEP)?.apply()
        }
        return step
    }

    private fun markNativeStep(step: String?) {
        val p = prefs ?: return
        if (step == null) {
            p.edit().remove(KEY_ACTIVE_NATIVE_STEP).commit()
        } else {
            p.edit().putString(KEY_ACTIVE_NATIVE_STEP, step).commit()
        }
    }

    private fun ensureWorkersStarted() {
        if (synthJob?.isActive != true) {
            synthJob = scope.launch(Dispatchers.IO) {
                for (req in synthQueue) {
                    if (req.generation != playbackGen.get()) {
                        req.onDone()
                        continue
                    }
                    executeSynthesis(req)
                }
            }
        }
        if (playJob?.isActive != true) {
            playJob = scope.launch(Dispatchers.IO) {
                for (pkt in pcmQueue) {
                    if (pkt.generation != playbackGen.get()) {
                        if (pkt.isLast) {
                            pkt.onAmplitude(0.08f)
                            pkt.onDone()
                        }
                        continue
                    }
                    executePlaybackPacket(pkt)
                }
            }
        }
    }

    /**
     * Loads the model and performs a tiny silent inference to warm ONNX Runtime arenas
     * and wake big CPU cores before the user finishes their first spoken turn.
     */
    suspend fun warmup(pack: InstalledKokoroPack, useMandarinFsts: Boolean = false): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                nativeMutex.withLock {
                    val tts = ensureLoadedLocked(pack, useMandarinFsts) ?: return@withLock false
                    ensureAudioTrack(loadedSampleRate)
                    markNativeStep("warmup:${pack.variant}")
                    val out = try {
                        tts.generate("Hi.", 0, 1.0f)
                    } finally {
                        markNativeStep(null)
                    }
                    val ok = out.samples.isNotEmpty()
                    Log.i(TAG, "Warmup ${pack.variant} ok=$ok samples=${out.samples.size} sr=${out.sampleRate}")
                    ok
                }
            }.onFailure {
                markNativeStep(null)
                Log.e(TAG, "Warmup failed for ${pack.variant}", it)
            }.getOrDefault(false)
        }

    fun enqueue(
        text: String,
        sid: Int,
        speed: Float,
        pack: InstalledKokoroPack,
        onStart: () -> Unit = {},
        onAmplitude: (Float) -> Unit = {},
        onDone: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        ensureWorkersStarted()
        val gen = playbackGen.get()
        cancelCurrent.set(false)
        synthQueue.trySend(
            SpeakRequest(
                text = text,
                sid = sid,
                speed = speed.coerceIn(0.65f, 1.5f),
                pack = pack,
                generation = gen,
                isPreview = false,
                onStart = onStart,
                onAmplitude = onAmplitude,
                onDone = onDone,
                onError = onError
            )
        )
    }

    fun preview(
        text: String,
        sid: Int,
        speed: Float,
        pack: InstalledKokoroPack,
        onStart: () -> Unit = {},
        onAmplitude: (Float) -> Unit = {},
        onDone: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        stop()
        ensureWorkersStarted()
        val gen = playbackGen.get()
        cancelCurrent.set(false)
        synthQueue.trySend(
            SpeakRequest(
                text = text,
                sid = sid,
                speed = speed.coerceIn(0.65f, 1.5f),
                pack = pack,
                generation = gen,
                isPreview = true,
                onStart = onStart,
                onAmplitude = onAmplitude,
                onDone = onDone,
                onError = onError
            )
        )
    }

    /**
     * Immediately interrupts active playback and discards queued PCM audio for crisp barge-in.
     */
    fun stop() {
        playbackGen.incrementAndGet()
        cancelCurrent.set(true)
        synchronized(audioLock) {
            activeTrack?.let { tr ->
                runCatching { tr.pause() }
                runCatching { tr.flush() }
            }
        }
    }

    fun unload() {
        stop()
        scope.launch(Dispatchers.IO) {
            nativeMutex.withLock {
                releaseInternalLocked()
            }
        }
    }

    fun release() {
        stop()
        synthJob?.cancel()
        synthJob = null
        playJob?.cancel()
        playJob = null
        synchronized(audioLock) {
            runCatching { activeTrack?.release() }
            activeTrack = null
        }
        runCatching { offlineTts?.release() }
        offlineTts = null
        loadedKey = null
    }

    private suspend fun executeSynthesis(req: SpeakRequest) {
        var sentAny = false
        var totalSamples = 0L
        val startedMs = System.currentTimeMillis()
        try {
            val safeText = sanitizeInputForNative(req.text)
            if (safeText.isEmpty()) {
                req.onAmplitude(0.08f)
                req.onDone()
                return
            }

            val needsMandarinFsts = containsCjk(safeText)
            val useDirectGenerate = req.pack.variant == KokoroPackVariant.KITTEN_NANO_V0_8

            nativeMutex.withLock {
                val tts = ensureLoadedLocked(req.pack, needsMandarinFsts)
                    ?: error("Could not load ${req.pack.variant.displayLabel} voice pack.")
                if (req.generation != playbackGen.get() || cancelCurrent.get()) {
                    req.onDone()
                    return
                }

                val numSpeakers = tts.numSpeakers()
                val safeSid = req.sid.coerceIn(0, (numSpeakers - 1).coerceAtLeast(0))

                markNativeStep("synthesizing:${req.pack.variant}:sid=$safeSid")
                val generated = try {
                    if (useDirectGenerate) {
                        // KittenTTS generates each sentence in a single batch; calling generate()
                        // directly skips the JNI callback trampoline for maximum stability & speed.
                        tts.generate(safeText, safeSid, req.speed)
                    } else {
                        tts.generateWithCallback(safeText, safeSid, req.speed) { samples ->
                            if (req.generation != playbackGen.get() || cancelCurrent.get()) {
                                return@generateWithCallback 0
                            }
                            if (samples.isNotEmpty()) {
                                totalSamples += samples.size
                                val rms = computeNormalizedRms(samples)
                                val pcm = floatToPcm16(samples)
                                val isFirst = !sentAny
                                sentAny = true
                                val packet = PcmPacket(
                                    samples = pcm,
                                    rms = rms,
                                    generation = req.generation,
                                    isFirst = isFirst,
                                    isLast = false,
                                    onStart = req.onStart,
                                    onAmplitude = req.onAmplitude,
                                    onDone = req.onDone
                                )
                                if (pcmQueue.trySend(packet).isFailure && req.generation == playbackGen.get()) {
                                    kotlinx.coroutines.runBlocking {
                                        pcmQueue.send(packet)
                                    }
                                }
                            }
                            1
                        }
                    }
                } finally {
                    markNativeStep(null)
                }

                if (!sentAny && generated.samples.isNotEmpty() && req.generation == playbackGen.get() && !cancelCurrent.get()) {
                    totalSamples += generated.samples.size
                    sentAny = true
                    pcmQueue.send(
                        PcmPacket(
                            samples = floatToPcm16(generated.samples),
                            rms = computeNormalizedRms(generated.samples),
                            generation = req.generation,
                            isFirst = true,
                            isLast = false,
                            onStart = req.onStart,
                            onAmplitude = req.onAmplitude,
                            onDone = req.onDone
                        )
                    )
                }

                val elapsedMs = System.currentTimeMillis() - startedMs
                Log.i(
                    TAG,
                    "Synth ${req.pack.variant} sid=$safeSid/$numSpeakers samples=$totalSamples elapsed=${elapsedMs}ms preview=${req.isPreview}"
                )
            }

            if (req.generation == playbackGen.get() && !cancelCurrent.get()) {
                if (!sentAny) {
                    Log.e(TAG, "Empty audio returned for text='${safeText.take(60)}' variant=${req.pack.variant}")
                    req.onError("${req.pack.variant.displayLabel} produced no audio for this phrase. Check the voice pack files.")
                    req.onAmplitude(0.08f)
                    req.onDone()
                } else {
                    pcmQueue.send(
                        PcmPacket(
                            samples = null,
                            rms = 0.08f,
                            generation = req.generation,
                            isFirst = false,
                            isLast = true,
                            onStart = req.onStart,
                            onAmplitude = req.onAmplitude,
                            onDone = req.onDone
                        )
                    )
                }
            } else {
                req.onAmplitude(0.08f)
                req.onDone()
            }
        } catch (_: CancellationException) {
            markNativeStep(null)
            req.onAmplitude(0.08f)
            req.onDone()
        } catch (t: Throwable) {
            markNativeStep(null)
            Log.e(TAG, "Synthesis failed for ${req.pack.variant}", t)
            if (req.generation == playbackGen.get()) {
                req.onError(t.localizedMessage ?: "Neural voice synthesis failed.")
            }
            req.onAmplitude(0.08f)
            req.onDone()
        }
    }

    private fun executePlaybackPacket(pkt: PcmPacket) {
        try {
            val samples = pkt.samples
            if (samples != null && samples.isNotEmpty()) {
                val track = ensureAudioTrack(loadedSampleRate)
                if (track.state != AudioTrack.STATE_INITIALIZED) {
                    Log.e(TAG, "AudioTrack failed to initialize for sr=$loadedSampleRate")
                    return
                }
                synchronized(audioLock) {
                    if (pkt.generation != playbackGen.get() || cancelCurrent.get()) return
                    if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                        runCatching { track.play() }
                    }
                }
                if (pkt.isFirst) {
                    pkt.onStart()
                }
                // Emit live RMS in ~80ms slices for smooth ring pulsing on loudspeaker playback
                val sliceSize = (loadedSampleRate / 12).coerceAtLeast(1024)
                var offset = 0
                while (offset < samples.size && pkt.generation == playbackGen.get() && !cancelCurrent.get()) {
                    val count = (samples.size - offset).coerceAtMost(sliceSize)
                    val sliceRms = if (count == samples.size) pkt.rms else computePcm16Rms(samples, offset, count)
                    pkt.onAmplitude(sliceRms)
                    val written = runCatching {
                        track.write(samples, offset, count, AudioTrack.WRITE_BLOCKING)
                    }.getOrDefault(-1)
                    if (written <= 0) break
                    offset += written
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "AudioTrack playback error", t)
        } finally {
            if (pkt.isLast) {
                if (pkt.generation == playbackGen.get() && !cancelCurrent.get()) {
                    // Let the final ~110ms inside AudioTrack's hardware ring finish playing out of the loudspeaker
                    // before onDone() tells SpeechRecognizer to start listening again (prevents clipped final syllables).
                    runCatching { Thread.sleep(110L) }
                }
                pkt.onAmplitude(0.08f)
                pkt.onDone()
            }
        }
    }

    private fun ensureLoadedLocked(pack: InstalledKokoroPack, useMandarinFsts: Boolean): OfflineTts? {
        val key = "${pack.dir.absolutePath}|${pack.variant}|fst=$useMandarinFsts"
        val current = offlineTts
        if (current != null && (loadedKey == key || (!useMandarinFsts && loadedKey?.startsWith("${pack.dir.absolutePath}|${pack.variant}") == true))) {
            return current
        }
        releaseInternalLocked()

        validatePackBeforeNativeLoad(pack)

        val espeakPath = pack.espeakDataDir?.absolutePath.orEmpty()
        val loadStartMs = System.currentTimeMillis()
        val cores = Runtime.getRuntime().availableProcessors()
        val modelCfg = if (pack.variant == KokoroPackVariant.KITTEN_NANO_V0_8) {
            // 2 threads runs faster on KittenTTS Nano (avoids thread-pool contention) and leaves cores for Gemma 4.
            OfflineTtsModelConfig(
                kitten = OfflineTtsKittenModelConfig(
                    model = pack.modelFile.absolutePath,
                    voices = pack.voicesFile.absolutePath,
                    tokens = pack.tokensFile.absolutePath,
                    dataDir = espeakPath,
                    lengthScale = 1.0f
                ),
                numThreads = cores.coerceIn(1, 2),
                debug = false,
                provider = "cpu"
            )
        } else {
            val kokoroCfg = OfflineTtsKokoroModelConfig(
                model = pack.modelFile.absolutePath,
                voices = pack.voicesFile.absolutePath,
                tokens = pack.tokensFile.absolutePath,
                dataDir = espeakPath,
                lexicon = pack.lexiconCsv,
                lang = "",
                dictDir = if (useMandarinFsts) pack.dictDir?.absolutePath.orEmpty() else "",
                lengthScale = 1.0f
            )
            OfflineTtsModelConfig(
                kokoro = kokoroCfg,
                numThreads = cores.coerceIn(2, 4),
                debug = false,
                provider = "cpu"
            )
        }
        val ttsCfg = OfflineTtsConfig(
            model = modelCfg,
            ruleFsts = if (pack.variant == KokoroPackVariant.MULTI_LANG_V1_0 && useMandarinFsts) pack.ruleFstsCsv else "",
            ruleFars = "",
            maxNumSentences = 1,
            silenceScale = 0.14f
        )
        markNativeStep("loading:${pack.variant}")
        val created = try {
            OfflineTts(assetManager = null, config = ttsCfg)
        } finally {
            markNativeStep(null)
        }
        loadedSampleRate = created.sampleRate().takeIf { it in 8000..48000 } ?: 24000
        offlineTts = created
        loadedKey = key
        Log.i(
            TAG,
            "Loaded ${pack.variant} (sherpa-onnx 1.13.2) in ${System.currentTimeMillis() - loadStartMs}ms sr=$loadedSampleRate speakers=${created.numSpeakers()}"
        )
        return created
    }

    private fun releaseInternalLocked() {
        runCatching { offlineTts?.release() }
        offlineTts = null
        loadedKey = null
    }

    private fun ensureAudioTrack(sampleRate: Int): AudioTrack = synchronized(audioLock) {
        val existing = activeTrack
        if (existing != null && existing.sampleRate == sampleRate && existing.state == AudioTrack.STATE_INITIALIZED) {
            return existing
        }
        runCatching { existing?.release() }
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast((sampleRate * 2 * 12) / 100) // ~120ms responsive buffer

        fun buildTrack(lowLatency: Boolean): AudioTrack {
            val builder = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA) // Normal loudspeaker (not earpiece!)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(minBuf)
            if (lowLatency && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            }
            return builder.build()
        }

        val track = runCatching { buildTrack(lowLatency = true) }
            .getOrElse { buildTrack(lowLatency = false) }
            .let { candidate ->
                if (candidate.state == AudioTrack.STATE_INITIALIZED) {
                    candidate
                } else {
                    runCatching { candidate.release() }
                    buildTrack(lowLatency = false)
                }
            }
        activeTrack = track
        track
    }

    companion object {
        private const val TAG = "NeuralTTS"
        private const val PREFS_NAME = "agnite_neural_tts_diag"
        private const val KEY_ACTIVE_NATIVE_STEP = "active_native_step"

        private val REQUIRED_ESPEAK_FILES = listOf(
            "phontab",
            "phonindex",
            "phondata",
            "intonations",
            "en_dict",
            "lang/gmw/en-US"
        )

        /**
         * Validates required files in Kotlin before calling into Sherpa-ONNX C++ so corrupt or
         * incomplete packs throw a readable error instead of calling SHERPA_ONNX_EXIT(-1).
         */
        fun validatePackBeforeNativeLoad(pack: InstalledKokoroPack) {
            if (!pack.modelFile.isFile || pack.modelFile.length() < 1_000_000L) {
                error("Voice model file is missing or incomplete. Please re-download the pack.")
            }
            if (!pack.voicesFile.isFile || pack.voicesFile.length() < 100_000L || pack.voicesFile.length() % 4L != 0L) {
                error("Voice embedding file (voices.bin) is missing or corrupted.")
            }
            if (!pack.tokensFile.isFile || pack.tokensFile.length() < 50L) {
                error("Voice tokens.txt file is missing or empty.")
            }
            if (pack.variant == KokoroPackVariant.KITTEN_NANO_V0_8 || pack.variant == KokoroPackVariant.EN_V0_19) {
                val espeakDir = pack.espeakDataDir
                    ?: error("${pack.variant.displayLabel} is missing espeak-ng-data. Please re-download the pack.")
                val missing = REQUIRED_ESPEAK_FILES.filter { rel ->
                    val f = File(espeakDir, rel)
                    !f.isFile || f.length() <= 0L
                }
                if (missing.isNotEmpty()) {
                    error("Voice pack is missing espeak-ng-data files (${missing.joinToString()}). Please re-download.")
                }
            }
        }

        fun sanitizeInputForNative(text: String): String {
            return text
                .replace('\u0000', ' ')
                .replace(Regex("\\s+"), " ")
                .trim()
        }

        fun containsCjk(text: String): Boolean {
            for (ch in text) {
                val block = Character.UnicodeBlock.of(ch)
                if (block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
                    block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A ||
                    block == Character.UnicodeBlock.HIRAGANA ||
                    block == Character.UnicodeBlock.KATAKANA
                ) {
                    return true
                }
            }
            return false
        }

        fun floatToPcm16(samples: FloatArray): ShortArray {
            val out = ShortArray(samples.size)
            for (i in samples.indices) {
                val clamped = samples[i].coerceIn(-1f, 1f)
                out[i] = (clamped * 32767f).toInt().toShort()
            }
            return out
        }

        fun computeNormalizedRms(samples: FloatArray): Float {
            if (samples.isEmpty()) return 0.08f
            var sumSq = 0.0
            val step = (samples.size / 512).coerceAtLeast(1)
            var count = 0
            var i = 0
            while (i < samples.size) {
                val s = samples[i].toDouble()
                sumSq += s * s
                count++
                i += step
            }
            val rms = sqrt(sumSq / count.coerceAtLeast(1)).toFloat()
            return (rms * 4.5f).coerceIn(0.08f, 1f)
        }

        fun computePcm16Rms(samples: ShortArray, offset: Int, count: Int): Float {
            if (count <= 0) return 0.08f
            var sumSq = 0.0
            val step = (count / 256).coerceAtLeast(1)
            var sampled = 0
            var i = offset
            val end = (offset + count).coerceAtMost(samples.size)
            while (i < end) {
                val norm = samples[i] / 32767.0
                sumSq += norm * norm
                sampled++
                i += step
            }
            val rms = sqrt(sumSq / sampled.coerceAtLeast(1)).toFloat()
            return (rms * 4.5f).coerceIn(0.08f, 1f)
        }
    }
}
