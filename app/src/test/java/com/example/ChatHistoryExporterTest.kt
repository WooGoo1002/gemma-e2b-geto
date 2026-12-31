package com.example

import com.example.data.local.AiChatMessageEntity
import com.example.data.local.AiChatSessionEntity
import com.example.data.local.CharacterCardEntity
import com.example.data.local.CharacterChatSessionEntity
import com.example.data.local.CharacterMessageEntity
import com.example.data.local.WebSourceCodec
import com.example.model.AlternativeSwipeCodec
import com.example.model.AttachmentCodec
import com.example.model.AttachmentKind
import com.example.model.ChatAttachment
import com.example.model.ChatExportFormat
import com.example.model.ChatHistoryExporter
import com.example.model.WebSourceRef
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChatHistoryExporterTest {

    private val sampleCard = CharacterCardEntity(
        id = "char-elena",
        name = "Elena Vance",
        description = "An investigator."
    )

    private val sampleCharSession = CharacterChatSessionEntity(
        id = "sess-1",
        characterId = "char-elena",
        title = "Harbor Clues",
        memoryNote = "Found the brass key in Locker 7.",
        createdAtMs = 1_767_225_600_000L // 2026-01-01T00:00:00Z
    )

    @Test
    fun characterChatJsonlFollowsStandardTavernSchemaAndSwipes() {
        val messages = listOf(
            CharacterMessageEntity(
                id = 1L,
                characterId = sampleCard.id,
                sessionId = sampleCharSession.id,
                role = "assistant",
                content = "First greeting.",
                createdAtMs = 1_767_225_660_000L,
                isPinned = true
            ),
            CharacterMessageEntity(
                id = 2L,
                characterId = sampleCard.id,
                sessionId = sampleCharSession.id,
                role = "user",
                content = "Check the locker.",
                createdAtMs = 1_767_225_720_000L
            ),
            CharacterMessageEntity(
                id = 3L,
                characterId = sampleCard.id,
                sessionId = sampleCharSession.id,
                role = "assistant",
                content = "Swipe B",
                createdAtMs = 1_767_225_780_000L,
                alternativesJson = AlternativeSwipeCodec.encodeAlternatives(listOf("Swipe A", "Swipe B")),
                activeAlternativeIndex = 1,
                thinkingText = "Stay grounded on the brass key.",
                backendMode = "CPU",
                decodeTps = 11.5
            ),
            CharacterMessageEntity(
                id = 4L,
                characterId = sampleCard.id,
                sessionId = sampleCharSession.id,
                role = "assistant",
                content = "Transient error",
                isError = true
            )
        )

        val jsonl = ChatHistoryExporter.encodeCharacterChat(
            character = sampleCard,
            session = sampleCharSession,
            messages = messages,
            userName = "Alex",
            format = ChatExportFormat.JSONL,
            exportedAtMs = 1_767_226_000_000L
        )
        val lines = jsonl.trim().lines()
        assertEquals(4, lines.size) // header + 3 non-error messages

        val header = JSONObject(lines[0])
        assertEquals("Alex", header.getString("user_name"))
        assertEquals("Elena Vance", header.getString("character_name"))
        assertEquals("2026-01-01T00:00:00Z", header.getString("create_date"))
        val metadata = header.getJSONObject("chat_metadata")
        assertEquals("Harbor Clues", metadata.getString("title"))
        assertEquals("Found the brass key in Locker 7.", metadata.getString("memory_note"))

        val greeting = JSONObject(lines[1])
        assertEquals("Elena Vance", greeting.getString("name"))
        assertFalse(greeting.getBoolean("is_user"))
        assertEquals("First greeting.", greeting.getString("mes"))
        assertTrue(greeting.getJSONObject("extra").getBoolean("pinned"))

        val userMsg = JSONObject(lines[2])
        assertEquals("Alex", userMsg.getString("name"))
        assertTrue(userMsg.getBoolean("is_user"))
        assertEquals("Check the locker.", userMsg.getString("mes"))

        val reply = JSONObject(lines[3])
        assertEquals("Swipe B", reply.getString("mes"))
        assertEquals(1, reply.getInt("swipe_id"))
        assertEquals(2, reply.getJSONArray("swipes").length())
        assertEquals("Stay grounded on the brass key.", reply.getJSONObject("extra").getString("reasoning"))
        assertEquals(11.5, reply.getJSONObject("extra").getDouble("decode_tps"), 0.001)
    }

    @Test
    fun characterChatPlainTextIncludesHeaderMemoryPinAndThinking() {
        val messages = listOf(
            CharacterMessageEntity(
                id = 1L,
                characterId = sampleCard.id,
                sessionId = sampleCharSession.id,
                role = "assistant",
                content = "*Sets the lantern down.* \"Ready?\"",
                createdAtMs = 1_767_225_660_000L,
                isPinned = true,
                thinkingText = "Keep it tense."
            ),
            CharacterMessageEntity(
                id = 2L,
                characterId = sampleCard.id,
                sessionId = sampleCharSession.id,
                role = "user",
                content = "Always.",
                createdAtMs = 1_767_225_720_000L
            )
        )

        val text = ChatHistoryExporter.encodeCharacterChat(
            character = sampleCard,
            session = sampleCharSession,
            messages = messages,
            userName = "Alex",
            format = ChatExportFormat.PLAIN_TEXT,
            exportedAtMs = 1_767_226_000_000L
        )

        assertTrue(text.contains("Harbor Clues"))
        assertTrue(text.contains("Character: Elena Vance"))
        assertTrue(text.contains("User: Alex"))
        assertTrue(text.contains("Memory Note: Found the brass key in Locker 7."))
        assertTrue(text.contains("Messages: 2"))
        assertTrue(text.contains("[Pinned]"))
        assertTrue(text.contains("[Thinking]\nKeep it tense.\n[/Thinking]"))
        assertTrue(text.contains("Alex:\nAlways."))
    }

    @Test
    fun aiChatExportsSourcesAndAttachmentMetadataInBothFormats() {
        val session = AiChatSessionEntity(
            id = "ai-1",
            title = "Android Storage Guide",
            createdAtMs = 1_767_225_600_000L
        )
        val attachment = ChatAttachment(
            id = "att-1",
            kind = AttachmentKind.DOCUMENT,
            displayName = "notes.md",
            mimeType = "text/markdown",
            localPath = "/tmp/notes.md",
            sizeBytes = 512L
        )
        val source = WebSourceRef(
            index = 1,
            title = "SAF Docs",
            url = "https://developer.android.com/training/data-storage",
            domain = "developer.android.com",
            snippet = "Storage Access Framework"
        )
        val messages = listOf(
            AiChatMessageEntity(
                id = 1L,
                sessionId = session.id,
                role = "user",
                content = "Summarize notes.md",
                createdAtMs = 1_767_225_660_000L,
                attachmentsJson = AttachmentCodec.encode(listOf(attachment))
            ),
            AiChatMessageEntity(
                id = 2L,
                sessionId = session.id,
                role = "assistant",
                content = "Use CreateDocument [1].",
                createdAtMs = 1_767_225_720_000L,
                sourcesJson = WebSourceCodec.encode(listOf(source))
            )
        )

        val jsonl = ChatHistoryExporter.encodeAiChat(session, messages, ChatExportFormat.JSONL, 1_767_226_000_000L)
        val lines = jsonl.trim().lines()
        assertEquals(3, lines.size)
        val userObj = JSONObject(lines[1])
        assertEquals("notes.md", userObj.getJSONObject("extra").getJSONArray("attachments").getJSONObject(0).getString("name"))
        val assistantObj = JSONObject(lines[2])
        assertEquals("https://developer.android.com/training/data-storage", assistantObj.getJSONObject("extra").getJSONArray("sources").getJSONObject(0).getString("url"))

        val txt = ChatHistoryExporter.encodeAiChat(session, messages, ChatExportFormat.PLAIN_TEXT, 1_767_226_000_000L)
        assertTrue(txt.contains("Android Storage Guide"))
        assertTrue(txt.contains("[Attachments: notes.md]"))
        assertTrue(txt.contains("Sources:\n  [1] SAF Docs - https://developer.android.com/training/data-storage"))
    }

    @Test
    fun formatExportFileNameSanitizesCharactersAndAppendsDateAndExtension() {
        val ts = 1_767_225_600_000L // 2026-01-01 UTC
        assertEquals(
            "elena_vance_harbor_clues_2026-01-01.jsonl",
            ChatHistoryExporter.formatExportFileName("Elena Vance!", "Harbor Clues?", ChatExportFormat.JSONL, ts)
        )
        assertEquals(
            "android_storage_guide_2026-01-01.txt",
            ChatHistoryExporter.formatExportFileName("Android Storage Guide", null, ChatExportFormat.PLAIN_TEXT, ts)
        )
    }
}
