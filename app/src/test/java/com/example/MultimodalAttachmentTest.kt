package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.data.local.SettingsStore
import com.example.model.AttachmentCodec
import com.example.model.AttachmentKind
import com.example.model.ChatAttachment
import com.example.model.ImageResolutionPreset
import com.example.model.TranscribeEngineMode
import com.example.model.TranscribeRecordMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MultimodalAttachmentTest {

    @Test
    fun attachmentCodecRoundTripsImageAudioAndDocument() {
        val items = listOf(
            ChatAttachment(
                id = "img_1",
                kind = AttachmentKind.IMAGE,
                displayName = "diagram.jpg",
                mimeType = "image/jpeg",
                localPath = "/data/user/0/com.example/files/attachments/img_1.jpg",
                sizeBytes = 42_500L,
                widthPx = 768,
                heightPx = 512,
                originalWidthPx = 4032,
                originalHeightPx = 2688
            ),
            ChatAttachment(
                id = "aud_1",
                kind = AttachmentKind.AUDIO,
                displayName = "voice_note.wav",
                mimeType = "audio/wav",
                localPath = "/data/user/0/com.example/files/attachments/aud_1.wav",
                sizeBytes = 128_000L,
                durationMs = 4000L
            ),
            ChatAttachment(
                id = "doc_1",
                kind = AttachmentKind.DOCUMENT,
                displayName = "notes.md",
                mimeType = "text/markdown",
                localPath = "/data/user/0/com.example/files/attachments/doc_1.txt",
                sizeBytes = 512L,
                extractedText = "# Architecture\nKeep local prefill fast."
            )
        )

        val encoded = AttachmentCodec.encode(items)
        val decoded = AttachmentCodec.decode(encoded)
        assertEquals(3, decoded.size)
        assertEquals(AttachmentKind.IMAGE, decoded[0].kind)
        assertEquals(768, decoded[0].widthPx)
        assertEquals(4032, decoded[0].originalWidthPx)
        assertEquals("4032×2688 → 768×512", decoded[0].compactMeta)

        assertEquals(AttachmentKind.AUDIO, decoded[1].kind)
        assertEquals(4000L, decoded[1].durationMs)
        assertTrue(decoded[1].compactMeta.startsWith("0:04"))

        assertEquals(AttachmentKind.DOCUMENT, decoded[2].kind)
        assertEquals("# Architecture\nKeep local prefill fast.", decoded[2].extractedText)
        assertEquals("1 image, 1 audio, 1 file", AttachmentCodec.compactSummaryTag(decoded))
    }

    @Test
    fun buildDocumentContextBlockFormatsAndBoundsLargeTexts() {
        val large = "word ".repeat(3000)
        val block = AttachmentCodec.buildDocumentContextBlock(
            attachments = listOf(
                ChatAttachment(
                    id = "d1",
                    kind = AttachmentKind.DOCUMENT,
                    displayName = "spec.txt",
                    mimeType = "text/plain",
                    localPath = "/tmp/spec.txt",
                    sizeBytes = large.length.toLong(),
                    extractedText = large
                ),
                ChatAttachment(
                    id = "i1",
                    kind = AttachmentKind.IMAGE,
                    displayName = "pic.jpg",
                    mimeType = "image/jpeg",
                    localPath = "/tmp/pic.jpg",
                    sizeBytes = 100L
                )
            ),
            maxTotalChars = 2500
        )
        assertTrue(block.contains("[Attached Document: spec.txt]"))
        assertTrue(block.contains("[…truncated for context budget]"))
        assertFalse(block.contains("pic.jpg"))
    }

    @Test
    fun imageResolutionPresetResolvesKnownAndFallbackEdges() {
        assertEquals(ImageResolutionPreset.FAST_512, ImageResolutionPreset.fromPx(512))
        assertEquals(ImageResolutionPreset.BALANCED_768, ImageResolutionPreset.fromPx(768))
        assertEquals(ImageResolutionPreset.SHARP_1024, ImageResolutionPreset.fromPx(1024))
        assertEquals(ImageResolutionPreset.BALANCED_768, ImageResolutionPreset.fromPx(999))
    }

    @Test
    fun settingsStorePersistsMultimodalAndTranscribePreferences() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = SettingsStore(ctx)

        store.saveImageMaxEdgePx(512)
        store.saveTranscribeEngineMode(TranscribeEngineMode.CHUNK_EXACT)
        store.saveTranscribeRecordMode(TranscribeRecordMode.PUSH_TO_TALK)
        store.saveTranscribeNoiseGateEnabled(false)
        store.saveTranscribeMaxChunkSec(25)
        store.saveListeningModelPath("/data/local/tmp/gemma4_audio.litertlm")

        assertEquals(512, store.loadImageMaxEdgePx())
        assertEquals(TranscribeEngineMode.CHUNK_EXACT, store.loadTranscribeEngineMode())
        assertEquals(TranscribeRecordMode.PUSH_TO_TALK, store.loadTranscribeRecordMode())
        assertFalse(store.loadTranscribeNoiseGateEnabled())
        assertEquals(25, store.loadTranscribeMaxChunkSec())
        assertEquals("/data/local/tmp/gemma4_audio.litertlm", store.loadListeningModelPath())

        store.saveListeningModelPath(null)
        assertNull(store.loadListeningModelPath())
    }
}
