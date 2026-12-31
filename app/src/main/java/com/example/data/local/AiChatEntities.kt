package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.model.AlternativeSwipeCodec
import com.example.model.SwipeMetric
import com.example.model.WebSourceRef
import org.json.JSONArray
import org.json.JSONObject

@Entity(tableName = "ai_chat_sessions")
data class AiChatSessionEntity(
    @PrimaryKey val id: String,
    val title: String = "New Chat",
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "ai_chat_messages",
    foreignKeys = [
        ForeignKey(
            entity = AiChatSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["sessionId"])]
)
data class AiChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sessionId: String,
    val role: String, // "user" or "assistant"
    val content: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val backendMode: String? = null,
    val decodeTps: Double? = null,
    val prefillTps: Double? = null,
    val ttftMs: Long? = null,
    val tokenCount: Int? = null,
    val isError: Boolean = false,
    val alternativesJson: String = "[]",
    val activeAlternativeIndex: Int = 0,
    val alternativesMetaJson: String = "[]",
    val sourcesJson: String = "[]",
    val thinkingText: String? = null,
    val attachmentsJson: String = "[]"
) {
    val alternativesList: List<String>
        get() = AlternativeSwipeCodec.decodeAlternatives(alternativesJson, content)

    val safeActiveIndex: Int
        get() = activeAlternativeIndex.coerceIn(0, (alternativesList.size - 1).coerceAtLeast(0))

    val alternativesMetrics: List<SwipeMetric>
        get() = AlternativeSwipeCodec.decodeMetrics(alternativesMetaJson)

    val sourcesList: List<WebSourceRef>
        get() = WebSourceCodec.decode(sourcesJson)

    val attachmentsList: List<com.example.model.ChatAttachment>
        get() = com.example.model.AttachmentCodec.decode(attachmentsJson)
}

data class AiChatSessionSummary(
    val session: AiChatSessionEntity,
    val messageCount: Int,
    val lastPreview: String,
    val lastRole: String?,
    val hasWebSources: Boolean = false
)

object WebSourceCodec {
    fun encode(sources: List<WebSourceRef>): String {
        if (sources.isEmpty()) return "[]"
        val arr = JSONArray()
        for (src in sources) {
            arr.put(
                JSONObject().apply {
                    put("index", src.index)
                    put("title", src.title)
                    put("url", src.url)
                    put("domain", src.domain)
                    put("snippet", src.snippet)
                }
            )
        }
        return arr.toString()
    }

    fun decode(json: String): List<WebSourceRef> {
        if (json.isBlank() || json == "[]") return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val url = o.optString("url", "").trim()
                    if (!url.startsWith("http://") && !url.startsWith("https://")) continue
                    add(
                        WebSourceRef(
                            index = o.optInt("index", i + 1),
                            title = o.optString("title", "Source ${i + 1}").trim(),
                            url = url,
                            domain = o.optString("domain", "").trim(),
                            snippet = o.optString("snippet", "").trim()
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun autoTitleFromPrompt(prompt: String): String {
        val cleaned = prompt.replace(Regex("\\s+"), " ").trim()
        if (cleaned.isEmpty()) return "New Chat"
        val words = cleaned.split(" ")
        val candidate = words.take(7).joinToString(" ")
        return if (candidate.length > 44) {
            candidate.take(43).trimEnd() + "…"
        } else if (words.size > 7) {
            "$candidate…"
        } else {
            candidate
        }
    }
}
