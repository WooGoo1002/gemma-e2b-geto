package com.example.engine

import java.util.Locale
import kotlin.math.ln
import kotlin.math.roundToLong

/**
 * Lightweight, zero-dependency BM25 chunk ranker and FP16-safe numeric sanitizer
 * for full-page web passage extraction on-device.
 */
class FastBM25(
    private val chunks: List<String>,
    private val k1: Double = 1.2,
    private val b: Double = 0.75
) {
    private val docTokens: List<List<String>> = chunks.map { tokenize(it) }
    private val docLengths: List<Double> = docTokens.map { it.size.toDouble() }
    private val avgDocLength: Double =
        if (docLengths.isNotEmpty()) docLengths.average().coerceAtLeast(1.0) else 1.0
    private val numDocs: Double = chunks.size.toDouble()
    private val docFrequencies: Map<String, Int> = buildMap {
        for (tokens in docTokens) {
            for (term in tokens.toSet()) {
                put(term, (get(term) ?: 0) + 1)
            }
        }
    }

    fun score(query: String): List<Pair<String, Double>> =
        scoreIndexed(query).map { (idx, s) -> chunks[idx] to s }

    fun scoreIndexed(query: String): List<Pair<Int, Double>> {
        if (chunks.isEmpty()) return emptyList()
        val qTerms = tokenize(query)
        if (qTerms.isEmpty()) return chunks.indices.map { it to 0.0 }

        return chunks.indices.map { i ->
            val tokens = docTokens[i]
            val docLen = docLengths[i]
            var total = 0.0
            if (tokens.isNotEmpty()) {
                val termCounts = tokens.groupingBy { it }.eachCount()
                for (term in qTerms) {
                    val tf = termCounts[term] ?: continue
                    val df = docFrequencies[term] ?: 0
                    val idf = ln(1.0 + (numDocs - df + 0.5) / (df + 0.5))
                    val numerator = tf * (k1 + 1.0)
                    val denominator = tf + k1 * (1.0 - b + b * (docLen / avgDocLength))
                    total += idf * (numerator / denominator)
                }
            }
            i to total
        }.sortedByDescending { it.second }
    }

    companion object {
        private val TOKEN_SPLIT_REGEX = Regex("[^a-zA-Z0-9_]+")
        private val SENTENCE_SPLIT_REGEX = Regex("(?<=[.!?])\\s+|\\n+")

        private val K_UNIT_REGEX = Regex(
            """\b(\d+(?:\.\d+)?)\s*[kK]\s*(mAh|mah|mW|W|nits?|MB|GB|TB|Hz|MHz|m|km|g)\b"""
        )
        private val COMMA_NUMBER_UNIT_REGEX = Regex(
            """\b(\d{1,3}(?:,\d{3})+)\s*(mAh|mah|nits?|GB|MB|TB|KB|Hz|MHz|GHz|W|mW|g|kg|mm|m|km|pixels?|px|hours?|hrs?|min|mins|usd)\b""",
            RegexOption.IGNORE_CASE
        )
        private val COMMA_PRICE_REGEX = Regex("""(\$)(\d{1,3}(?:,\d{3})+)(?!,\d|\d)""")

        fun tokenize(text: String): List<String> =
            text.lowercase(Locale.ROOT)
                .split(TOKEN_SPLIT_REGEX)
                .filter { it.length >= 2 || (it.length == 1 && it[0].isDigit()) }

        /**
         * Splits long extracted page text into overlapping windows (~150 tokens / ~600 chars
         * with ~30-token / ~120-char overlap), preferring sentence/paragraph boundaries.
         */
        fun chunkText(
            text: String,
            windowChars: Int = 600,
            overlapChars: Int = 120
        ): List<String> {
            val clean = text.replace(Regex("\\s+"), " ").trim()
            if (clean.isEmpty()) return emptyList()
            val safeWindow = windowChars.coerceAtLeast(160)
            val safeOverlap = overlapChars.coerceIn(0, safeWindow / 2)
            if (clean.length <= safeWindow) return listOf(clean)

            val units = SENTENCE_SPLIT_REGEX.split(clean)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (units.isEmpty()) return listOf(clean.take(safeWindow))

            // Expand any single oversized sentence into hard character spans so no chunk blows past window.
            val segments = mutableListOf<String>()
            for (u in units) {
                if (u.length <= safeWindow) {
                    segments.add(u)
                } else {
                    var start = 0
                    while (start < u.length) {
                        val end = (start + safeWindow).coerceAtMost(u.length)
                        val cut = if (end < u.length) {
                            u.lastIndexOf(' ', end).takeIf { it > start + safeWindow / 2 } ?: end
                        } else end
                        val slice = u.substring(start, cut).trim()
                        if (slice.isNotEmpty()) segments.add(slice)
                        if (cut >= u.length) break
                        start = cut
                    }
                }
            }

            val chunks = mutableListOf<String>()
            var idx = 0
            while (idx < segments.size) {
                val sb = StringBuilder()
                val chunkStartIdx = idx
                while (idx < segments.size) {
                    val seg = segments[idx]
                    val sepLen = if (sb.isEmpty()) 0 else 1
                    if (sb.isNotEmpty() && sb.length + sepLen + seg.length > safeWindow) {
                        break
                    }
                    if (sb.isNotEmpty()) sb.append(' ')
                    sb.append(seg)
                    idx++
                }
                val chunk = sb.toString().trim()
                if (chunk.isNotEmpty()) chunks.add(chunk)
                if (idx >= segments.size) break

                // Step backward to retain ~overlapChars of trailing context in the next chunk.
                if (safeOverlap > 0) {
                    var carryChars = 0
                    var nextIdx = idx
                    while (nextIdx > chunkStartIdx + 1 && carryChars < safeOverlap) {
                        nextIdx--
                        carryChars += segments[nextIdx].length + 1
                    }
                    idx = nextIdx.coerceAtLeast(chunkStartIdx + 1)
                }
            }
            return chunks
        }

        /**
         * Selects up to [maxChunks] highest-scoring BM25 chunks matching [query].
         * Preserves original document order among the selected chunks for readability.
         */
        fun selectTopChunks(
            text: String,
            query: String,
            maxChunks: Int = 4,
            windowChars: Int = 600,
            overlapChars: Int = 120
        ): List<String> {
            val chunks = chunkText(text, windowChars = windowChars, overlapChars = overlapChars)
            if (chunks.size <= maxChunks) return chunks
            val scored = FastBM25(chunks).scoreIndexed(query)
            val hasSignal = scored.any { it.second > 0.0 }
            val pickedIndices = if (hasSignal) {
                scored.filter { it.second > 0.0 }
                    .take(maxChunks)
                    .map { it.first }
                    .ifEmpty { scored.take(maxChunks).map { it.first } }
            } else {
                (0 until maxChunks.coerceAtMost(chunks.size)).toList()
            }
            return pickedIndices.sorted().map { chunks[it] }
        }

        /**
         * Expands abbreviated numeric units and strips thousands commas next to units/prices
         * so FP16/4-bit mobile inference sees clean full numbers (e.g., `5k mAh` -> `5000 mAh`).
         */
        fun sanitizeNumbersForFp16(text: String): String {
            var out = K_UNIT_REGEX.replace(text) { m ->
                val rawNum = m.groupValues[1].toDoubleOrNull()
                val unit = m.groupValues[2]
                if (rawNum == null) m.value else "${(rawNum * 1000.0).roundToLong()} $unit"
            }
            out = COMMA_NUMBER_UNIT_REGEX.replace(out) { m ->
                val fullNum = m.groupValues[1].replace(",", "")
                val unit = m.groupValues[2]
                "$fullNum $unit"
            }
            out = COMMA_PRICE_REGEX.replace(out) { m ->
                "${m.groupValues[1]}${m.groupValues[2].replace(",", "")}"
            }
            return out
        }
    }
}
