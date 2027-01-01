package com.example.model

import com.example.data.local.CharacterCardEntity

/**
 * 8 distinct tuned voice presets for Character Call Mode.
 * Mapped onto the device's on-device Android TTS engine (voice selection + pitch + speech rate)
 * so voice playback starts with near-zero latency and works completely offline.
 */
enum class CallVoicePreset(
    val id: String,
    val label: String,
    val vibe: String,
    val pitch: Float,
    val rate: Float,
    val preferFemale: Boolean
) {
    NOVA("nova", "Nova", "Warm & bright", 1.08f, 1.03f, true),
    ATLAS("atlas", "Atlas", "Calm & grounded", 0.86f, 0.96f, false),
    ARIA("aria", "Aria", "Crisp & lively", 1.16f, 1.10f, true),
    ORION("orion", "Orion", "Deep & resonant", 0.76f, 0.92f, false),
    LYRA("lyra", "Lyra", "Soft & expressive", 1.02f, 0.94f, true),
    KAEL("kael", "Kael", "Sharp & quick", 0.95f, 1.12f, false),
    SORA("sora", "Sora", "Gentle & airy", 1.22f, 0.97f, true),
    VEX("vex", "Vex", "Dry & playful", 0.90f, 1.06f, false);

    companion object {
        fun fromId(id: String?): CallVoicePreset? =
            if (id.isNullOrBlank()) null else entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

data class InstalledVoiceOption(
    val name: String,
    val label: String,
    val localeTag: String,
    val isFemaleHint: Boolean,
    val isNetwork: Boolean
)

data class CallVoiceSettings(
    val preset: CallVoicePreset? = null,
    val pitch: Float = 1.0f,
    val rate: Float = 1.0f,
    val voiceName: String? = null,
    val skipActions: Boolean = true,
    val isStandardTts: Boolean = false
) {
    val safePitch: Float get() = pitch.coerceIn(0.6f, 1.5f)
    val safeRate: Float get() = rate.coerceIn(0.7f, 1.45f)

    val summaryLabel: String
        get() = when {
            isStandardTts -> "Standard TTS • ${"%.2f".format(safeRate)}x"
            preset != null -> "${preset.label} • ${"%.2f".format(safePitch)}p / ${"%.2f".format(safeRate)}x"
            else -> "Custom • ${"%.2f".format(safePitch)}p / ${"%.2f".format(safeRate)}x"
        }

    companion object {
        fun standardTempDefault(
            pitch: Float = 1.0f,
            rate: Float = 1.0f,
            voiceName: String? = null
        ) = CallVoiceSettings(
            preset = null,
            pitch = pitch.coerceIn(0.6f, 1.5f),
            rate = rate.coerceIn(0.7f, 1.45f),
            voiceName = voiceName,
            skipActions = true,
            isStandardTts = true
        )

        fun forCharacter(card: CharacterCardEntity?): CallVoiceSettings {
            val preset = CallVoicePreset.fromId(card?.voicePresetId) ?: CallVoicePreset.NOVA
            val pitch = (card?.voicePitchOverride ?: preset.pitch).coerceIn(0.6f, 1.5f)
            val rate = (card?.voiceRateOverride ?: preset.rate).coerceIn(0.7f, 1.45f)
            return CallVoiceSettings(
                preset = preset,
                pitch = pitch,
                rate = rate,
                voiceName = card?.voiceNameOverride?.takeIf { it.isNotBlank() },
                skipActions = card?.callSkipActions ?: true,
                isStandardTts = false
            )
        }
    }
}

/**
 * Dynamic output-token capping & spoken-style system prompting for low-latency Call Mode.
 * Character calls get expressive room (96 / 192 / 320 tok); temporary AI Chat calls stay
 * focused for factual answers (72 / 160 / 256 tok).
 */
object CallTurnBudget {

    fun computeDynamicCap(userPrompt: String, isCharacterMode: Boolean): Int {
        val clean = userPrompt.trim().lowercase()
        val words = clean.split(Regex("\\s+")).count { it.isNotEmpty() }

        val asksForDetail = DETAIL_KEYWORDS.any { clean.contains(it) } || words >= 28
        val isQuickTurn = words <= 6 && !asksForDetail &&
            QUICK_GREETING_HINTS.any { clean == it || clean.startsWith("$it ") || clean.endsWith(" $it") }

        return if (isCharacterMode) {
            when {
                asksForDetail -> 320
                isQuickTurn || words <= 5 -> 96
                else -> 192
            }
        } else {
            when {
                asksForDetail -> 256
                isQuickTurn || words <= 5 -> 72
                else -> 160
            }
        }
    }

    fun buildCallSystemAppendix(
        isCharacterMode: Boolean,
        maxTokens: Int,
        characterName: String? = null,
        includeTurnLengthHint: Boolean = true
    ): String {
        val lengthPhrase = if (includeTurnLengthHint) " (${sentenceTargetFor(maxTokens)})" else ""
        return if (isCharacterMode) {
            val who = characterName?.takeIf { it.isNotBlank() } ?: "your character"
            "[LIVE VOICE CALL MODE]\n" +
                "You are speaking live on a phone call as $who. Reply in natural spoken dialogue only$lengthPhrase. " +
                "No markdown, no lists, no emojis, no URLs, and NO *stage directions* or (actions). Jump straight into talking."
        } else {
            "[LIVE VOICE CALL MODE]\n" +
                "You are on a live voice call. Respond naturally as spoken audio$lengthPhrase. " +
                "No markdown, no bullet lists, no code blocks, no emojis, and no URLs. Lead immediately with the direct answer."
        }
    }

    fun buildCallTurnPaceHint(maxTokens: Int): String =
        "[Spoken length: ${sentenceTargetFor(maxTokens)}.]"

    private fun sentenceTargetFor(maxTokens: Int): String = when {
        maxTokens <= 72 -> "1 short spoken sentence"
        maxTokens <= 128 -> "1-2 natural spoken sentences"
        maxTokens <= 224 -> "2-4 expressive spoken sentences"
        else -> "3-5 flowing spoken sentences"
    }

    private val DETAIL_KEYWORDS = listOf(
        "explain", "why", "how does", "how do", "story", "summarize", "summary",
        "compare", "difference", "describe", "tell me about", "walk me through",
        "detail", "history of", "list", "steps"
    )

    private val QUICK_GREETING_HINTS = listOf(
        "hi", "hey", "hello", "yo", "sup", "thanks", "thank you", "okay", "ok",
        "yeah", "yep", "nope", "no", "yes", "sure", "cool", "nice", "good", "bye",
        "goodnight", "morning", "what's up", "whats up"
    )
}

/**
 * Streaming TTS helpers implementing the fast pipelined voice loop:
 * - Cleans markdown / citations / optional *roleplay actions* before sending to TTS.
 * - Splits streamed LLM tokens into speakable clauses/sentences immediately.
 * - Performs a fast first-clause flush after >= 6 words on a comma/dash/colon so
 *   Time-To-First-Audio (TTFA) stays as low as possible while Gemma keeps decoding.
 */
object SpeechStreamUtils {

    private val URL_REGEX = Regex("""https?://\S+|www\.\S+""")
    private val MARKDOWN_LINK_REGEX = Regex("""\[([^\]]+)]\([^)]+\)""")
    private val ACTION_BLOCK_REGEX = Regex("""\*[^*\n]{1,180}\*""")
    private val PAREN_ACTION_REGEX = Regex("""\([^()\n]{1,220}\)""")
    private val CITATION_REGEX = Regex("""\[\d+(?:\s*,\s*\d+)*]""")
    private val CODE_FENCE_REGEX = Regex("""```[\s\S]*?```""")
    private val INLINE_CODE_REGEX = Regex("""`([^`]+)`""")
    private val HEADING_REGEX = Regex("""(?m)^\s{0,3}#{1,6}\s+""")
    private val BULLET_REGEX = Regex("""(?m)^\s*[-*•]\s+""")
    private val GENERIC_SPEAKER_PREFIX_REGEX =
        Regex("""(?m)^\s*(?:\[([^\]\n]{1,28})]|([A-Za-z][A-Za-z0-9 _'’-]{0,24}))\s*:\s+""")

    private val NON_SPEAKER_LABELS = setOf(
        "http", "https", "www", "note", "tip", "warning", "example", "summary",
        "answer", "question", "result", "update", "status", "source", "sources",
        "step", "part", "option", "reason", "fact", "tldr", "tl;dr", "ps", "p.s",
        "here", "today", "tomorrow", "yes", "no", "wait", "well", "okay", "ok",
        "look", "listen", "first", "second", "third", "finally", "remember"
    )

    fun sanitizeForSpeech(
        raw: String,
        skipActions: Boolean = true,
        characterName: String? = null
    ): String {
        var s = raw
        if (s.isBlank()) return ""
        s = CODE_FENCE_REGEX.replace(s, " ")
        s = MARKDOWN_LINK_REGEX.replace(s, "$1")
        s = URL_REGEX.replace(s, "")
        s = CITATION_REGEX.replace(s, "")
        s = INLINE_CODE_REGEX.replace(s, "$1")
        // Remove bold "**" markers FIRST so "**Hey there!**" is never mistaken for an *action* block.
        s = s.replace("**", "")
        s = HEADING_REGEX.replace(s, "")
        s = BULLET_REGEX.replace(s, "")
        // Strip leading "CharacterName: " speaker prefixes (exact match first, then generic safe label)
        s = stripSpeakerPrefixes(s, characterName)
        if (skipActions) {
            s = ACTION_BLOCK_REGEX.replace(s, " ")
            s = PAREN_ACTION_REGEX.replace(s, " ")
        } else {
            s = s.replace("*", "")
        }
        // Re-check speaker prefix in case an action preceded it like "(smiles) Alice: Hey!"
        s = stripSpeakerPrefixes(s, characterName)
        s = s.replace("__", "")
            .replace("~~", "")
            .replace("_", " ")
            .replace("|", " ")
            .replace(Regex("""[<>#]"""), "")
            .replace(Regex("""\s+([.,!?;:])"""), "$1")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return s
    }

    private fun stripSpeakerPrefixes(input: String, characterName: String?): String {
        var s = input
        val exact = characterName?.trim()?.takeIf { it.isNotEmpty() }
        if (exact != null) {
            val escaped = Regex.escape(exact)
            val exactRegex = Regex("""(?mi)^\s*\[?\s*$escaped\s*]?\s*:\s*""")
            s = exactRegex.replace(s, "")
        }
        s = GENERIC_SPEAKER_PREFIX_REGEX.replace(s) { match ->
            val label = (match.groupValues[1].ifBlank { match.groupValues[2] }).trim()
            val lower = label.lowercase()
            val wordCount = label.split(Regex("\\s+")).count { it.isNotEmpty() }
            if (wordCount <= 3 && lower !in NON_SPEAKER_LABELS && !lower.all { it.isDigit() }) {
                ""
            } else {
                match.value
            }
        }
        return s
    }

    /**
     * Stateful streaming sentence/clause accumulator fed every token chunk from LiteRT-LM.
     */
    class StreamingSentenceSplitter(
        private val firstClauseMinWords: Int = 5,
        private val minSentenceChars: Int = 8,
        private val maxClauseWords: Int = Int.MAX_VALUE
    ) {
        private val buffer = StringBuilder()
        private var emittedFirstClause = false

        fun reset() {
            buffer.setLength(0)
            emittedFirstClause = false
        }

        fun pushDelta(
            delta: String,
            skipActions: Boolean = true,
            characterName: String? = null
        ): List<String> {
            if (delta.isEmpty()) return emptyList()
            buffer.append(delta)
            return drainReady(forceFlush = false, skipActions = skipActions, characterName = characterName)
        }

        fun flush(
            skipActions: Boolean = true,
            characterName: String? = null
        ): List<String> =
            drainReady(forceFlush = true, skipActions = skipActions, characterName = characterName)

        private fun drainReady(
            forceFlush: Boolean,
            skipActions: Boolean,
            characterName: String?
        ): List<String> {
            val emitted = mutableListOf<String>()

            // Wait while inside an unclosed *action* or (action) block if skipping actions
            if (!forceFlush && skipActions && (isInsideOpenAsterisk() || isInsideOpenParen())) {
                return emptyList()
            }

            while (buffer.isNotEmpty()) {
                val text = buffer.toString()
                val sentenceCut = findSentenceBoundary(text)
                if (sentenceCut >= 0 && sentenceCut + 1 >= minSentenceChars) {
                    val rawSeg = text.substring(0, sentenceCut + 1)
                    buffer.delete(0, sentenceCut + 1)
                    val clean = sanitizeForSpeech(rawSeg, skipActions, characterName)
                    if (clean.isNotEmpty()) {
                        emitted.add(clean)
                        emittedFirstClause = true
                    }
                    continue
                }

                // Fast TTFA path: flush first natural clause after >= firstClauseMinWords
                if (!emittedFirstClause && !forceFlush) {
                    val clauseCut = findClauseBoundary(text)
                    if (clauseCut >= 0) {
                        val prefix = text.substring(0, clauseCut + 1)
                        val cleanPrefix = sanitizeForSpeech(prefix, skipActions, characterName)
                        val wordCount = cleanPrefix.split(Regex("\\s+")).count { it.isNotEmpty() }
                        if (wordCount >= firstClauseMinWords) {
                            buffer.delete(0, clauseCut + 1)
                            if (cleanPrefix.isNotEmpty()) {
                                emitted.add(cleanPrefix)
                                emittedFirstClause = true
                                continue
                            }
                        }
                    }
                }

                // Optional chunk cap for very fast models (e.g. KittenTTS Nano)
                if (!forceFlush && maxClauseWords < Int.MAX_VALUE) {
                    val softCut = findSoftClauseCut(text, maxClauseWords)
                    if (softCut >= 0) {
                        val prefix = text.substring(0, softCut + 1)
                        buffer.delete(0, softCut + 1)
                        val clean = sanitizeForSpeech(prefix, skipActions, characterName)
                        if (clean.isNotEmpty()) {
                            emitted.add(clean)
                            emittedFirstClause = true
                            continue
                        }
                    }
                }
                break
            }

            if (forceFlush && buffer.isNotEmpty()) {
                val leftover = buffer.toString()
                buffer.setLength(0)
                val clean = sanitizeForSpeech(leftover, skipActions, characterName)
                if (clean.isNotEmpty()) {
                    emitted.add(clean)
                }
            }
            return emitted
        }

        private fun findSoftClauseCut(text: String, maxWords: Int): Int {
            val wordMatches = Regex("\\S+").findAll(text).toList()
            if (wordMatches.size <= maxWords) return -1
            val searchLimit = wordMatches.getOrNull(maxWords - 1)?.range?.last ?: return -1
            var lastPunct = -1
            for (i in 0..searchLimit.coerceAtMost(text.lastIndex)) {
                val ch = text[i]
                if ((ch == ',' || ch == ';' || ch == ':' || ch == '—') &&
                    i < text.lastIndex && text[i + 1].isWhitespace()
                ) {
                    lastPunct = i
                }
            }
            if (lastPunct >= 8) return lastPunct
            return searchLimit
        }

        private fun isInsideOpenAsterisk(): Boolean {
            var count = 0
            var i = 0
            while (i < buffer.length) {
                if (buffer[i] == '*') {
                    if (i + 1 < buffer.length && buffer[i + 1] == '*') {
                        i += 2
                        continue
                    }
                    count++
                }
                i++
            }
            return count % 2 == 1
        }

        private fun isInsideOpenParen(): Boolean {
            var depth = 0
            for (i in 0 until buffer.length) {
                when (buffer[i]) {
                    '(' -> depth++
                    ')' -> if (depth > 0) depth--
                }
            }
            return depth > 0
        }

        private fun findSentenceBoundary(text: String): Int {
            for (i in text.indices) {
                val ch = text[i]
                if (ch == '\n') return i
                if (ch == '.' || ch == '!' || ch == '?') {
                    val nextIsBoundary = i == text.lastIndex || text[i + 1].isWhitespace() || text[i + 1] == '"' || text[i + 1] == '\''
                    if (!nextIsBoundary) continue
                    // Avoid splitting decimals or common abbreviations like "Dr." / "Mr."
                    if (ch == '.' && isAbbreviationOrNumber(text, i)) continue
                    return i
                }
            }
            return -1
        }

        private fun findClauseBoundary(text: String): Int {
            for (i in text.indices) {
                val ch = text[i]
                if (ch == ',' || ch == ';' || ch == ':' || ch == '—') {
                    val nextIsSpace = i < text.lastIndex && text[i + 1].isWhitespace()
                    if (nextIsSpace) return i
                }
            }
            return -1
        }

        private fun isAbbreviationOrNumber(text: String, dotIndex: Int): Boolean {
            if (dotIndex > 0 && text[dotIndex - 1].isDigit()) return true
            val before = text.substring(0, dotIndex).trimEnd()
            val lastWord = before.substringAfterLast(' ').lowercase()
            return lastWord in COMMON_ABBREVIATIONS
        }
    }

    private val COMMON_ABBREVIATIONS = setOf(
        "mr", "mrs", "ms", "dr", "prof", "st", "vs", "etc", "e.g", "i.e", "jr", "sr"
    )
}
