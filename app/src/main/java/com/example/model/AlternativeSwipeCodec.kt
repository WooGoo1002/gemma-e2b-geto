package com.example.model

import org.json.JSONArray
import org.json.JSONObject

data class SwipeMetric(
    val backendMode: String? = null,
    val decodeTps: Double? = null,
    val prefillTps: Double? = null,
    val ttftMs: Long? = null,
    val tokenCount: Int? = null
)

/**
 * Safe JSON codec for storing alternative character responses ("swipes") and per-swipe metrics.
 * Also supports simple word/char token estimation for live context budget monitoring.
 */
object AlternativeSwipeCodec {

    fun decodeAlternatives(json: String, fallbackContent: String): List<String> {
        val parsed = runCatching {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    add(arr.optString(i, ""))
                }
            }
        }.getOrDefault(emptyList())
        return if (parsed.isEmpty()) listOf(fallbackContent) else parsed
    }

    fun encodeAlternatives(items: List<String>): String {
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        return arr.toString()
    }

    fun decodeMetrics(json: String): List<SwipeMetric> = runCatching {
        val arr = JSONArray(json)
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: JSONObject()
                add(
                    SwipeMetric(
                        backendMode = obj.optString("backend").takeIf { it.isNotEmpty() },
                        decodeTps = if (obj.has("decodeTps") && !obj.isNull("decodeTps")) obj.optDouble("decodeTps") else null,
                        prefillTps = if (obj.has("prefillTps") && !obj.isNull("prefillTps")) obj.optDouble("prefillTps") else null,
                        ttftMs = if (obj.has("ttftMs") && !obj.isNull("ttftMs")) obj.optLong("ttftMs") else null,
                        tokenCount = if (obj.has("tokenCount") && !obj.isNull("tokenCount")) obj.optInt("tokenCount") else null
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    fun encodeMetrics(items: List<SwipeMetric>): String {
        val arr = JSONArray()
        items.forEach { m ->
            val obj = JSONObject()
            m.backendMode?.let { obj.put("backend", it) }
            m.decodeTps?.let { obj.put("decodeTps", it) }
            m.prefillTps?.let { obj.put("prefillTps", it) }
            m.ttftMs?.let { obj.put("ttftMs", it) }
            m.tokenCount?.let { obj.put("tokenCount", it) }
            arr.put(obj)
        }
        return arr.toString()
    }

    /**
     * Parses Tavern V2/V3 alternate greetings JSON array.
     */
    fun decodeAlternateGreetings(json: String): List<String> = runCatching {
        val arr = JSONArray(json)
        buildList {
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotEmpty()) add(s)
            }
        }
    }.getOrDefault(emptyList())

    /**
     * Lightweight token estimate (~4 chars/token or ~1.3x words) aligned with LiteRT-LM runner.
     */
    fun estimateTokens(text: String): Int {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return 0
        val byChars = (trimmed.length + 3) / 4
        val byWords = (trimmed.split(Regex("\\s+")).size * 4 + 2) / 3
        return maxOf(byChars, byWords, 1)
    }

    /**
     * Builds a short readable thread title from the first user message.
     */
    fun buildSessionTitle(firstUserMessage: String): String {
        val clean = firstUserMessage.trim().replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return "New Chat"
        return if (clean.length <= 36) clean else clean.take(35).trimEnd() + "…"
    }
}
