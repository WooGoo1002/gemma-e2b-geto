package com.example.engine

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure JVM-testable audio DSP & dynamic chunking primitives for 16 kHz mono 16-bit PCM:
 *
 * 1. 1st-order high-pass filter (~85 Hz) cuts fan hum, air-conditioning rumble & handling thumps.
 * 2. Adaptive noise-floor RMS tracker & SNR gate detects speech vs background noise dynamically.
 * 3. Pause-aware chunker buffers a 350 ms pre-roll so opening syllables are never clipped,
 *    drops prolonged pure-silence frames, and cuts chunks cleanly at natural pauses OR maxChunkMs
 *    with a tiny overlap tail on force-cuts so words never get split away.
 * 4. Standard RIFF/WAVE header writer for LiteRT-LM Content.AudioBytes.
 */
object AudioChunkMath {
    const val SAMPLE_RATE = 16_000
    const val CHANNELS = 1
    const val BITS_PER_SAMPLE = 16
    const val FRAME_SAMPLES = 320 // 20 ms per frame at 16 kHz

    data class FrameAnalysis(
        val filteredPcm: ShortArray,
        val rms: Double,
        val snrDb: Double,
        val isSpeech: Boolean,
        val normalizedLevel: Float
    )

    data class AudioChunk(
        val index: Int,
        val startMs: Long,
        val endMs: Long,
        val pcmSamples: ShortArray,
        val totalFramesSeen: Int,
        val keptFrames: Int
    ) {
        val durationMs: Long get() = (pcmSamples.size * 1000L) / SAMPLE_RATE
        val noiseCutPct: Int
            get() = if (totalFramesSeen <= 0) 0
            else (((totalFramesSeen - keptFrames).coerceAtLeast(0) * 100.0) / totalFramesSeen).toInt().coerceIn(0, 99)

        fun toWavBytes(): ByteArray = encodePcm16ToWav(pcmSamples, SAMPLE_RATE, CHANNELS)
    }

    /**
     * 1st-order RC high-pass filter: y[n] = alpha * (y[n-1] + x[n] - x[n-1])
     * Default alpha = 0.967 corresponds to ~85 Hz cutoff at 16 kHz sample rate.
     */
    class HighPassFilter(private val alpha: Float = 0.967f) {
        private var prevX = 0f
        private var prevY = 0f

        fun process(input: ShortArray): ShortArray {
            val out = ShortArray(input.size)
            for (i in input.indices) {
                val x = input[i].toFloat()
                val y = alpha * (prevY + x - prevX)
                prevX = x
                prevY = y
                out[i] = y.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            return out
        }

        fun reset() {
            prevX = 0f
            prevY = 0f
        }
    }

    /**
     * Adaptive noise-floor RMS tracker with hysteresis and optional soft gate.
     */
    class AdaptiveNoiseGate(
        var enabled: Boolean = true,
        private val minSpeechRms: Double = 360.0,
        private val speechSnrDb: Double = 7.5
    ) {
        private val highPass = HighPassFilter()
        private var noiseFloorRms = 180.0
        private var speechHoldFrames = 0

        fun analyze(rawFrame: ShortArray): FrameAnalysis {
            val filtered = if (enabled) highPass.process(rawFrame) else rawFrame
            val rms = computeRms(filtered)
            val safeFloor = max(60.0, noiseFloorRms)
            val snrDb = 20.0 * log10(max(1.0, rms) / safeFloor)
            val detected = if (!enabled) {
                rms >= 120.0
            } else {
                rms >= minSpeechRms && snrDb >= speechSnrDb
            }

            if (detected) {
                speechHoldFrames = 8 // 160 ms hangover keeps word endings intact
                // Very slowly drift floor downward if room gets quieter during speech pauses
                if (rms < noiseFloorRms) {
                    noiseFloorRms = noiseFloorRms * 0.96 + rms * 0.04
                }
            } else {
                if (speechHoldFrames > 0) speechHoldFrames--
                // Adapt noise floor smoothly upward/downward on non-speech frames
                val alpha = if (rms < noiseFloorRms) 0.18 else 0.04
                noiseFloorRms = (noiseFloorRms * (1.0 - alpha) + rms * alpha).coerceIn(80.0, 2200.0)
            }

            val isSpeech = detected || speechHoldFrames > 0
            val level = ((rms - 80.0) / 3600.0).toFloat().coerceIn(0f, 1f)
            return FrameAnalysis(
                filteredPcm = filtered,
                rms = rms,
                snrDb = snrDb,
                isSpeech = isSpeech,
                normalizedLevel = level
            )
        }

        fun reset() {
            highPass.reset()
            noiseFloorRms = 180.0
            speechHoldFrames = 0
        }
    }

    /**
     * Dynamic chunker that handles arbitrary recording length by slicing speech into clean WAV chunks.
     * - Buffers a 350 ms pre-roll so the first syllable is preserved.
     * - Drops pure-noise gaps longer than 200 ms between phrases.
     * - Emits a chunk on a natural pause (~700 ms quiet after >= 1.8 s of speech) OR
     *   at [maxChunkSec] (with a 220 ms overlap tail carried into the next chunk).
     */
    class DynamicAudioChunker(
        noiseGateEnabled: Boolean = true,
        private val maxChunkSec: Int = 18,
        private val pauseFlushMs: Long = 700L,
        private val minSpeechForPauseFlushMs: Long = 1600L
    ) {
        private val gate = AdaptiveNoiseGate(enabled = noiseGateEnabled)
        private val frameDurationMs = (FRAME_SAMPLES * 1000L) / SAMPLE_RATE // 20 ms
        private val preRollMaxFrames = 18 // ~360 ms
        private val overlapKeepSamples = (SAMPLE_RATE * 220) / 1000 // 220 ms overlap on forced cut

        private val preRoll = ArrayDeque<ShortArray>()
        private val currentSamples = ArrayList<Short>(SAMPLE_RATE * 6)
        private var chunkIndex = 0
        private var totalTimelineMs = 0L
        private var chunkStartMs = 0L
        private var chunkTotalFrames = 0
        private var chunkKeptFrames = 0
        private var speechDurationMs = 0L
        private var trailingSilenceMs = 0L
        private var inChunk = false

        var totalFramesRecorded: Int = 0
            private set
        var totalFramesKept: Int = 0
            private set

        fun setNoiseGateEnabled(enabled: Boolean) {
            gate.enabled = enabled
        }

        fun pushFrame(rawFrame: ShortArray): Pair<FrameAnalysis, AudioChunk?> {
            val analysis = gate.analyze(rawFrame)
            totalTimelineMs += frameDurationMs
            totalFramesRecorded++

            var emitted: AudioChunk? = null
            if (analysis.isSpeech) {
                if (!inChunk) {
                    inChunk = true
                    chunkStartMs = (totalTimelineMs - frameDurationMs - preRoll.size * frameDurationMs).coerceAtLeast(0L)
                    chunkTotalFrames = preRoll.size
                    chunkKeptFrames = preRoll.size
                    for (pr in preRoll) {
                        appendSamples(currentSamples, pr)
                        totalFramesKept++
                    }
                    preRoll.clear()
                }
                appendSamples(currentSamples, analysis.filteredPcm)
                chunkTotalFrames++
                chunkKeptFrames++
                totalFramesKept++
                speechDurationMs += frameDurationMs
                trailingSilenceMs = 0L
            } else {
                if (inChunk) {
                    chunkTotalFrames++
                    trailingSilenceMs += frameDurationMs
                    // Keep short natural gaps (<= 220 ms) so words flow naturally; cut prolonged noise/silence
                    if (trailingSilenceMs <= 220L) {
                        appendSamples(currentSamples, analysis.filteredPcm)
                        chunkKeptFrames++
                        totalFramesKept++
                    }
                    // Natural pause boundary -> flush chunk cleanly
                    if (trailingSilenceMs >= pauseFlushMs && speechDurationMs >= minSpeechForPauseFlushMs) {
                        emitted = emitChunkUnsafe(carryOverlap = false)
                    }
                } else {
                    preRoll.addLast(analysis.filteredPcm)
                    while (preRoll.size > preRollMaxFrames) {
                        preRoll.removeFirst()
                    }
                }
            }

            // Force chunk cut at maxChunkSec to keep latency low & bounded for any recording length
            val maxSamples = maxChunkSec.coerceIn(6, 30) * SAMPLE_RATE
            if (emitted == null && inChunk && currentSamples.size >= maxSamples) {
                emitted = emitChunkUnsafe(carryOverlap = true)
            }
            return analysis to emitted
        }

        fun flushFinal(): AudioChunk? {
            if (!inChunk || currentSamples.size < SAMPLE_RATE / 4) { // < 250 ms ignored
                resetChunkState()
                return null
            }
            return emitChunkUnsafe(carryOverlap = false)
        }

        fun resetAll() {
            gate.reset()
            preRoll.clear()
            resetChunkState()
            chunkIndex = 0
            totalTimelineMs = 0L
            totalFramesRecorded = 0
            totalFramesKept = 0
        }

        private fun emitChunkUnsafe(carryOverlap: Boolean): AudioChunk {
            val arr = ShortArray(currentSamples.size) { currentSamples[it] }
            val endMs = totalTimelineMs
            val chunk = AudioChunk(
                index = chunkIndex++,
                startMs = chunkStartMs,
                endMs = max(endMs, chunkStartMs + (arr.size * 1000L) / SAMPLE_RATE),
                pcmSamples = arr,
                totalFramesSeen = max(chunkTotalFrames, chunkKeptFrames),
                keptFrames = chunkKeptFrames
            )
            if (carryOverlap && arr.size > overlapKeepSamples) {
                currentSamples.clear()
                val startIdx = arr.size - overlapKeepSamples
                for (i in startIdx until arr.size) currentSamples.add(arr[i])
                chunkStartMs = (endMs - 220L).coerceAtLeast(0L)
                chunkTotalFrames = overlapKeepSamples / FRAME_SAMPLES
                chunkKeptFrames = chunkTotalFrames
                speechDurationMs = 220L
                trailingSilenceMs = 0L
                inChunk = true
            } else {
                resetChunkState()
            }
            return chunk
        }

        private fun resetChunkState() {
            currentSamples.clear()
            chunkTotalFrames = 0
            chunkKeptFrames = 0
            speechDurationMs = 0L
            trailingSilenceMs = 0L
            inChunk = false
        }

        private fun appendSamples(target: ArrayList<Short>, src: ShortArray) {
            for (s in src) target.add(s)
        }

        val overallNoiseCutPct: Int
            get() = if (totalFramesRecorded <= 0) 0
            else (((totalFramesRecorded - totalFramesKept).coerceAtLeast(0) * 100.0) / totalFramesRecorded).toInt().coerceIn(0, 99)
    }

    fun computeRms(samples: ShortArray): Double {
        if (samples.isEmpty()) return 0.0
        var sumSq = 0.0
        for (s in samples) {
            val v = s.toDouble()
            sumSq += v * v
        }
        return sqrt(sumSq / samples.size)
    }

    /**
     * Wraps 16-bit mono PCM samples into a valid RIFF/WAVE byte array.
     */
    fun encodePcm16ToWav(
        samples: ShortArray,
        sampleRate: Int = SAMPLE_RATE,
        channels: Int = CHANNELS
    ): ByteArray {
        val dataBytes = samples.size * 2
        val byteRate = sampleRate * channels * 2
        val blockAlign = channels * 2
        val buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataBytes)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16) // PCM chunk size
        buf.putShort(1) // PCM format
        buf.putShort(channels.toShort())
        buf.putInt(sampleRate)
        buf.putInt(byteRate)
        buf.putShort(blockAlign.toShort())
        buf.putShort(16) // bits per sample
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataBytes)
        for (s in samples) buf.putShort(s)
        return buf.array()
    }

    /**
     * Downmixes/resamples interleaved 16-bit PCM to 16 kHz mono using linear interpolation.
     */
    fun resampleTo16kMono(
        srcSamples: ShortArray,
        srcSampleRate: Int,
        srcChannels: Int
    ): ShortArray {
        if (srcSamples.isEmpty() || srcSampleRate <= 0 || srcChannels <= 0) return ShortArray(0)
        val frameCount = srcSamples.size / srcChannels
        if (frameCount <= 0) return ShortArray(0)
        val mono = if (srcChannels == 1) {
            srcSamples
        } else {
            ShortArray(frameCount) { i ->
                var acc = 0
                for (ch in 0 until srcChannels) acc += srcSamples[i * srcChannels + ch]
                (acc / srcChannels).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
        if (srcSampleRate == SAMPLE_RATE) return mono
        val ratio = srcSampleRate.toDouble() / SAMPLE_RATE.toDouble()
        val outLen = max(1, (mono.size / ratio).toInt())
        return ShortArray(outLen) { i ->
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, mono.lastIndex)
            val idx1 = min(idx0 + 1, mono.lastIndex)
            val frac = srcPos - idx0
            val v = mono[idx0] * (1.0 - frac) + mono[idx1] * frac
            v.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    /**
     * Joins chunk transcripts strictly verbatim in order. Deduplicates only an exact 1-3 word
     * boundary overlap caused by forced chunk splitting — never paraphrases or drops spoken words.
     */
    fun joinVerbatimChunks(chunks: List<String>): String {
        val out = StringBuilder()
        var lastWords: List<String> = emptyList()
        for (raw in chunks) {
            val clean = raw.trim().replace(Regex("\\s+"), " ")
            if (clean.isEmpty()) continue
            val words = clean.split(" ")
            val dropCount = findExactBoundaryOverlap(lastWords, words)
            val remainder = if (dropCount > 0) words.drop(dropCount) else words
            if (remainder.isNotEmpty()) {
                if (out.isNotEmpty()) out.append(" ")
                out.append(remainder.joinToString(" "))
                lastWords = remainder.map { normalizeWord(it) }.takeLast(4)
            }
        }
        return out.toString()
    }

    private fun findExactBoundaryOverlap(prevTail: List<String>, nextHead: List<String>): Int {
        if (prevTail.isEmpty() || nextHead.isEmpty()) return 0
        val maxCheck = min(3, min(prevTail.size, nextHead.size))
        for (len in maxCheck downTo 1) {
            val tailSlice = prevTail.takeLast(len)
            val headSlice = nextHead.take(len).map { normalizeWord(it) }
            if (tailSlice.all { it.isNotEmpty() } && tailSlice == headSlice) {
                return len
            }
        }
        return 0
    }

    private fun normalizeWord(w: String): String =
        w.lowercase().replace(Regex("[^a-z0-9]"), "")

    /**
     * Converts raw little-endian 16-bit PCM ByteArray into ShortArray.
     */
    fun bytesToPcm16(bytes: ByteArray, length: Int = bytes.size): ShortArray {
        val count = length / 2
        val out = ShortArray(count)
        for (i in 0 until count) {
            val lo = bytes[i * 2].toInt() and 0xFF
            val hi = bytes[i * 2 + 1].toInt() shl 8
            out[i] = (lo or hi).toShort()
        }
        return out
    }

    /**
     * Writes an arbitrary PCM float peak list from a ShortArray chunk (for waveform preview).
     */
    fun computePreviewBars(samples: ShortArray, bars: Int = 24): List<Float> {
        if (samples.isEmpty() || bars <= 0) return List(bars.coerceAtLeast(1)) { 0.08f }
        val step = max(1, samples.size / bars)
        return List(bars) { idx ->
            val start = idx * step
            val end = min(samples.size, start + step)
            var peak = 0
            for (i in start until end) peak = max(peak, abs(samples[i].toInt()))
            (peak / 24000f).coerceIn(0.08f, 1f)
        }
    }

    fun isLikelyWav(bytes: ByteArray): Boolean =
        bytes.size > 44 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte()

    fun stripTrailingNoise(raw: ShortArray, thresholdRms: Double = 220.0): ShortArray {
        if (raw.size <= FRAME_SAMPLES * 2) return raw
        var end = raw.size
        while (end > FRAME_SAMPLES * 2) {
            val segStart = (end - FRAME_SAMPLES).coerceAtLeast(0)
            var sumSq = 0.0
            for (i in segStart until end) {
                val v = raw[i].toDouble()
                sumSq += v * v
            }
            if (sqrt(sumSq / (end - segStart)) > thresholdRms) break
            end = segStart
        }
        return if (end == raw.size) raw else raw.copyOf(end)
    }

    fun toMonoPcmStreamBytes(samples: ShortArray): ByteArray {
        val baos = ByteArrayOutputStream(samples.size * 2)
        for (s in samples) {
            baos.write(s.toInt() and 0xFF)
            baos.write((s.toInt() shr 8) and 0xFF)
        }
        return baos.toByteArray()
    }

    /**
     * Zero-latency, strictly conservative transcript cleanup that keeps the speaker's exact wording:
     * - Removes pure hesitation fillers ("um", "uh", "uhm", "er", "erm", "ah")
     * - Collapses accidental immediate word stutters ("the the" -> "the", "I I think" -> "I think")
     * - Normalizes spacing around punctuation and capitalizes sentence starts + standalone "i"
     * - Adds a final period when ending on a plain word with no punctuation
     * Never paraphrases, summarizes, or substitutes vocabulary.
     */
    fun cleanUpVerbatimText(raw: String): String {
        var s = raw.trim()
        if (s.isEmpty()) return ""

        // Remove standalone hesitation fillers (preserving surrounding punctuation cleanly)
        s = s.replace(Regex("""(?i)(^|[\s,;—-]+)(?:um+|uh+m*|er+m?|ah+|hmm+)([,;]?)(?=\s|$|[.!?])""")) { m ->
            val prefix = m.groupValues[1]
            if (prefix.isEmpty()) "" else " "
        }
        // Collapse accidental whitespace before punctuation and double spaces
        s = s.replace(Regex("""\s+([,.!?;:])"""), "$1")
        s = s.replace(Regex("""([,.!?;:])([^\s\d"'])"""), "$1 $2")
        s = s.replace(Regex("""\s+"""), " ").trim()

        // Collapse immediate exact word stutters ("the the", "is is", "i i")
        val tokens = s.split(" ").filter { it.isNotEmpty() }
        val deduped = ArrayList<String>(tokens.size)
        for (tok in tokens) {
            val prev = deduped.lastOrNull()
            val curNorm = normalizeWord(tok)
            val prevNorm = prev?.let { normalizeWord(it) }
            val isStutter = curNorm.isNotEmpty() && curNorm == prevNorm &&
                prev.none { it == '.' || it == '!' || it == '?' } &&
                curNorm.length <= 12
            if (isStutter) {
                // Prefer the token carrying trailing punctuation if present
                if (tok.any { it == ',' || it == '.' || it == '!' || it == '?' }) {
                    deduped[deduped.lastIndex] = tok
                }
            } else {
                deduped.add(tok)
            }
        }
        s = deduped.joinToString(" ").trim()
        if (s.isEmpty()) return ""

        // Capitalize standalone lowercase "i" / "i'm" / "i'll" / "i've" / "i'd"
        s = s.replace(Regex("""(?<=\s|^)i(?=(?:['’](?:m|ll|ve|d))?(?:\s|$|[,.!?;:]))"""), "I")

        // Capitalize first letter and letters following sentence-ending punctuation
        val chars = s.toCharArray()
        var capNext = true
        for (i in chars.indices) {
            val ch = chars[i]
            if (capNext && ch.isLetter()) {
                chars[i] = ch.uppercaseChar()
                capNext = false
            } else if (ch == '.' || ch == '!' || ch == '?') {
                capNext = true
            }
        }
        var out = String(chars)
            .replace(Regex("""\s+([,.!?;:])"""), "$1")
            .replace(Regex(""",\s*\."""), ".")
            .trim()
        if (out.isNotEmpty() && out.last().isLetterOrDigit()) {
            out += "."
        }
        return out
    }
}
