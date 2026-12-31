package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.engine.LiteRtLmRunner
import com.example.util.StorageCleanupManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StorageCleanupManagerTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        cleanEverything()
    }

    @After
    fun tearDown() {
        cleanEverything()
    }

    private fun cleanEverything() {
        File(context.noBackupFilesDir, "litertlm_cache").deleteRecursively()
        File(context.cacheDir, "litertlm_cache").deleteRecursively()
        File(context.filesDir, "models").deleteRecursively()
        File(context.filesDir, "npu_sections").deleteRecursively()
        File(context.filesDir, "npu_dispatch").deleteRecursively()
        File(context.filesDir, "transcribe_chunks").deleteRecursively()
        File(context.filesDir, "neural_tts").deleteRecursively()
        File(context.filesDir, "attachments").deleteRecursively()
        context.filesDir.listFiles()?.filter { it.name.startsWith("npu_") }?.forEach { it.delete() }
    }

    private fun writeSizedFile(file: File, bytes: Int, timestamp: Long? = null): File {
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(bytes) { 0x42 })
        if (timestamp != null) {
            file.setLastModified(timestamp)
        }
        return file
    }

    @Test
    fun scanCountsAllBloatFoldersAndSafeCleanPreservesActiveModels() {
        val activeMain = writeSizedFile(File(context.filesDir, "models/gemma-4-E2B-it.litertlm"), 4096, 2000L)
        val duplicateMain = writeSizedFile(File(context.filesDir, "models/old-model.litertlm"), 2048, 1000L)
        val stalePart = writeSizedFile(File(context.filesDir, "models/failed-import.litertlm.part"), 8192)
        val activeAsr = writeSizedFile(File(context.filesDir, "models/asr_gemma-4n.litertlm"), 3072)

        // Two multi-GB-style compiled engine cache folders in noBackupFilesDir + legacy cacheDir
        writeSizedFile(File(context.noBackupFilesDir, "litertlm_cache/gpu_ir_float16/program.bin"), 10_000)
        writeSizedFile(File(context.noBackupFilesDir, "litertlm_cache/cpu_ynn_auto/weights.bin"), 12_000)
        writeSizedFile(File(context.cacheDir, "litertlm_cache/legacy/shader.bin"), 5_000)

        // NPU staged sections + dispatch + log
        writeSizedFile(File(context.filesDir, "npu_sections/Section4_mt6897.tflite"), 6_000)
        writeSizedFile(File(context.filesDir, "npu_dispatch/libLiteRtDispatch_MediaTek.so"), 1_500)
        writeSizedFile(File(context.filesDir, "npu_abi_probe.log"), 500)

        // Transcribe chunks, neural TTS pack vs tmp, attachments
        writeSizedFile(File(context.filesDir, "transcribe_chunks/chunk_01.wav"), 2_500)
        writeSizedFile(File(context.filesDir, "neural_tts/tmp/partial.tar"), 1_200)
        val voicePack = writeSizedFile(File(context.filesDir, "neural_tts/kokoro_v1/model.onnx"), 9_000)
        val attachment = writeSizedFile(File(context.filesDir, "attachments/pic.jpg"), 3_500)

        val before = StorageCleanupManager.scan(
            context = context,
            activeMainModelPath = activeMain.absolutePath,
            activeListeningModelPath = activeAsr.absolutePath
        )

        assertEquals(27_000L, before.engineCacheBytes)
        assertEquals(2, before.engineCacheFolderCount)
        assertEquals(8_000L, before.npuArtifactsBytes)
        assertEquals(3_072L, before.listeningModelsBytes)
        assertEquals(1, before.listeningModelCount)
        assertEquals(4_096L, before.mainModelBytes)
        assertEquals(1, before.mainModelCount)
        assertEquals(2048L + 8192L + 2_500L + 1_200L, before.orphanAndTempBytes)
        assertEquals(9_000L, before.neuralTtsBytes)
        assertEquals(3_500L, before.attachmentsAndAvatarsBytes)
        assertEquals(
            before.engineCacheBytes + before.npuArtifactsBytes + before.orphanAndTempBytes,
            before.reclaimableSafeBytes
        )

        val result = StorageCleanupManager.cleanHeavyCachesAndJunk(
            context = context,
            activeMainModelPath = activeMain.absolutePath,
            activeListeningModelPath = activeAsr.absolutePath
        )

        assertEquals(before.reclaimableSafeBytes, result.bytesFreed)
        assertEquals(0L, result.breakdown.engineCacheBytes)
        assertEquals(0L, result.breakdown.npuArtifactsBytes)
        assertEquals(0L, result.breakdown.orphanAndTempBytes)

        // Active chat model, ASR model, TTS voice pack, and attachments remain untouched
        assertTrue(activeMain.exists())
        assertTrue(activeAsr.exists())
        assertTrue(voicePack.exists())
        assertTrue(attachment.exists())
        assertFalse(duplicateMain.exists())
        assertFalse(stalePart.exists())
    }

    @Test
    fun findExistingImportedModelSkipsPartAndAsrModels() {
        val runner = LiteRtLmRunner(context)
        writeSizedFile(File(context.filesDir, "models/broken.litertlm.part"), 10_000, 3000L)
        writeSizedFile(File(context.filesDir, "models/asr_speech.litertlm"), 9_000, 2500L)

        // Should return null when only .part and asr_ exist
        assertNull(runner.findExistingImportedModel())

        val validMain = writeSizedFile(File(context.filesDir, "models/gemma-4-E2B-it.litertlm"), 4_096, 1000L)
        val found = runner.findExistingImportedModel()
        assertNotNull(found)
        assertEquals(validMain.absolutePath, found?.localPath)
    }

    @Test
    fun clearListeningAndClearAllModelsReclaimExpectedSpace() {
        val activeMain = writeSizedFile(File(context.filesDir, "models/gemma-4-E2B-it.litertlm"), 4_096)
        val asr1 = writeSizedFile(File(context.filesDir, "models/asr_one.litertlm"), 2_048)
        val asr2 = writeSizedFile(File(context.filesDir, "models/asr_two.litertlm"), 2_048)
        writeSizedFile(File(context.noBackupFilesDir, "litertlm_cache/gpu_ir/cache.bin"), 4_096)

        val asrCleared = StorageCleanupManager.clearListeningModels(context, activeMain.absolutePath)
        assertEquals(4_096L, asrCleared.bytesFreed)
        assertFalse(asr1.exists())
        assertFalse(asr2.exists())
        assertTrue(activeMain.exists())

        val allCleared = StorageCleanupManager.clearAllModels(context)
        assertEquals(8_192L, allCleared.bytesFreed)
        assertFalse(activeMain.exists())
        assertEquals(0L, allCleared.breakdown.mainModelBytes)
        assertEquals(0L, allCleared.breakdown.engineCacheBytes)
    }
}
