package com.example

import com.example.engine.KokoroNeuralTtsEngine
import com.example.engine.KokoroPackVariant
import com.example.engine.NeuralTtsModelManager
import com.example.model.CallVoicePreset
import com.example.model.CallVoiceSettings
import com.example.model.RawSystemVoiceInput
import com.example.model.SystemVoiceFormatter
import com.example.model.VoiceCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Locale

class VoiceCatalogAndNeuralPackTest {

    @Test
    fun curatedCharacterVoices_hasEightUniqueVoicesWithValidIds() {
        val curated = VoiceCatalog.CURATED_CHARACTER_VOICES
        assertEquals(8, curated.size)
        assertEquals(8, curated.map { it.id }.toSet().size)
        assertEquals(8, curated.map { it.displayName }.toSet().size)
        assertEquals(8, curated.map { it.featuredPresetId }.toSet().size)
        assertEquals(54, VoiceCatalog.ALL_NEURAL_VOICES.size)

        curated.forEach { v ->
            val multiSid = v.speakerIdFor(KokoroPackVariant.MULTI_LANG_V1_0)
            val enSid = v.speakerIdFor(KokoroPackVariant.EN_V0_19)
            assertTrue("multi-lang sid out of range for ${v.id}: $multiSid", multiSid in 0..53)
            assertTrue("en-v0_19 sid out of range for ${v.id}: $enSid", enSid in 0..10)
        }
    }

    @Test
    fun encodeAndParseNeuralVoiceId_roundTripsAndRejectsSystemNames() {
        val encoded = VoiceCatalog.encodeNeuralVoice(26)
        assertEquals("kokoro:26", encoded)
        assertTrue(VoiceCatalog.isNeuralVoiceId(encoded))
        assertEquals(26, VoiceCatalog.parseNeuralSid(encoded))

        assertFalse(VoiceCatalog.isNeuralVoiceId("en-us-x-sfg-local"))
        assertNull(VoiceCatalog.parseNeuralSid("en-us-x-sfg-local"))
        assertNull(VoiceCatalog.parseNeuralSid(null))
        assertNull(VoiceCatalog.parseNeuralSid("kokoro:not-a-number"))
    }

    @Test
    fun legacyPresetId_resolvesToAccurateKokoroSpeaker() {
        val nova = CallVoiceSettings(preset = CallVoicePreset.NOVA)
        val orion = CallVoiceSettings(preset = CallVoicePreset.ORION)
        assertEquals(3, VoiceCatalog.resolveNeuralSpeakerId(nova, KokoroPackVariant.MULTI_LANG_V1_0)) // af_heart
        assertEquals(0, VoiceCatalog.resolveNeuralSpeakerId(nova, KokoroPackVariant.EN_V0_19)) // af_heart
        assertEquals(26, VoiceCatalog.resolveNeuralSpeakerId(orion, KokoroPackVariant.MULTI_LANG_V1_0)) // bm_george
        assertEquals(9, VoiceCatalog.resolveNeuralSpeakerId(orion, KokoroPackVariant.EN_V0_19)) // bm_george
        assertEquals("Heart", VoiceCatalog.resolveNeuralDisplayName(nova, KokoroPackVariant.MULTI_LANG_V1_0))
        assertEquals("George", VoiceCatalog.resolveNeuralDisplayName(orion, KokoroPackVariant.MULTI_LANG_V1_0))
    }

    @Test
    fun systemVoiceFormatter_cleansCrypticIdsAndSortsOfflineFirst() {
        val raw = listOf(
            RawSystemVoiceInput("en-gb-x-gba-network", "en-GB", isNetworkRequired = true),
            RawSystemVoiceInput("en-us-x-tpd-local", "en-US", isNetworkRequired = false),
            RawSystemVoiceInput("en-us-x-iom-local", "en-US", isNetworkRequired = false),
            RawSystemVoiceInput("en-us-x-sfg-network", "en-US", isNetworkRequired = true),
            RawSystemVoiceInput("en-us-x-tpd-local", "en-US", isNetworkRequired = false) // duplicate
        )
        val cleaned = SystemVoiceFormatter.format(raw, Locale.US)
        assertEquals(4, cleaned.size)
        // Offline US voices first
        assertTrue(cleaned[0].isOffline)
        assertTrue(cleaned[1].isOffline)
        assertFalse(cleaned[2].isOffline)
        assertFalse(cleaned[3].isOffline)
        // Human-readable names with zero raw cryptic codes
        cleaned.forEach { cv ->
            assertFalse("Raw code leaked in ${cv.displayName}", cv.displayName.contains("tpd") || cv.displayName.contains("sfg") || cv.displayName.contains("gba"))
            assertTrue(cv.displayName.contains("Voice"))
        }
        assertTrue(cleaned[0].displayName.startsWith("English (US)"))
        assertEquals("English (US) (Offline)", cleaned[0].groupLabel)
        assertEquals("English (US) (Online)", cleaned[2].groupLabel)
        assertEquals("English (UK) (Online)", cleaned[3].groupLabel)
    }

    @Test
    fun archiveFormatDetection_prefersMagicBytes() {
        val bzipMagic = byteArrayOf('B'.code.toByte(), 'Z'.code.toByte(), 'h'.code.toByte(), '9'.code.toByte())
        val zipMagic = byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 0x03, 0x04)
        val gzipMagic = byteArrayOf(0x1F.toByte(), 0x8B.toByte(), 0x08, 0x00)
        assertEquals(
            NeuralTtsModelManager.Companion.ArchiveFormat.TAR_BZ2,
            NeuralTtsModelManager.detectArchiveFormat(bzipMagic, "mystery.bin")
        )
        assertEquals(
            NeuralTtsModelManager.Companion.ArchiveFormat.ZIP,
            NeuralTtsModelManager.detectArchiveFormat(zipMagic, "mystery.bin")
        )
        assertEquals(
            NeuralTtsModelManager.Companion.ArchiveFormat.TAR_GZ,
            NeuralTtsModelManager.detectArchiveFormat(gzipMagic, "mystery.bin")
        )
    }

    @Test(expected = SecurityException::class)
    fun resolveSafeExtractionTarget_rejectsPathTraversal() {
        val dir = Files.createTempDirectory("kokoro_test").toFile()
        try {
            NeuralTtsModelManager.resolveSafeExtractionTarget(dir, "../../etc/passwd")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun resolveSafeExtractionTarget_allowsNormalNestedEntry() {
        val dir = Files.createTempDirectory("kokoro_test").toFile()
        try {
            val target = NeuralTtsModelManager.resolveSafeExtractionTarget(
                dir,
                "kokoro-int8-multi-lang-v1_0/espeak-ng-data/en_dict"
            )
            assertNotNull(target)
            assertTrue(target!!.canonicalPath.startsWith(dir.canonicalPath + File.separator))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun pcmAndRmsHelpers_clampAndReflectEnergy() {
        val quiet = KokoroNeuralTtsEngine.computeNormalizedRms(FloatArray(256) { 0f })
        val loud = KokoroNeuralTtsEngine.computeNormalizedRms(FloatArray(256) { 0.4f })
        assertTrue(quiet in 0.07f..0.1f)
        assertTrue(loud > 0.7f)

        val pcm = KokoroNeuralTtsEngine.floatToPcm16(floatArrayOf(-2.0f, -1.0f, 0f, 1.0f, 2.5f))
        assertEquals((-32767).toShort(), pcm[0])
        assertEquals((-32767).toShort(), pcm[1])
        assertEquals(0.toShort(), pcm[2])
        assertEquals(32767.toShort(), pcm[3])
        assertEquals(32767.toShort(), pcm[4])

        val sliceQuiet = KokoroNeuralTtsEngine.computePcm16Rms(ShortArray(256) { 0 }, 0, 256)
        val sliceLoud = KokoroNeuralTtsEngine.computePcm16Rms(ShortArray(256) { 12000 }, 0, 256)
        assertTrue(sliceQuiet in 0.07f..0.1f)
        assertTrue(sliceLoud > 0.7f)
    }

    @Test
    fun containsCjk_skipsMandarinFstsForEnglishText() {
        assertFalse(KokoroNeuralTtsEngine.containsCjk("Hey there, ready to talk about your day?"))
        assertTrue(KokoroNeuralTtsEngine.containsCjk("你好，今天怎么样？"))
        assertTrue(KokoroNeuralTtsEngine.containsCjk("こんにちは"))
    }

    @Test
    fun streamingSentenceSplitter_capsLongNeuralClauseForFastTtfa() {
        val splitter = com.example.model.SpeechStreamUtils.StreamingSentenceSplitter(
            firstClauseMinWords = 3,
            maxClauseWords = 8
        )
        val emitted = splitter.pushDelta(
            "One two three four five six seven eight nine ten eleven twelve",
            skipActions = true
        )
        assertEquals(1, emitted.size)
        assertTrue(emitted[0].startsWith("One two three"))
        val tail = splitter.flush(skipActions = true)
        assertEquals(1, tail.size)
        assertTrue(tail[0].contains("twelve"))
    }

    @Test
    fun kittenNanoVoices_hasEightUniqueVoicesAndMapsLegacyPresets() {
        val kitten = VoiceCatalog.KITTEN_NANO_VOICES
        assertEquals(8, kitten.size)
        assertEquals(8, kitten.map { it.sidMultiLang }.toSet().size)
        assertEquals(8, kitten.map { it.displayName }.toSet().size)
        assertEquals(0..7, 0..kitten.maxOf { it.sidMultiLang })

        val nova = CallVoiceSettings(preset = CallVoicePreset.NOVA)
        val orion = CallVoiceSettings(preset = CallVoicePreset.ORION)
        assertEquals(1, VoiceCatalog.resolveNeuralSpeakerId(nova, KokoroPackVariant.KITTEN_NANO_V0_8)) // Bella
        assertEquals("Bella", VoiceCatalog.resolveNeuralDisplayName(nova, KokoroPackVariant.KITTEN_NANO_V0_8))
        assertEquals(2, VoiceCatalog.resolveNeuralSpeakerId(orion, KokoroPackVariant.KITTEN_NANO_V0_8)) // Bruno
        assertEquals("Bruno", VoiceCatalog.resolveNeuralDisplayName(orion, KokoroPackVariant.KITTEN_NANO_V0_8))
    }

    @Test
    fun sanitizeForSpeech_stripsCharacterPrefixAndParentheticalActions() {
        val line1 = com.example.model.SpeechStreamUtils.sanitizeForSpeech(
            "Luna: (leans in and smiles warmly) Hey, I'm so glad you called!",
            skipActions = true,
            characterName = "Luna"
        )
        assertEquals("Hey, I'm so glad you called!", line1)

        val line2 = com.example.model.SpeechStreamUtils.sanitizeForSpeech(
            "character: (sighs softly) What do you want to talk about?",
            skipActions = true
        )
        assertEquals("What do you want to talk about?", line2)

        val line3 = com.example.model.SpeechStreamUtils.sanitizeForSpeech(
            "(waves) Aria: Hey there! *grins*",
            skipActions = true,
            characterName = "Aria"
        )
        assertEquals("Hey there!", line3)

        // Streaming splitter must hold output while inside an unclosed "(" action block
        val splitter = com.example.model.SpeechStreamUtils.StreamingSentenceSplitter(firstClauseMinWords = 3)
        assertTrue(splitter.pushDelta("Sera: (smiles softly", skipActions = true, characterName = "Sera").isEmpty())
        val after = splitter.pushDelta(" and waves) Hey, good to hear you!", skipActions = true, characterName = "Sera")
        assertEquals(listOf("Hey, good to hear you!"), after)
    }

    @Test
    fun inspectInstalledPack_validatesKittenEspeakTables() {
        val dir = Files.createTempDirectory("kitten_pack_test").toFile()
        try {
            File(dir, "model.int8.onnx").writeBytes(ByteArray(1_200_000))
            File(dir, "voices.bin").writeBytes(ByteArray(200_000))
            File(dir, "tokens.txt").writeText("$ 0\n; 1\n: 2\n, 3\n. 4\n! 5\n? 6\na 43\nb 44\nc 45\nd 46\ne 47\nf 48\n")

            // Missing espeak-ng-data must fail validation so native C++ never crashes silently
            assertNull(NeuralTtsModelManager.inspectInstalledPack(dir))

            val espeakDir = File(dir, "espeak-ng-data").apply { mkdirs() }
            listOf("phontab", "phonindex", "phondata", "intonations", "en_dict").forEach {
                File(espeakDir, it).writeBytes(ByteArray(16))
            }
            // Still incomplete until lang/gmw/en-US exists
            assertNull(NeuralTtsModelManager.inspectInstalledPack(dir))

            val enUs = File(espeakDir, "lang/gmw/en-US")
            enUs.parentFile?.mkdirs()
            enUs.writeBytes(ByteArray(16))

            val pack = NeuralTtsModelManager.inspectInstalledPack(dir)
            assertNotNull(pack)
            assertEquals(KokoroPackVariant.KITTEN_NANO_V0_8, pack!!.variant)
            assertEquals(8, pack.estimatedVoiceCount)
            KokoroNeuralTtsEngine.validatePackBeforeNativeLoad(pack)
            assertEquals("Hello world", KokoroNeuralTtsEngine.sanitizeInputForNative("Hello\u0000  world\n"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
