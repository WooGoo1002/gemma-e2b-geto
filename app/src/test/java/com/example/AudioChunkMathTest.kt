package com.example

import com.example.engine.AudioChunkMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class AudioChunkMathTest {

    private fun sineFrame(freqHz: Double, amplitude: Int, frameSamples: Int = AudioChunkMath.FRAME_SAMPLES): ShortArray =
        ShortArray(frameSamples) { i ->
            (sin(2.0 * PI * freqHz * i / AudioChunkMath.SAMPLE_RATE) * amplitude)
                .toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }

    private fun dcFrame(level: Short): ShortArray =
        ShortArray(AudioChunkMath.FRAME_SAMPLES) { level }

    @Test
    fun highPassFilterAttenuatesLowFrequencyRumbleAndPreservesVoiceBand() {
        val hpf = AudioChunkMath.HighPassFilter()
        // Feed constant DC offset rumble (0 Hz) -> should settle near zero
        var dcOut = ShortArray(0)
        repeat(12) {
            dcOut = hpf.process(dcFrame(4000))
        }
        val dcRms = AudioChunkMath.computeRms(dcOut)
        assertTrue("Expected DC rumble attenuated (< 200 RMS), got $dcRms", dcRms < 200.0)

        hpf.reset()
        // Feed 650 Hz voice-band tone -> majority of energy should pass through
        var voiceOut = ShortArray(0)
        repeat(4) {
            voiceOut = hpf.process(sineFrame(650.0, 6000))
        }
        val voiceRms = AudioChunkMath.computeRms(voiceOut)
        assertTrue("Expected voice tone preserved (> 3000 RMS), got $voiceRms", voiceRms > 3000.0)
    }

    @Test
    fun dynamicChunkerDropsPureNoiseCapturesPreRollAndFlushesOnPause() {
        val chunker = AudioChunkMath.DynamicAudioChunker(
            noiseGateEnabled = true,
            maxChunkSec = 12,
            pauseFlushMs = 700L,
            minSpeechForPauseFlushMs = 1000L
        )
        val quietNoise = sineFrame(200.0, 70)
        val speech = sineFrame(550.0, 5200)

        // 1.5 seconds of quiet room noise (75 frames * 20 ms) -> dropped except 360ms pre-roll
        repeat(75) {
            val (_, emitted) = chunker.pushFrame(quietNoise)
            assertEquals(null, emitted)
        }

        // 1.4 seconds of speech (70 frames * 20 ms)
        repeat(70) {
            val (analysis, emitted) = chunker.pushFrame(speech)
            assertTrue(analysis.isSpeech)
            assertEquals(null, emitted)
        }

        // 1.0 second of silence (50 frames * 20 ms) -> triggers pause flush around 700ms + hangover
        var flushed: AudioChunkMath.AudioChunk? = null
        repeat(50) {
            val (_, emitted) = chunker.pushFrame(quietNoise)
            if (emitted != null) flushed = emitted
        }

        assertNotNull("Expected pause boundary to emit a chunk", flushed)
        val chunk = flushed!!
        assertEquals(0, chunk.index)
        assertTrue("Expected pre-roll + speech >= 1600ms, got ${chunk.durationMs}", chunk.durationMs >= 1600L)
        assertTrue("Expected > 20% noise cut across session, got ${chunker.overallNoiseCutPct}", chunker.overallNoiseCutPct >= 20)
        assertTrue(AudioChunkMath.isLikelyWav(chunk.toWavBytes()))
    }

    @Test
    fun dynamicChunkerForceSplitsLongContinuousSpeechAtMaxChunkSec() {
        val chunker = AudioChunkMath.DynamicAudioChunker(
            noiseGateEnabled = true,
            maxChunkSec = 6
        )
        val speech = sineFrame(600.0, 6000)
        val emitted = mutableListOf<AudioChunkMath.AudioChunk>()

        // 7.2 seconds continuous speech (360 frames * 20 ms)
        repeat(360) {
            val (_, chunk) = chunker.pushFrame(speech)
            if (chunk != null) emitted.add(chunk)
        }
        chunker.flushFinal()?.let { emitted.add(it) }

        assertEquals(2, emitted.size)
        assertEquals(0, emitted[0].index)
        assertEquals(1, emitted[1].index)
        assertTrue(emitted[0].durationMs >= 5800L)
        assertTrue("Expected second chunk to retain overlap + tail >= 1200ms", emitted[1].durationMs >= 1200L)
    }

    @Test
    fun encodePcm16ToWavProducesValidRiffHeader() {
        val pcm = sineFrame(440.0, 8000, frameSamples = 1600)
        val wav = AudioChunkMath.encodePcm16ToWav(pcm)
        assertEquals(44 + pcm.size * 2, wav.size)
        assertTrue(AudioChunkMath.isLikelyWav(wav))

        val bb = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals(36 + pcm.size * 2, bb.getInt(4))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals(1.toShort(), bb.getShort(20)) // PCM format
        assertEquals(1.toShort(), bb.getShort(22)) // Mono
        assertEquals(16_000, bb.getInt(24)) // Sample rate
        assertEquals(16.toShort(), bb.getShort(34)) // Bits per sample
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
        assertEquals(pcm.size * 2, bb.getInt(40))
    }

    @Test
    fun resampleTo16kMonoDownmixesStereoAndResamples48k() {
        // 48 kHz stereo for 100 ms = 4800 frames -> 9600 interleaved shorts
        val src = ShortArray(4800 * 2) { idx ->
            if (idx % 2 == 0) 4000.toShort() else 2000.toShort()
        }
        val out = AudioChunkMath.resampleTo16kMono(src, srcSampleRate = 48_000, srcChannels = 2)
        // 16 kHz * 0.1 s = 1600 samples
        assertEquals(1600, out.size)
        val avg = out.map { it.toInt() }.average()
        assertTrue("Expected mono average near 3000, got $avg", abs(avg - 3000.0) < 10.0)
    }

    @Test
    fun joinVerbatimChunksDedupsExactOverlapWithoutDroppingOrParaphrasing() {
        val merged = AudioChunkMath.joinVerbatimChunks(
            listOf(
                "Hello, let's test the chunk boundary right now.",
                "right now. And keep every single spoken word intact.",
                "Wait—don't paraphrase anything I say!"
            )
        )
        assertEquals(
            "Hello, let's test the chunk boundary right now. And keep every single spoken word intact. Wait—don't paraphrase anything I say!",
            merged
        )
    }

    @Test
    fun cleanUpVerbatimTextRemovesFillersAndStuttersWithoutParaphrasing() {
        val raw = "um, i i think the the mic is uh working really well today erm so let's keep my exact words"
        val cleaned = AudioChunkMath.cleanUpVerbatimText(raw)
        assertEquals(
            "I think the mic is working really well today so let's keep my exact words.",
            cleaned
        )
        assertEquals("", AudioChunkMath.cleanUpVerbatimText("   um uh erm   "))
    }
}
