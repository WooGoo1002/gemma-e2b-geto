package com.example.model

import com.example.data.local.AiChatMessageEntity
import com.example.data.local.AiChatSessionEntity
import com.example.data.local.CharacterCardEntity
import com.example.data.local.CharacterChatSessionEntity
import com.example.data.local.CharacterMessageEntity
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class ChatExportFormat(
    val extension: String,
    val mimeType: String,
    val label: String,
    val description: String
) {
    JSONL(
        extension = "jsonl",
        mimeType = "application/octet-stream",
        label = "Standard JSONL (.jsonl)",
        description = "SillyTavern / ChatterUI chat history format with swipes & metadata"
    ),
    PLAIN_TEXT(
        extension = "txt",
        mimeType = "text/plain",
        label = "Plain Text (.txt)",
        description = "Readable transcript with speaker labels & timestamps"
    )
}

/**
 * Encodes AI chat and Character roleplay chat sessions into:
 * - Standard JSONL (SillyTavern / TavernAI / ChatterUI compatible: header line + one JSON object per message)
 * - Clean human-readable plain text transcripts.
 */
object ChatHistoryExporter {

    private const val EXPORTED_FROM = "Agnite RT"
    private const val DIVIDER = "----------------------------------------"

    fun encodeCharacterChat(
        character: CharacterCardEntity,
        session: CharacterChatSessionEntity?,
        messages: List<CharacterMessageEntity>,
        userName: String,
        format: ChatExportFormat,
        exportedAtMs: Long = System.currentTimeMillis()
    ): String {
        val safeUser = userName.trim().ifEmpty { "User" }
        val safeChar = character.name.trim().ifEmpty { "Character" }
        val validMessages = messages.filter { !it.isError }
        return when (format) {
            ChatExportFormat.JSONL -> encodeCharacterChatJsonl(
                character = character,
                session = session,
                messages = validMessages,
                userName = safeUser,
                charName = safeChar,
                exportedAtMs = exportedAtMs
            )
            ChatExportFormat.PLAIN_TEXT -> encodeCharacterChatPlainText(
                session = session,
                messages = validMessages,
                userName = safeUser,
                charName = safeChar,
                exportedAtMs = exportedAtMs
            )
        }
    }

    fun encodeAiChat(
        session: AiChatSessionEntity?,
        messages: List<AiChatMessageEntity>,
        format: ChatExportFormat,
        exportedAtMs: Long = System.currentTimeMillis(),
        deepFetchDiagnostics: Map<Long, List<String>> = emptyMap()
    ): String {
        val validMessages = messages.filter { !it.isError }
        return when (format) {
            ChatExportFormat.JSONL -> encodeAiChatJsonl(
                session = session,
                messages = validMessages,
                exportedAtMs = exportedAtMs
            )
            ChatExportFormat.PLAIN_TEXT -> encodeAiChatPlainText(
                session = session,
                messages = validMessages,
                exportedAtMs = exportedAtMs,
                deepFetchDiagnostics = deepFetchDiagnostics
            )
        }
    }

    fun formatExportFileName(
        primaryName: String,
        sessionTitle: String?,
        format: ChatExportFormat,
        timestampMs: Long = System.currentTimeMillis()
    ): String {
        val primarySlug = slugify(primaryName).ifEmpty { "chat" }.take(28)
        val titleSlug = sessionTitle
            ?.takeIf { it.isNotBlank() && !it.equals(primaryName, ignoreCase = true) }
            ?.let { slugify(it) }
            ?.takeIf { it.isNotEmpty() }
            ?.take(24)
        val dateStamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(timestampMs))
        val base = if (titleSlug != null && titleSlug != primarySlug) {
            "${primarySlug}_${titleSlug}_$dateStamp"
        } else {
            "${primarySlug}_$dateStamp"
        }
        return "$base.${format.extension}"
    }

    private fun encodeCharacterChatJsonl(
        character: CharacterCardEntity,
        session: CharacterChatSessionEntity?,
        messages: List<CharacterMessageEntity>,
        userName: String,
        charName: String,
        exportedAtMs: Long
    ): String {
        val lines = ArrayList<String>(messages.size + 1)
        val metadata = JSONObject().apply {
            put("title", session?.title?.ifBlank { "Main Chat" } ?: "Main Chat")
            put("session_id", session?.id ?: "")
            put("character_id", character.id)
            session?.memoryNote?.trim()?.takeIf { it.isNotEmpty() }?.let { put("memory_note", it) }
            put("exported_from", EXPORTED_FROM)
            put("exported_at", formatIsoTimestamp(exportedAtMs))
            put("format_version", 1)
        }
        val header = JSONObject().apply {
            put("user_name", userName)
            put("character_name", charName)
            put("create_date", formatIsoTimestamp(session?.createdAtMs ?: exportedAtMs))
            put("chat_metadata", metadata)
        }
        lines.add(header.toString())

        for (msg in messages) {
            val isUser = msg.role == "user"
            val alts = msg.alternativesList
            val activeText = alts.getOrNull(msg.safeActiveIndex) ?: msg.content
            val obj = JSONObject().apply {
                put("name", if (isUser) userName else charName)
                put("is_user", isUser)
                put("is_system", false)
                put("send_date", formatIsoTimestamp(msg.createdAtMs))
                put("mes", activeText)
                if (!isUser && alts.size > 1) {
                    put("swipes", JSONArray().apply { alts.forEach { put(it) } })
                    put("swipe_id", msg.safeActiveIndex)
                }
                val extra = buildExtraObject(
                    isPinned = msg.isPinned,
                    thinkingText = msg.thinkingText,
                    backendMode = msg.backendMode,
                    decodeTps = msg.decodeTps,
                    attachments = msg.attachmentsList,
                    sources = emptyList()
                )
                if (extra.length() > 0) {
                    put("extra", extra)
                }
            }
            lines.add(obj.toString())
        }
        return lines.joinToString(separator = "\n", postfix = "\n")
    }

    private fun encodeAiChatJsonl(
        session: AiChatSessionEntity?,
        messages: List<AiChatMessageEntity>,
        exportedAtMs: Long
    ): String {
        val lines = ArrayList<String>(messages.size + 1)
        val metadata = JSONObject().apply {
            put("title", session?.title?.ifBlank { "New Chat" } ?: "New Chat")
            put("session_id", session?.id ?: "")
            put("exported_from", EXPORTED_FROM)
            put("exported_at", formatIsoTimestamp(exportedAtMs))
            put("format_version", 1)
        }
        val header = JSONObject().apply {
            put("user_name", "User")
            put("character_name", "Assistant")
            put("create_date", formatIsoTimestamp(session?.createdAtMs ?: exportedAtMs))
            put("chat_metadata", metadata)
        }
        lines.add(header.toString())

        for (msg in messages) {
            val isUser = msg.role == "user"
            val alts = msg.alternativesList
            val activeText = alts.getOrNull(msg.safeActiveIndex) ?: msg.content
            val obj = JSONObject().apply {
                put("name", if (isUser) "User" else "Assistant")
                put("is_user", isUser)
                put("is_system", false)
                put("send_date", formatIsoTimestamp(msg.createdAtMs))
                put("mes", activeText)
                if (!isUser && alts.size > 1) {
                    put("swipes", JSONArray().apply { alts.forEach { put(it) } })
                    put("swipe_id", msg.safeActiveIndex)
                }
                val extra = buildExtraObject(
                    isPinned = false,
                    thinkingText = msg.thinkingText,
                    backendMode = msg.backendMode,
                    decodeTps = msg.decodeTps,
                    attachments = msg.attachmentsList,
                    sources = msg.sourcesList
                )
                if (extra.length() > 0) {
                    put("extra", extra)
                }
            }
            lines.add(obj.toString())
        }
        return lines.joinToString(separator = "\n", postfix = "\n")
    }

    private fun encodeCharacterChatPlainText(
        session: CharacterChatSessionEntity?,
        messages: List<CharacterMessageEntity>,
        userName: String,
        charName: String,
        exportedAtMs: Long
    ): String {
        val sb = StringBuilder()
        sb.appendLine(session?.title?.ifBlank { "Main Chat" } ?: "Main Chat")
        sb.appendLine("Character: $charName")
        sb.appendLine("User: $userName")
        sb.appendLine("Exported: ${formatReadableDateTime(exportedAtMs)}")
        sb.appendLine("Messages: ${messages.size}")
        session?.memoryNote?.trim()?.takeIf { it.isNotEmpty() }?.let {
            sb.appendLine("Memory Note: $it")
        }
        sb.appendLine(DIVIDER)

        for (msg in messages) {
            val speaker = if (msg.role == "user") userName else charName
            val pinTag = if (msg.isPinned) " [Pinned]" else ""
            val text = msg.alternativesList.getOrNull(msg.safeActiveIndex) ?: msg.content
            sb.appendLine()
            sb.appendLine("[${formatReadableDateTime(msg.createdAtMs)}] $speaker$pinTag:")
            val attachments = msg.attachmentsList
            if (attachments.isNotEmpty()) {
                sb.appendLine("[Attachments: ${attachments.joinToString(", ") { it.displayName }}]")
            }
            msg.thinkingText?.trim()?.takeIf { it.isNotEmpty() }?.let { thinking ->
                sb.appendLine("[Thinking]")
                sb.appendLine(thinking)
                sb.appendLine("[/Thinking]")
            }
            sb.appendLine(text)
        }
        return sb.toString()
    }

    private fun encodeAiChatPlainText(
        session: AiChatSessionEntity?,
        messages: List<AiChatMessageEntity>,
        exportedAtMs: Long,
        deepFetchDiagnostics: Map<Long, List<String>> = emptyMap()
    ): String {
        val sb = StringBuilder()
        sb.appendLine(session?.title?.ifBlank { "New Chat" } ?: "New Chat")
        sb.appendLine("Exported: ${formatReadableDateTime(exportedAtMs)}")
        sb.appendLine("Messages: ${messages.size}")
        sb.appendLine(DIVIDER)

        for (msg in messages) {
            val speaker = if (msg.role == "user") "User" else "Assistant"
            val text = msg.alternativesList.getOrNull(msg.safeActiveIndex) ?: msg.content
            sb.appendLine()
            sb.appendLine("[${formatReadableDateTime(msg.createdAtMs)}] $speaker:")
            val attachments = msg.attachmentsList
            if (attachments.isNotEmpty()) {
                sb.appendLine("[Attachments: ${attachments.joinToString(", ") { it.displayName }}]")
            }
            msg.thinkingText?.trim()?.takeIf { it.isNotEmpty() }?.let { thinking ->
                sb.appendLine("[Thinking]")
                sb.appendLine(thinking)
                sb.appendLine("[/Thinking]")
            }
            sb.appendLine(text)
            val sources = msg.sourcesList
            if (sources.isNotEmpty()) {
                sb.appendLine("Sources:")
                for (src in sources) {
                    sb.appendLine("  [${src.index}] ${src.title} - ${src.url}")
                }
            }
            val diag = deepFetchDiagnostics[msg.id].orEmpty()
            if (diag.isNotEmpty()) {
                sb.appendLine("DeepFetch Diagnostics:")
                for (line in diag) {
                    sb.appendLine("  $line")
                }
            }
        }
        return sb.toString()
    }

    private fun buildExtraObject(
        isPinned: Boolean,
        thinkingText: String?,
        backendMode: String?,
        decodeTps: Double?,
        attachments: List<ChatAttachment>,
        sources: List<WebSourceRef>
    ): JSONObject = JSONObject().apply {
        if (isPinned) put("pinned", true)
        thinkingText?.trim()?.takeIf { it.isNotEmpty() }?.let { put("reasoning", it) }
        backendMode?.takeIf { it.isNotBlank() }?.let { put("backend", it) }
        decodeTps?.takeIf { it > 0.0 }?.let { put("decode_tps", it) }
        if (attachments.isNotEmpty()) {
            put("attachments", JSONArray().apply {
                attachments.forEach { att ->
                    put(JSONObject().apply {
                        put("type", att.kind.name.lowercase(Locale.US))
                        put("name", att.displayName)
                        put("mime_type", att.mimeType)
                    })
                }
            })
        }
        if (sources.isNotEmpty()) {
            put("sources", JSONArray().apply {
                sources.forEach { src ->
                    put(JSONObject().apply {
                        put("index", src.index)
                        put("title", src.title)
                        put("url", src.url)
                    })
                }
            })
        }
    }

    private fun slugify(raw: String): String =
        raw.trim()
            .lowercase(Locale.US)
            .replace("[^a-z0-9]+".toRegex(), "_")
            .trim('_')

    private fun formatIsoTimestamp(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(ms))

    private fun formatReadableDateTime(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))
}
