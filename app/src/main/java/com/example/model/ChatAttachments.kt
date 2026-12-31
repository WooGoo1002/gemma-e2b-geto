package com.example.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

enum class AttachmentKind {
    IMAGE,
    AUDIO,
    DOCUMENT
}

enum class ImageResolutionPreset(
    val label: String,
    val maxEdgePx: Int,
    val tagline: String
) {
    FAST_512("512px", 512, "Fastest prefill"),
    BALANCED_768("768px", 768, "Balanced detail & speed"),
    SHARP_1024("1024px", 1024, "Best OCR & charts");

    companion object {
        fun fromPx(px: Int): ImageResolutionPreset =
            entries.firstOrNull { it.maxEdgePx == px } ?: BALANCED_768
    }
}

enum class TranscribeEngineMode(val label: String, val subtitle: String) {
    LIVE_FAST(
        label = "Live Fast",
        subtitle = "Instant on-device captions as you talk"
    ),
    CHUNK_EXACT(
        label = "Chunk Exact",
        subtitle = "Noise-cut WAV chunks + Gemma 4 verbatim decode"
    )
}

enum class TranscribeRecordMode(val label: String) {
    TOGGLE("Record"),
    PUSH_TO_TALK("Push to Talk")
}

data class ChatAttachment(
    val id: String,
    val kind: AttachmentKind,
    val displayName: String,
    val mimeType: String,
    val localPath: String,
    val sizeBytes: Long,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    val originalWidthPx: Int? = null,
    val originalHeightPx: Int? = null,
    val durationMs: Long? = null,
    val extractedText: String? = null
) {
    val compactMeta: String
        get() = when (kind) {
            AttachmentKind.IMAGE -> {
                val orig = if (originalWidthPx != null && originalHeightPx != null &&
                    (originalWidthPx != widthPx || originalHeightPx != heightPx)
                ) {
                    "${originalWidthPx}×${originalHeightPx} → "
                } else ""
                val dim = if (widthPx != null && heightPx != null) "${widthPx}×${heightPx}" else formatSize(sizeBytes)
                "$orig$dim"
            }
            AttachmentKind.AUDIO -> {
                val dur = durationMs?.takeIf { it > 0L }?.let { formatDuration(it) }
                if (dur != null) "$dur • ${formatSize(sizeBytes)}" else formatSize(sizeBytes)
            }
            AttachmentKind.DOCUMENT -> {
                val chars = extractedText?.length ?: 0
                if (chars > 0) "${chars / 4} tok • ${formatSize(sizeBytes)}" else formatSize(sizeBytes)
            }
        }

    companion object {
        fun formatSize(bytes: Long): String = when {
            bytes < 1024L -> "${bytes} B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
            else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        }

        fun formatDuration(ms: Long): String {
            val totalSec = (ms / 1000L).coerceAtLeast(0L)
            val m = totalSec / 60L
            val s = totalSec % 60L
            return String.format(Locale.US, "%d:%02d", m, s)
        }
    }
}

object AttachmentCodec {
    fun encode(items: List<ChatAttachment>): String {
        if (items.isEmpty()) return "[]"
        val arr = JSONArray()
        for (a in items) {
            arr.put(
                JSONObject().apply {
                    put("id", a.id)
                    put("kind", a.kind.name)
                    put("displayName", a.displayName)
                    put("mimeType", a.mimeType)
                    put("localPath", a.localPath)
                    put("sizeBytes", a.sizeBytes)
                    if (a.widthPx != null) put("widthPx", a.widthPx)
                    if (a.heightPx != null) put("heightPx", a.heightPx)
                    if (a.originalWidthPx != null) put("originalWidthPx", a.originalWidthPx)
                    if (a.originalHeightPx != null) put("originalHeightPx", a.originalHeightPx)
                    if (a.durationMs != null) put("durationMs", a.durationMs)
                    if (!a.extractedText.isNullOrEmpty()) {
                        // Store trimmed preview inside DB row so message queries stay fast
                        put("extractedText", a.extractedText.take(16_000))
                    }
                }
            )
        }
        return arr.toString()
    }

    fun decode(json: String?): List<ChatAttachment> {
        if (json.isNullOrBlank() || json == "[]") return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val kind = runCatching {
                        AttachmentKind.valueOf(o.optString("kind", ""))
                    }.getOrNull() ?: continue
                    val path = o.optString("localPath", "")
                    if (path.isBlank()) continue
                    add(
                        ChatAttachment(
                            id = o.optString("id", "att_$i"),
                            kind = kind,
                            displayName = o.optString("displayName", kind.name.lowercase()),
                            mimeType = o.optString("mimeType", "application/octet-stream"),
                            localPath = path,
                            sizeBytes = o.optLong("sizeBytes", 0L),
                            widthPx = if (o.has("widthPx")) o.optInt("widthPx") else null,
                            heightPx = if (o.has("heightPx")) o.optInt("heightPx") else null,
                            originalWidthPx = if (o.has("originalWidthPx")) o.optInt("originalWidthPx") else null,
                            originalHeightPx = if (o.has("originalHeightPx")) o.optInt("originalHeightPx") else null,
                            durationMs = if (o.has("durationMs")) o.optLong("durationMs") else null,
                            extractedText = if (o.has("extractedText")) o.optString("extractedText") else null
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Composes a compact, cleanly delimited document context block for LLM prompt injection.
     */
    fun buildDocumentContextBlock(attachments: List<ChatAttachment>, maxTotalChars: Int = 12_000): String {
        val docs = attachments.filter { it.kind == AttachmentKind.DOCUMENT && !it.extractedText.isNullOrBlank() }
        if (docs.isEmpty()) return ""
        val perDocCap = (maxTotalChars / docs.size).coerceAtLeast(1200)
        return buildString {
            for (doc in docs) {
                val raw = doc.extractedText.orEmpty().trim()
                val clipped = if (raw.length > perDocCap) {
                    raw.take(perDocCap) + "\n[…truncated for context budget]"
                } else raw
                append("[Attached Document: ")
                append(doc.displayName)
                append("]\n")
                append(clipped)
                append("\n\n")
            }
        }.trim()
    }

    fun compactSummaryTag(attachments: List<ChatAttachment>): String {
        if (attachments.isEmpty()) return ""
        val imgs = attachments.count { it.kind == AttachmentKind.IMAGE }
        val auds = attachments.count { it.kind == AttachmentKind.AUDIO }
        val docs = attachments.count { it.kind == AttachmentKind.DOCUMENT }
        return buildList {
            if (imgs > 0) add(if (imgs == 1) "1 image" else "$imgs images")
            if (auds > 0) add(if (auds == 1) "1 audio" else "$auds audio clips")
            if (docs > 0) add(if (docs == 1) "1 file" else "$docs files")
        }.joinToString(", ")
    }

    /**
     * Estimates prefill token cost for attached media so context tracking & shift stay accurate.
     */
    fun estimateTokenCost(attachments: List<ChatAttachment>): Int =
        attachments.sumOf { a ->
            when (a.kind) {
                AttachmentKind.IMAGE -> {
                    val maxEdge = maxOf(a.widthPx ?: 768, a.heightPx ?: 768)
                    when {
                        maxEdge <= 512 -> 180
                        maxEdge <= 768 -> 256
                        else -> 360
                    }
                }
                AttachmentKind.AUDIO -> {
                    val sec = ((a.durationMs ?: 4_000L) / 1000L).coerceIn(1L, 120L).toInt()
                    sec * 25
                }
                AttachmentKind.DOCUMENT -> ((a.extractedText?.length ?: 0) / 4).coerceAtLeast(16)
            }
        }
}
