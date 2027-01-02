package com.example.engine

import com.example.model.AlternativeSwipeCodec
import com.example.model.WebSourceRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.ln

/**
 * Facet-Scored Micro-RAG: an original, zero-key, token-budgeted web retrieval and distillation
 * engine built specifically for small on-device LLMs (2B-4B) where raw web pages crush KV cache.
 *
 * Pipeline:
 * 1. Extract high-signal query facets (keywords, exact quoted phrases, numbers/years, bigrams).
 * 2. Fetch compact snippets in parallel from DuckDuckGo HTML Lite, DDG Instant Answer, and
 *    Wikipedia Search Extracts (plus an optional top-1 readable-text rescue when snippets are thin).
 * 3. Split into short factual clauses and score via IDF-weighted coverage + phrase/bigram +
 *    numeric density + domain-title alignment - boilerplate penalty.
 * 4. Remove near-duplicates with token Jaccard similarity.
 * 5. Pack only the highest-value evidence strictly inside [tokenBudget] (default 240 tokens),
 *    returning numbered `[1]` citations for UI chips.
 */
object MicroWebSearch {

    const val DEFAULT_TOKEN_BUDGET = 760
    private const val CONNECT_TIMEOUT_MS = 4500
    private const val READ_TIMEOUT_MS = 5500
    private const val PAGE_CONNECT_TIMEOUT_MS = 2800
    private const val PAGE_READ_TIMEOUT_MS = 3200
    private const val MAX_FETCH_BYTES = 256 * 1024
    private const val MAX_PAGE_FETCH_BYTES = 640 * 1024
    private const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
    private const val WIKI_USER_AGENT =
        "AgniteRT/1.0 (Android on-device LLM assistant; https://github.com/agnite-rt)"

    private data class HttpFetchResult(
        val body: String? = null,
        val statusCode: Int? = null,
        val failureReason: String? = null,
        val finalUrl: String? = null
    )

    internal data class DeepFetchResult(
        val requestedUrl: String,
        val resolvedUrl: String,
        val httpStatus: Int?,
        val extractedChars: Int,
        val chunksKept: Int,
        val mode: String,
        val text: String,
        val error: String? = null
    ) {
        fun toLogLine(): String {
            val statusLabel = httpStatus?.toString() ?: (error ?: "none")
            val shortReq = requestedUrl.take(72)
            val shortRes = resolvedUrl.take(72)
            return "[DeepFetch] $shortReq -> $shortRes -> http=$statusLabel -> chars=$extractedChars -> chunks=$chunksKept -> mode=$mode"
        }
    }

    private val STOP_WORDS = setOf(
        "the", "a", "an", "and", "or", "but", "in", "on", "at", "to", "for", "of", "with", "by",
        "from", "as", "is", "was", "are", "were", "be", "been", "being", "it", "its", "this",
        "that", "these", "those", "what", "which", "who", "whom", "whose", "where", "when", "why",
        "how", "hows", "whats", "whys", "whos", "can", "could", "should", "would", "do", "does",
        "did", "have", "has", "had", "tell", "me", "about", "please", "find", "search", "web",
        "lookup", "latest", "current", "explain", "give", "summary", "summarize", "compare", "vs",
        "versus", "you", "your", "my", "some", "any", "into", "over", "after", "before", "between",
        "under", "again", "then", "just", "only", "very", "more", "most", "much", "many", "also",
        "like", "know", "want", "need", "help", "alright", "okay", "ok", "next", "question",
        "another", "hey", "hi", "hello", "well", "now", "so", "story", "history", "really",
        "actually", "going", "got", "get", "getting", "make", "makes", "making", "made", "up",
        "happening", "happened", "deal", "matter", "wrong", "stuff", "things", "time", "people",
        "think", "feel", "saying", "seriously", "literally", "basically", "honestly", "earth",
        "hell", "heck", "damn", "dammit", "crap", "fuck", "fucking", "shit", "wtf", "freaking",
        "bloody", "im", "am", "dont", "cant", "wont", "isnt", "arent", "didnt", "doesnt",
        "shouldnt", "wouldnt", "couldnt", "thats", "theres", "heres", "youre", "theyre", "weve",
        "ive", "ill", "lets", "let", "there", "here", "everyone", "everybody", "someone",
        "somebody", "anyone", "anybody", "nobody", "allow", "allowed", "allowing", "away",
        "him", "his", "her", "hers", "she", "he", "them", "their", "theirs", "they", "our",
        "ours", "us", "we", "worried", "scared", "imagining", "imagine", "chance", "possible",
        "other", "others", "asked", "though", "said", "says", "still", "even", "ever", "never",
        "always", "every", "each", "all", "both", "few", "none", "nothing", "something",
        "anything", "everything", "yeah", "yes", "no", "nah", "wait", "hmm", "thanks", "thank",
        "put", "does"
    )

    /**
     * Valid search qualifiers that help steer ranking/RSS queries, but are too generic to satisfy
     * the hard core-entity relevance gate on their own (prevents "Season 2" or "2026 Flagship"
     * from pulling unrelated TV shows, basketball cards, or S&P 500 news).
     */
    private val GENERIC_DESCRIPTOR_WORDS = setOf(
        "season", "episode", "chapter", "volume", "vol", "level", "round", "tier", "day", "week",
        "month", "year", "page", "specs", "spec", "specifications", "price", "prices", "pricing",
        "cost", "review", "reviews", "feature", "features", "comparison", "compare", "benchmark",
        "benchmarks", "flagship", "flagships", "best", "top", "new", "upcoming", "latest",
        "recent", "last", "news", "update", "updates", "info", "part", "full", "series", "movie",
        "show", "list", "guide", "buyer", "buyers", "worth", "good", "bad", "better", "worst",
        "winner", "face", "off", "behaviour", "behavior", "analyse", "analyze", "analysis",
        "difference", "differences", "versus", "vs", "pro", "max", "plus", "ultra", "gen",
        "edition", "mini", "lite", "dr", "mr", "mrs", "ms", "st", "tv", "phone", "phones",
        "smartphone", "smartphones", "january", "february", "march", "april", "may", "june",
        "july", "august", "september", "october", "november", "december", "jan", "feb", "mar",
        "apr", "jun", "jul", "aug", "sep", "sept", "oct", "nov", "dec"
    )

    private val CORE_ENTITY_SYNONYMS = mapOf(
        "ram" to setOf("dram", "ddr4", "ddr5", "hbm", "hbm3", "hbm4", "sodimm", "sodimms", "dimm", "dimms", "memory", "kit", "kits", "modules"),
        "cpu" to setOf("processor", "processors", "soc", "chipset", "core", "cores"),
        "gpu" to setOf("graphics", "radeon", "geforce", "rtx", "adreno", "mali")
    )

    private val CONVERSATIONAL_PREFIX = Regex(
        """^(?:(?:alright|okay|ok|hey|hi|hello|well|so|now|anyway|btw|cool|good|great|nice)[,.\s!]+)*(?:(?:next|another|quick|one more)\s+question[,.:!\s]+)?""",
        RegexOption.IGNORE_CASE
    )

    private val NEWS_INTENT_PATTERN = Regex(
        """\b(?:going on|happening|what(?:'s| is)?\s+up|drama|situation)\s+(?:with|in|at|around)\b|\bwhat\s+(?:the\s+(?:hell|heck|fuck)\s+|on\s+earth\s+)?(?:is\s+)?(?:going on|happening)\b""",
        RegexOption.IGNORE_CASE
    )

    private val OPINION_INTENT_PATTERN = Regex(
        """\b(?:what do (?:people|fans|critics|viewers) think|thoughts on|public reception|worth watching|worth playing|worth reading|how is .{2,40} received|reviews? (?:of|for))\b""",
        RegexOption.IGNORE_CASE
    )

    private val FRESHNESS_PATTERN = Regex(
        """\b(202[4-9]|203\d|january|february|march|april|may|june|july|august|september|october|november|december|jan|feb|mar|apr|jun|jul|aug|sep|sept|oct|nov|dec|price|prices|pricing|cost|today|yesterday|now|currently|current|latest|recent|most recent|last time|news|breaking|mad|angry|backlash|protest|protests|outrage|controversy|scandal|drama|going on|happening|update|updates|released|launch|launched|trending)\b""",
        RegexOption.IGNORE_CASE
    )

    private val DEFINITION_INTENT_PATTERN = Regex(
        """\b(define|definition|meaning|dictionary|grammar|spell|synonym|antonym|login|sign in|download app|play store|app store)\b""",
        RegexOption.IGNORE_CASE
    )

    private val PRONOUN_FOLLOWUP_PATTERN = Regex(
        """\b(him|his|her|hers|he|she|they|them|their|theirs|it|its)\b""",
        RegexOption.IGNORE_CASE
    )

    private val ELLIPTICAL_FOLLOWUP_PATTERN = Regex(
        """^(?:what|how)\s+about\b|^and\s+(?:the|what|how|his|her|their)\b|\bother\s+(?:20\d{2}\s+)?[a-z]+\b|^i\s+asked\s+(?:for|about)\b|^why\s+does\s+everyone\b""",
        RegexOption.IGNORE_CASE
    )

    private val PHONE_TOPIC_PATTERN = Regex(
        """\b(iphone|samsung|galaxy|pixel|xiaomi|oneplus|oppo|vivo|iqoo|redmi|poco|snapdragon|dimensity|helio|unisoc|flagship|smartphone|android phone)\b""",
        RegexOption.IGNORE_CASE
    )

    private val TV_CHARACTER_PATTERN = Regex(
        """\b(dr\.?\s+house|gregory\s+house|house\s+m\.?d\.?|house\s+md|season\s+\d+|episode\s+\d+)\b""",
        RegexOption.IGNORE_CASE
    )

    private val HOUSE_MD_QUERY_PATTERN = Regex(
        """\b(dr\.?\s+house|gregory\s+house|house\s+m\.?d\.?|house\s+md)\b""",
        RegexOption.IGNORE_CASE
    )

    private val HOUSE_OF_DRAGON_PATTERN = Regex(
        """\bhouse of the dragon\b""",
        RegexOption.IGNORE_CASE
    )

    private val REAL_ESTATE_OR_FIRE_NOISE_PATTERN = Regex(
        """\b(villard houses|carriage house|house fire|fire department|for sale|real estate|bedrooms?|bathrooms?|zillow|redfin|mls\s*#)\b""",
        RegexOption.IGNORE_CASE
    )

    private val HEALTH_URGENT_WORDS = setOf(
        "rabies", "bite", "bitten", "vaccine", "vaccination", "pep", "hospital", "clinic",
        "emergency", "poison", "poisoning", "venom", "infection", "infected", "symptoms",
        "treatment", "dengue", "malaria", "tetanus", "sepsis", "stroke", "exposure"
    )

    private val SEASON_EPISODE_PATTERN = Regex(
        """\b(season\s+\d+(?:\s+episode\s+\d+)?|s\d{1,2}e\d{1,2})\b""",
        RegexOption.IGNORE_CASE
    )

    private val SEASON_NUMBER_PATTERN = Regex(
        """\b(?:season\s+(\d{1,2})|s(\d{1,2})e\d{1,2})\b""",
        RegexOption.IGNORE_CASE
    )

    private val THE_BEAR_QUERY_PATTERN = Regex(
        """\bthe\s+bear\b""",
        RegexOption.IGNORE_CASE
    )

    private val BJ_AND_THE_BEAR_PATTERN = Regex(
        """\bb\.?\s*j\.?\s+and\s+the\s+bear\b""",
        RegexOption.IGNORE_CASE
    )

    private val SPEC_OR_COMPARE_QUERY_PATTERN = Regex(
        """\b(compare|vs\.?|versus|specs?|specifications?|battery|weight|price|prices|pricing|hours?|review|reviews|benchmark|gps)\b""",
        RegexOption.IGNORE_CASE
    )

    private val MARKETPLACE_DOMAINS = setOf(
        "tokopedia.com", "shopee.co.id", "shopee.com", "lazada.co.id", "lazada.com",
        "bukalapak.com", "blibli.com", "aliexpress.com", "ebay.com"
    )

    private val BOILERPLATE_MARKERS = listOf(
        "accept cookies", "cookie policy", "privacy policy", "terms of service", "terms of use",
        "sign up", "log in", "subscribe", "newsletter", "all rights reserved", "javascript",
        "click here", "read more about our", "skip to content", "enable cookies", "copyright",
        "advertisement", "sponsored content", "manage preferences", "301 moved permanently",
        "403 forbidden", "404 not found"
    )

    private val NOISE_DOMAINS = setOf(
        "dictionary.cambridge.org", "merriam-webster.com", "vocabulary.com",
        "thefreedictionary.com", "dictionary.com", "acronymfinder.com", "abbreviations.com",
        "urbandictionary.com", "play.google.com", "apps.apple.com", "realtor.com",
        "zillow.com", "redfin.com", "trulia.com", "support.microsoft.com", "elevenforum.com",
        "pinkbike.com", "imo.im", "about.instagram.com", "instagram.com", "facebook.com"
    )

    private val HIGH_AUTHORITY_DOMAINS = setOf(
        "reuters.com", "apnews.com", "bbc.com", "bbc.co.uk", "npr.org", "bloomberg.com",
        "cnbc.com", "ft.com", "wsj.com", "theverge.com", "arstechnica.com", "tomshardware.com",
        "tomsguide.com", "techradar.com", "soundguys.com", "rtings.com", "anandtech.com",
        "techpowerup.com", "gsmarena.com", "notebookcheck.net", "nanoreview.net",
        "wareable.com", "dcrainmaker.com", "runrepeat.com", "outdoorgearlab.com",
        "slashfilm.com", "mashable.com", "collider.com", "avclub.com", "vulture.com",
        "yahoo.com", "kimovil.com", "nasa.gov", "space.com", "timeanddate.com",
        "myanimelist.net", "anilist.co", "animenewsnetwork.com", "ign.com",
        "rottentomatoes.com", "metacritic.com", "wikipedia.org", "fandom.com",
        "kemkes.go.id", "cdc.gov", "who.int", "alodokter.com", "halodoc.com",
        "suarasurabaya.net"
    )

    data class QueryFacets(
        val cleanedQuery: String,
        val keywords: List<String>,
        val phrases: List<String>,
        val bigrams: List<String>,
        val numbers: Set<String>,
        val isFreshnessQuery: Boolean = false,
        val subQueries: List<String> = emptyList()
    )

    data class RawSearchHit(
        val title: String,
        val url: String,
        val snippet: String,
        val sourceWeight: Double = 1.0,
        val publishedDate: String? = null,
        val publisher: String? = null,
        val entityTag: String? = null
    )

    private data class ScoredSentence(
        val hit: RawSearchHit,
        val sentence: String,
        val tokens: Set<String>,
        val titleTokens: Set<String>,
        val effectiveEntityTag: String?,
        val score: Double
    )

    data class SearchResultBundle(
        val query: String,
        val contextBlock: String,
        val sources: List<WebSourceRef>,
        val estimatedTokens: Int,
        val scannedCandidates: Int,
        val errorMessage: String? = null,
        val todayLabel: String = java.text.SimpleDateFormat("d MMM yyyy", Locale.US).format(java.util.Date()),
        val condensedFromTokens: Int? = null,
        val diagnostics: List<String> = emptyList(),
        val deepPagesFetched: Int = 0,
        val deepPagesAttempted: Int = 0
    ) {
        val hasEvidence: Boolean get() = contextBlock.isNotBlank() && sources.isNotEmpty()
    }

    /**
     * Pure facet extraction (JVM-testable).
     * Strips conversational openers, keeps versioned tokens like "gpt-1"/"gpt-2",
     * flags freshness/news queries, and detects compound "A and B" / "A vs B" sub-queries.
     */
    fun extractFacets(rawPrompt: String): QueryFacets {
        val stripped = rawPrompt.trim()
            .replace(CONVERSATIONAL_PREFIX, "")
            .replace(Regex("\\s+"), " ")
            .ifBlank { rawPrompt.trim().replace(Regex("\\s+"), " ") }

        // Keep exact quoted phrases
        val phrases = Regex("\"([^\"]{2,60})\"")
            .findAll(stripped)
            .map { it.groupValues[1].trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .toList()

        // Normalize versioned model/product names like "GPT 1" -> "gpt-1", "iPhone 17" -> "iphone-17"
        // Skip generic structural labels like "Season 2" or "Episode 2" so they never trigger comparison mode.
        val versionRegex = Regex("""\b([a-zA-Z]{2,})\s+(\d{1,2})\b""")
        val versionTokens = versionRegex.findAll(stripped)
            .filter { m -> m.groupValues[1].lowercase(Locale.ROOT) !in GENERIC_DESCRIPTOR_WORDS }
            .map { "${it.groupValues[1].lowercase(Locale.ROOT)}-${it.groupValues[2]}" }
            .distinct()
            .toList()

        val numbers = Regex("\\b\\d+(?:[.,]\\d+)?[a-zA-Z%]*\\b")
            .findAll(stripped)
            .map { it.value.lowercase(Locale.ROOT) }
            .toSet()

        val normalizedForTokens = normalizeAcronyms(stripped)
        val alphaWords = normalizedForTokens
            .replace(Regex("[^a-zA-Z0-9\\s\\-']"), " ")
            .lowercase(Locale.ROOT)
            .replace("'", "")
            .split(Regex("\\s+"))
            .filter { it.length >= 2 || (it.length == 1 && it[0].isDigit()) }

        val keywords = buildList {
            for (w in alphaWords) {
                if (w !in STOP_WORDS && !(w.length == 1 && w[0].isDigit())) {
                    add(w)
                }
            }
            for (vt in versionTokens) {
                if (vt !in this) add(vt)
            }
        }.distinct().take(10)

        val bigrams = alphaWords
            .windowed(2)
            .filter { (a, b) -> (a !in STOP_WORDS) || (b !in STOP_WORDS) }
            .map { (a, b) -> "$a $b" }
            .distinct()
            .take(6)

        val isNewsIntent = NEWS_INTENT_PATTERN.containsMatchIn(stripped)
        val isOpinionIntent = OPINION_INTENT_PATTERN.containsMatchIn(stripped)
        val isFreshness = FRESHNESS_PATTERN.containsMatchIn(stripped) || isNewsIntent || isOpinionIntent
        val subQueries = detectSubQueries(stripped, versionTokens)

        // Build clean natural query (preserves "gpt 1 gpt 2" and strips casual profanity/fillers)
        val queryWords = alphaWords.filter { it !in STOP_WORDS }
        val baseQuery = buildString {
            if (phrases.isNotEmpty()) {
                append(phrases.joinToString(" ") { "\"$it\"" })
                append(" ")
            }
            val effectiveTerms = if (queryWords.isNotEmpty()) queryWords.take(9) else alphaWords.take(9)
            append(effectiveTerms.joinToString(" "))
        }.trim().ifEmpty { stripped.take(100) }
        val cleanedQuery = when {
            isOpinionIntent && !baseQuery.contains("review", ignoreCase = true) -> "$baseQuery review"
            isNewsIntent && !baseQuery.contains("news", ignoreCase = true) -> "$baseQuery news"
            else -> baseQuery
        }.trim()

        return QueryFacets(
            cleanedQuery = cleanedQuery,
            keywords = keywords,
            phrases = phrases,
            bigrams = bigrams,
            numbers = numbers,
            isFreshnessQuery = isFreshness,
            subQueries = subQueries
        )
    }

    /**
     * Zero-LLM coreference resolver for multi-turn follow-up searches.
     * Rewrites unresolved pronouns ("why does everyone allow him to get away with it") or
     * elliptical follow-ups ("what about the other 2026 flagships") using the most recent
     * topical user turn from [priorHistory] with 0ms inference overhead.
     */
    fun resolveFollowUpQuery(
        rawPrompt: String,
        priorHistory: List<Pair<String, String>>
    ): String {
        val current = rawPrompt.trim()
        if (current.isEmpty() || priorHistory.isEmpty()) return current
        val hasPronoun = PRONOUN_FOLLOWUP_PATTERN.containsMatchIn(current)
        val isElliptical = ELLIPTICAL_FOLLOWUP_PATTERN.containsMatchIn(current) ||
            Regex("""\b(that|this)\s+(episode|scene|movie|show|season|phone|device|chip)\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(current)
        if (!hasPronoun && !isElliptical) return current

        val indexedUserTurns = priorHistory.withIndex()
            .filter { (_, pair) -> pair.first.equals("user", ignoreCase = true) && pair.second.isNotBlank() }
            .asReversed()
        if (indexedUserTurns.isEmpty()) return current

        // Prefer the most recent prior user turn that introduces concrete entity keywords
        val anchorEntry = indexedUserTurns.firstOrNull { (_, pair) ->
            extractCoreEntities(extractFacets(pair.second.trim()).keywords).isNotEmpty()
        } ?: indexedUserTurns.first()
        val anchorTurn = anchorEntry.value.second.trim()
        val followingAssistantTurn = priorHistory
            .drop(anchorEntry.index + 1)
            .firstOrNull { (role, text) -> role.equals("assistant", ignoreCase = true) && text.isNotBlank() }
            ?.second
            ?.trim()
            .orEmpty()

        val anchorFacets = extractFacets(anchorTurn)
        val currentFacets = extractFacets(current)
        val currentKwSet = currentFacets.keywords.toSet()

        // Special domain anchoring: "other 2026 flagships" after a phone comparison
        if (current.contains("flagship", ignoreCase = true) &&
            PHONE_TOPIC_PATTERN.containsMatchIn(anchorTurn) &&
            !PHONE_TOPIC_PATTERN.containsMatchIn(current)
        ) {
            return "$current smartphones phones"
        }

        val anchorCore = extractCoreEntities(anchorFacets.keywords)
            .filter { it !in currentKwSet }
            .take(3)
            .toMutableList()
        if (anchorCore.isEmpty()) return current

        // Preserve dotted TV/medical qualifier like "M.D." alongside "house" so it never collapses to bare "house"
        if (HOUSE_MD_QUERY_PATTERN.containsMatchIn(anchorTurn) ||
            HOUSE_MD_QUERY_PATTERN.containsMatchIn(followingAssistantTurn)
        ) {
            if ("md" !in anchorCore && "md" !in currentKwSet) {
                val houseIdx = anchorCore.indexOf("house")
                if (houseIdx >= 0) anchorCore.add(houseIdx + 1, "md")
            }
            if (followingAssistantTurn.contains("gregory house", ignoreCase = true) &&
                "gregory" !in anchorCore && "gregory" !in currentKwSet
            ) {
                anchorCore.add("gregory")
            }
        }

        // Supplement single/short user anchor with a high-signal quoted title or named entity from the assistant turn
        // (e.g., Breaking Bad S4E11 -> "Crawl Space", "Walter White")
        if (followingAssistantTurn.isNotEmpty() && anchorCore.size <= 3) {
            val quotedTitle = Regex(""""([A-Z][A-Za-z0-9\s:'\-]{2,28})"""")
                .find(followingAssistantTurn)?.groupValues?.get(1)?.trim()
            if (!quotedTitle.isNullOrBlank()) {
                val qLower = quotedTitle.lowercase(Locale.ROOT)
                if (!current.contains(qLower, ignoreCase = true) &&
                    anchorCore.none { it.equals(qLower, ignoreCase = true) } &&
                    qLower.split(" ").size <= 3
                ) {
                    anchorCore.add(qLower)
                }
            }
        }

        val preserveEpisodeRef = Regex("""\b(that|this)\s+episode\b""", RegexOption.IGNORE_CASE)
            .containsMatchIn(current)
        val episodeSuffix = if (preserveEpisodeRef) {
            SEASON_EPISODE_PATTERN.find(anchorTurn)?.value?.lowercase(Locale.ROOT)?.let { " $it" }.orEmpty()
        } else {
            ""
        }

        val anchorPrefix = buildString {
            // Preserve short honorific "dr" if paired with a name like "house"
            val firstWord = anchorCore.first()
            if (anchorTurn.contains(Regex("\\bdr\\.?\\s+${Regex.escape(firstWord)}\\b", RegexOption.IGNORE_CASE)) ||
                followingAssistantTurn.contains(Regex("\\bdr\\.?\\s+(?:gregory\\s+)?${Regex.escape(firstWord)}\\b", RegexOption.IGNORE_CASE))
            ) {
                append("dr ")
            }
            append(anchorCore.distinct().take(4).joinToString(" "))
            append(episodeSuffix)
        }.trim()
        return "$anchorPrefix $current".trim()
    }

    private fun normalizeAcronyms(text: String): String = text
        .replace(Regex("""\bm\.d\.(?!\w)|\bm\.d\b""", RegexOption.IGNORE_CASE), "md")
        .replace(Regex("""\bu\.s\.(?!\w)|\bu\.s\b""", RegexOption.IGNORE_CASE), "us")
        .replace(Regex("""\bu\.k\.(?!\w)|\bu\.k\b""", RegexOption.IGNORE_CASE), "uk")
        .replace(Regex("""\bt\.v\.(?!\w)|\bt\.v\b""", RegexOption.IGNORE_CASE), "tv")
        .replace(Regex("""\bdr\.\s+""", RegexOption.IGNORE_CASE), "dr ")

    private fun extractCoreEntities(keywords: List<String>): List<String> {
        return keywords.filter { kw ->
            kw.length >= 2 &&
                kw !in STOP_WORDS &&
                kw !in GENERIC_DESCRIPTOR_WORDS &&
                !kw.matches(Regex("^20\\d{2}$")) &&
                !kw.matches(Regex("^\\d{1,3}$"))
        }
    }

    private fun matchesWordOrPhrase(lowerText: String, tokenSet: Set<String>, key: String): Boolean {
        val cleanKey = key.trim().lowercase(Locale.ROOT)
        if (cleanKey.isEmpty()) return false
        if (!cleanKey.contains(' ') && !cleanKey.contains('-')) {
            return cleanKey in tokenSet
        }
        val escaped = cleanKey.replace("-", " ")
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .joinToString("[\\s\\-]+") { Regex.escape(it) }
        return Regex("""\b$escaped\b""").containsMatchIn(lowerText)
    }

    private fun detectSubQueries(prompt: String, versionTokens: List<String>): List<String> {
        // Explicit versioned pairs like "gpt 1 and gpt 2" -> ["gpt-1", "gpt-2"]
        if (versionTokens.size in 2..3 &&
            !prompt.contains(Regex("""\b(?:compare|vs\.?|versus)\b""", RegexOption.IGNORE_CASE))
        ) {
            return versionTokens.take(2)
        }
        // Strip trailing comparison facets like "in specs, price, reviews and features"
        val trimmedForPair = prompt
            .replace(Regex("""\s+\b(?:in|on|for|across|by|with\s+respect\s+to)\s+(?:specs?|specifications?|price|prices|pricing|reviews?|features?|benchmarks?|camera|battery|display|gaming|performance).*$""", RegexOption.IGNORE_CASE), "")
            .trim()

        // Only allow "to" / "with" separators when explicitly preceded by "compare" so normal
        // questions like "best phone to buy" or "what happened with nvidia" never split.
        val comparePairMatch = Regex(
            """\bcompare\s+([a-zA-Z0-9][a-zA-Z0-9\s\-]{1,36}?)\s+(?:vs\.?|versus|to|with|and)\s+([a-zA-Z0-9][a-zA-Z0-9\s\-]{1,36}?)(?:[?.!,]|$)""",
            RegexOption.IGNORE_CASE
        ).find(trimmedForPair)

        val pairMatch = comparePairMatch ?: Regex(
            """\b(?:difference between|story of|history of)?\s*([a-zA-Z0-9][a-zA-Z0-9\s\-]{1,36}?)\s+(?:vs\.?|versus|and)\s+([a-zA-Z0-9][a-zA-Z0-9\s\-]{1,36}?)(?:[?.!,]|$)""",
            RegexOption.IGNORE_CASE
        ).find(trimmedForPair) ?: return if (versionTokens.size in 2..3) versionTokens.take(2) else emptyList()

        val left = cleanSubEntity(pairMatch.groupValues[1])
        val right = cleanSubEntity(pairMatch.groupValues[2])
        if (left.isBlank() || right.isBlank() || left.equals(right, ignoreCase = true)) {
            return if (versionTokens.size in 2..3) versionTokens.take(2) else emptyList()
        }
        // Reject conversational follow-on verbs like "... about and analyse dr house's behavior"
        val nonEntityRightLead = setOf(
            "analyse", "analyze", "explain", "describe", "discuss", "tell", "show", "give",
            "list", "check", "find", "review", "summarize", "summarise", "compare", "also"
        )
        if (right.substringBefore(' ') in nonEntityRightLead) {
            return if (versionTokens.size in 2..3) versionTokens.take(2) else emptyList()
        }
        if (left.split(" ").size > 5 || right.split(" ").size > 5) {
            return if (versionTokens.size in 2..3) versionTokens.take(2) else emptyList()
        }
        // Keep compact version tokens when both sides match simple "word N" pairs like "gpt 1 and gpt 2"
        val leftNorm = left.replace(Regex("""^([a-z]+)\s+(\d{1,2})$"""), "$1-$2")
        val rightNorm = right.replace(Regex("""^([a-z]+)\s+(\d{1,2})$"""), "$1-$2")
        return listOf(leftNorm, rightNorm)
    }

    private fun cleanSubEntity(raw: String): String {
        val words = raw.trim().lowercase(Locale.ROOT)
            .split(Regex("\\s+"))
            .dropWhile { it in STOP_WORDS || it == "compare" }
            .dropLastWhile { it in STOP_WORDS }
        return words.joinToString(" ")
    }

    /**
     * Pure end-to-end Facet-Scored Micro-RAG distiller (JVM-testable without network).
     */
    fun distillHits(
        query: String,
        hits: List<RawSearchHit>,
        tokenBudget: Int = DEFAULT_TOKEN_BUDGET,
        maxSources: Int = when {
            tokenBudget >= 2200 -> 10
            tokenBudget >= 1400 -> 8
            tokenBudget >= 600 -> 6
            else -> 5
        }
    ): SearchResultBundle {
        val safeBudget = tokenBudget.coerceIn(120, 4000)
        val maxBullets = when {
            safeBudget >= 2200 -> 24
            safeBudget >= 1400 -> 18
            safeBudget >= 600 -> 10
            else -> 7
        }
        val maxPerUrl = if (safeBudget >= 1400) 4 else 3
        val facets = extractFacets(query)
        val allowsDefinitionOrApp = DEFINITION_INTENT_PATTERN.containsMatchIn(query)
        val isTvQuery = TV_CHARACTER_PATTERN.containsMatchIn(query)
        val isHouseMdQuery = HOUSE_MD_QUERY_PATTERN.containsMatchIn(query)
        val isHouseDragonQuery = HOUSE_OF_DRAGON_PATTERN.containsMatchIn(query)
        val isTheBearQuery = THE_BEAR_QUERY_PATTERN.containsMatchIn(query) &&
            !BJ_AND_THE_BEAR_PATTERN.containsMatchIn(query)
        val isSpecOrCompareQuery = SPEC_OR_COMPARE_QUERY_PATTERN.containsMatchIn(query) ||
            facets.subQueries.size >= 2
        val requestedSeasons = SEASON_NUMBER_PATTERN.findAll(query)
            .mapNotNull { m -> (m.groupValues[1].ifEmpty { m.groupValues[2] }).toIntOrNull() }
            .toSet()
        val queryWantsImdb = Regex("""\b(imdb|cast|actor|actress|rating|ratings)\b""", RegexOption.IGNORE_CASE).containsMatchIn(query)
        val queryWantsRealEstate = Regex("""\b(real estate|home|homes|house for sale|rent|property|mortgage|fire)\b""", RegexOption.IGNORE_CASE).containsMatchIn(query)

        val coreEntities = extractCoreEntities(facets.keywords)
        val requiredHealthTerms = coreEntities.filter { it in HEALTH_URGENT_WORDS }.toSet()
        val subEntityList = facets.subQueries.map { sub ->
            val clean = sub.replace("-", " ").lowercase(Locale.ROOT)
            val coreTokens = extractCoreEntities(
                clean.split(Regex("\\s+")).filter { it.length >= 2 }
            ).toSet()
            Triple(sub, clean, coreTokens)
        }

        val validHits = hits.filter { hit ->
            if (!isSafeHttpUrl(hit.url) || hit.snippet.isBlank()) return@filter false
            val domain = extractDomain(hit.url).lowercase(Locale.ROOT)
            val urlLower = hit.url.lowercase(Locale.ROOT)
            if (!allowsDefinitionOrApp) {
                if (NOISE_DOMAINS.any { domain == it || domain.endsWith(".$it") }) return@filter false
                if (urlLower.contains("/login") || urlLower.contains("/signin")) return@filter false
            }
            if (isSpecOrCompareQuery && MARKETPLACE_DOMAINS.any { domain == it || domain.endsWith(".$it") }) {
                return@filter false
            }
            if (!queryWantsImdb && (domain == "imdb.com" || domain.endsWith(".imdb.com"))) return@filter false
            if (isTvQuery && (domain == "house.gov" || domain.endsWith(".house.gov"))) return@filter false
            val titleAndSnippetLower = "${hit.title} ${hit.snippet}".lowercase(Locale.ROOT)
            val urlDecodedNorm = urlLower.replace('-', ' ').replace('_', ' ')
            if (isHouseMdQuery) {
                if (HOUSE_OF_DRAGON_PATTERN.containsMatchIn(titleAndSnippetLower) ||
                    HOUSE_OF_DRAGON_PATTERN.containsMatchIn(urlDecodedNorm)
                ) {
                    return@filter false
                }
                if (!queryWantsRealEstate && REAL_ESTATE_OR_FIRE_NOISE_PATTERN.containsMatchIn(titleAndSnippetLower)) {
                    return@filter false
                }
            }
            if (isHouseDragonQuery && HOUSE_MD_QUERY_PATTERN.containsMatchIn(titleAndSnippetLower)) {
                return@filter false
            }
            if (isTheBearQuery && (BJ_AND_THE_BEAR_PATTERN.containsMatchIn(titleAndSnippetLower) ||
                    BJ_AND_THE_BEAR_PATTERN.containsMatchIn(urlDecodedNorm))
            ) {
                return@filter false
            }
            // Reject wrong-season headlines (e.g., "The Bear Season 5" when asked about "Season 3")
            // unless the hit also references the requested season.
            if (requestedSeasons.isNotEmpty()) {
                val titleSeasons = SEASON_NUMBER_PATTERN.findAll(hit.title)
                    .mapNotNull { m -> (m.groupValues[1].ifEmpty { m.groupValues[2] }).toIntOrNull() }
                    .toSet()
                if (titleSeasons.isNotEmpty() && titleSeasons.none { it in requestedSeasons }) {
                    val snippetSeasons = SEASON_NUMBER_PATTERN.findAll(hit.snippet)
                        .mapNotNull { m -> (m.groupValues[1].ifEmpty { m.groupValues[2] }).toIntOrNull() }
                        .toSet()
                    if (snippetSeasons.none { it in requestedSeasons }) {
                        return@filter false
                    }
                }
            }
            // For urgent/health + location queries (e.g. "rabies in Surabaya"), reject hits that only mention
            // the location without mentioning the health topic (prevents Surabaya Zoo articles from crowding out rabies care).
            if (requiredHealthTerms.isNotEmpty()) {
                val hitNorm = "$titleAndSnippetLower $urlDecodedNorm"
                val hitToks = tokenizeContent(hitNorm)
                if (requiredHealthTerms.none { it in hitToks }) {
                    return@filter false
                }
            }
            val snippetLower = hit.snippet.lowercase(Locale.ROOT)
            if (snippetLower.contains("may refer to:") ||
                (domain.contains("wikipedia.org") && snippetLower.contains("may refer to"))
            ) {
                return@filter false
            }
            true
        }
        if (validHits.isEmpty()) {
            return SearchResultBundle(
                query = facets.cleanedQuery,
                contextBlock = "",
                sources = emptyList(),
                estimatedTokens = 0,
                scannedCandidates = 0
            )
        }

        // Split all snippets into clean short factual sentences
        val rawSentences = mutableListOf<Pair<RawSearchHit, String>>()
        for (hit in validHits) {
            val cleaned = cleanWhitespace(stripHtml(hit.snippet))
            val parts = splitIntoSentences(cleaned)
            if (parts.isEmpty() && cleaned.length >= 16) {
                rawSentences.add(hit to cleaned.take(260))
            } else {
                parts.forEach { rawSentences.add(hit to it) }
            }
        }

        // Compute lightweight corpus IDF for facet keywords
        val docCount = rawSentences.size.coerceAtLeast(1).toDouble()
        val kwSet = facets.keywords.toSet()
        val docFreq = mutableMapOf<String, Int>()
        val sentenceTokensList = rawSentences.map { (_, sent) ->
            val toks = tokenizeContent(sent)
            for (k in kwSet) {
                if (k in toks) docFreq[k] = (docFreq[k] ?: 0) + 1
            }
            toks
        }

        val scored = rawSentences.mapIndexedNotNull { idx, (hit, sent) ->
            if (sent.length < 18) return@mapIndexedNotNull null
            val lower = sent.lowercase(Locale.ROOT)
            val titleLower = hit.title.lowercase(Locale.ROOT)
            val combinedLower = "$titleLower $lower"
            if (BOILERPLATE_MARKERS.any { lower.contains(it) }) return@mapIndexedNotNull null

            val toks = sentenceTokensList[idx]
            val titleToks = tokenizeContent(hit.title)
            val combinedToks = toks + titleToks

            // Determine matched sub-entity tags dynamically (even if hit came from a joint search)
            val matchedSubTags = subEntityList.filter { (_, phrase, coreToks) ->
                matchesWordOrPhrase(combinedLower, combinedToks, phrase) ||
                    (coreToks.isNotEmpty() && coreToks.all { it in combinedToks })
            }.map { it.first }

            val effectiveTag = hit.entityTag ?: matchedSubTags.singleOrNull()

            // Hard core-entity relevance gate: drop off-topic hits matching only "season", "2026", "flagship", etc.
            var matchedCoreCount = 0
            if (coreEntities.isNotEmpty()) {
                matchedCoreCount = coreEntities.count { ce ->
                    matchesWordOrPhrase(combinedLower, combinedToks, ce) ||
                        CORE_ENTITY_SYNONYMS[ce]?.any { syn -> syn in combinedToks } == true
                }
                val matchesTaggedSub = matchedSubTags.isNotEmpty() || hit.entityTag != null
                if (matchedCoreCount == 0 && !matchesTaggedSub) return@mapIndexedNotNull null
            }

            var score = 0.0
            var matchedKw = 0
            for (k in kwSet) {
                val baseKey = k.replace("-", " ")
                if (matchesWordOrPhrase(lower, toks, k)) {
                    val df = (docFreq[k] ?: 1).toDouble()
                    val idf = ln((docCount + 1.0) / (df + 0.5)) + 0.6
                    score += idf * 1.4
                    matchedKw++
                } else if (matchesWordOrPhrase(titleLower, titleToks, k) || matchesWordOrPhrase(titleLower, titleToks, baseKey)) {
                    score += 0.9
                    matchedKw++
                }
                if (matchesWordOrPhrase(titleLower, titleToks, k) || matchesWordOrPhrase(titleLower, titleToks, baseKey)) {
                    score += 0.55
                }
            }

            if (kwSet.isNotEmpty()) {
                val coverage = matchedKw.toDouble() / kwSet.size.toDouble()
                score += coverage * 2.0
            }

            // Reward hits covering multiple distinct query entities (e.g., BOTH "rabies" AND "surabaya")
            if (matchedCoreCount >= 2 && subEntityList.isEmpty()) {
                score += 1.6 * (matchedCoreCount - 1)
            }

            // Bonus when a single hit covers BOTH entities in a comparison query
            if (matchedSubTags.size >= 2) score += 2.6

            for (phrase in facets.phrases) {
                if (matchesWordOrPhrase(combinedLower, combinedToks, phrase)) score += 3.2
            }
            for (bg in facets.bigrams) {
                if (matchesWordOrPhrase(combinedLower, combinedToks, bg)) score += 1.7
            }
            if (facets.numbers.isNotEmpty()) {
                for (num in facets.numbers) {
                    if (matchesWordOrPhrase(combinedLower, combinedToks, num)) score += 1.6
                }
            }
            // Boost recent dated items on freshness queries
            val pub = hit.publishedDate.orEmpty()
            if (facets.isFreshnessQuery) {
                if (Regex("\\b202[6-9]\\b").containsMatchIn("$pub $combinedLower")) score += 2.2
                else if (Regex("\\b2025\\b").containsMatchIn("$pub $combinedLower")) score += 1.0
                else if (Regex("\\b(19\\d{2}|200\\d|201\\d)\\b").containsMatchIn(lower) && pub.isBlank()) score -= 1.2
            }
            // Prefer dense factual statements containing dates/metrics/prices/units
            val hasNumericFact = Regex(
                "\\$\\d|\\b(19|20)\\d{2}\\b|\\d+\\s*(%|gb|mb|tb|ghz|mhz|nm|km|mi|kg|ms|s|w|hz|fps|tok|mah|billion|million)\\b",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(sent)
            if (hasNumericFact) score += 0.9

            // Penalize title-only Google News RSS stubs so richer snippets & rescued pages win
            val isTitleOnlyRssStub = hit.url.contains("news.google.com") &&
                (hit.snippet.length < 105 || hit.snippet.equals(hit.title, ignoreCase = true)) &&
                !hasNumericFact
            val rssPenalty = if (isTitleOnlyRssStub) 0.72 else 1.0

            // Penalize bare brand/store homepages on spec/comparison queries so review pages win
            val homepagePenalty = if (isSpecOrCompareQuery && isGenericHomepageUrl(hit.url)) 0.45 else 1.0

            val domainLower = extractDomain(hit.url).lowercase(Locale.ROOT)
            val authorityBoost = when {
                HIGH_AUTHORITY_DOMAINS.any { domainLower == it || domainLower.endsWith(".$it") } -> 1.15
                else -> 1.0
            }
            val lenFactor = when {
                sent.length in 40..220 -> 1.1
                sent.length < 40 -> 0.85
                else -> 0.88
            }
            score = (score.coerceAtLeast(0.05)) * lenFactor * hit.sourceWeight * authorityBoost * rssPenalty * homepagePenalty

            if (score <= 0.14 && kwSet.isNotEmpty()) return@mapIndexedNotNull null
            ScoredSentence(
                hit = hit,
                sentence = sent.trim(),
                tokens = toks,
                titleTokens = titleToks,
                effectiveEntityTag = effectiveTag,
                score = score
            )
        }.sortedByDescending { it.score }

        // Select top non-duplicate sentences with entity-balanced round-robin pass first
        val selected = mutableListOf<ScoredSentence>()
        val perUrlCount = mutableMapOf<String, Int>()
        val sourceIndexByUrl = linkedMapOf<String, WebSourceRef>()
        val lines = mutableListOf<String>()
        val todayStr = java.text.SimpleDateFormat("d MMM yyyy", Locale.US).format(java.util.Date())
        val header = "[Web Evidence • Today: $todayStr • Query: ${facets.cleanedQuery}]"
        var usedTokens = AlternativeSwipeCodec.estimateTokens(header) + 2
        val topScore = scored.firstOrNull()?.score ?: 0.0

        fun tryAdd(cand: ScoredSentence, bypassRelativeCutoff: Boolean = false): Boolean {
            if (lines.size >= maxBullets) return false
            if (sourceIndexByUrl.size >= maxSources && cand.hit.url !in sourceIndexByUrl) return false
            val currentForUrl = perUrlCount[cand.hit.url] ?: 0
            if (currentForUrl >= maxPerUrl) return false
            if (!bypassRelativeCutoff && lines.size >= 2 && topScore > 0.0 && cand.score < topScore * 0.36) {
                return false
            }
            if (selected.any { jaccardSimilarity(it.tokens, cand.tokens) > 0.52 }) return false
            // Collapse duplicate Google News comparison headlines from different outlets (max 2 similar titles)
            if (cand.hit.url.contains("news.google.com") && cand.titleTokens.size >= 3) {
                val similarTitleCount = selected
                    .map { it.hit.url to it.titleTokens }
                    .distinctBy { it.first }
                    .count { it.first != cand.hit.url && jaccardSimilarity(it.second, cand.titleTokens) > 0.58 }
                if (similarTitleCount >= 2) return false
            }

            val existingRef = sourceIndexByUrl[cand.hit.url]
            val idx = existingRef?.index ?: (sourceIndexByUrl.size + 1)
            val domain = extractDomain(cand.hit.url)
            val label = cand.hit.publisher?.takeIf { it.isNotBlank() }?.take(28)
                ?: cand.hit.title.trim().take(54).ifEmpty { domain }
            val dateSuffix = cand.hit.publishedDate?.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
            val maxBulletChars = if (safeBudget >= 1400) 400 else 320
            val clippedFact = FastBM25.sanitizeNumbersForFp16(trimToClause(cand.sentence, maxBulletChars))
            val rawBullet = "[$idx] $label ($domain$dateSuffix): $clippedFact"
            val bullet = "<source id=\"$idx\" type=\"web_excerpt\">$rawBullet</source>"
            val bulletTokens = AlternativeSwipeCodec.estimateTokens(bullet) + 1

            if (lines.isNotEmpty() && usedTokens + bulletTokens > safeBudget) {
                if (lines.size >= 4) return false
                val shorterFact = FastBM25.sanitizeNumbersForFp16(trimToClause(cand.sentence, 180))
                val shorterRaw = "[$idx] $label$dateSuffix: $shorterFact"
                val shorterBullet = "<source id=\"$idx\" type=\"web_excerpt\">$shorterRaw</source>"
                val shorterToks = AlternativeSwipeCodec.estimateTokens(shorterBullet) + 1
                if (usedTokens + shorterToks > safeBudget) return false
                lines.add(shorterBullet)
                usedTokens += shorterToks
            } else {
                lines.add(bullet)
                usedTokens += bulletTokens
            }

            selected.add(cand)
            perUrlCount[cand.hit.url] = currentForUrl + 1
            if (existingRef == null) {
                sourceIndexByUrl[cand.hit.url] = WebSourceRef(
                    index = idx,
                    title = cand.hit.title.trim().ifEmpty { label },
                    url = cand.hit.url,
                    domain = domain,
                    snippet = if (dateSuffix.isNotEmpty()) "${cand.hit.publishedDate} — $clippedFact" else clippedFact
                )
            }
            return true
        }

        // Pass 1: guarantee balanced slots per distinct sub-query entity tag (up to 2 slots each on normal+ budgets)
        val entityTags = scored.mapNotNull { it.effectiveEntityTag }.distinct()
        if (entityTags.size >= 2) {
            val quotaPerEntity = if (safeBudget >= 450 && maxSources >= 5) 2 else 1
            for (round in 0 until quotaPerEntity) {
                for (tag in entityTags) {
                    val picks = scored.filter { it.effectiveEntityTag == tag && it !in selected }
                    val pick = picks.firstOrNull { cand -> cand.hit.url !in sourceIndexByUrl } ?: picks.firstOrNull()
                    if (pick != null) tryAdd(pick, bypassRelativeCutoff = round == 0)
                }
            }
        }
        // Pass 2: fill remaining budget globally by highest score (subject to relative cutoff)
        for (cand in scored) {
            if (lines.size >= maxBullets) break
            if (cand in selected) continue
            tryAdd(cand)
        }

        if (lines.isEmpty()) {
            return SearchResultBundle(
                query = facets.cleanedQuery,
                contextBlock = "",
                sources = emptyList(),
                estimatedTokens = 0,
                scannedCandidates = rawSentences.size
            )
        }

        val block = buildString {
            append(header)
            append("\n")
            append(lines.joinToString("\n"))
        }

        return SearchResultBundle(
            query = facets.cleanedQuery,
            contextBlock = block,
            sources = sourceIndexByUrl.values.toList(),
            estimatedTokens = AlternativeSwipeCodec.estimateTokens(block),
            scannedCandidates = rawSentences.size,
            todayLabel = todayStr
        )
    }

    /**
     * Runs live zero-key web retrieval in parallel on Dispatchers.IO.
     * Gracefully returns a descriptive errorMessage when offline, blocked, or empty without crashing.
     */
    suspend fun search(
        rawPrompt: String,
        tokenBudget: Int = DEFAULT_TOKEN_BUDGET,
        deepPageFetch: Boolean = false,
        useReaderFallback: Boolean = false
    ): SearchResultBundle = withContext(Dispatchers.IO) {
        val facets = extractFacets(rawPrompt)
        if (facets.cleanedQuery.isBlank()) {
            return@withContext SearchResultBundle(
                query = "",
                contextBlock = "",
                sources = emptyList(),
                estimatedTokens = 0,
                scannedCandidates = 0,
                errorMessage = "Empty query"
            )
        }

        val failures = java.util.Collections.synchronizedList(mutableListOf<String>())
        val newsWeight = if (facets.isFreshnessQuery) 1.45 else 1.05
        val bingWeight = if (facets.isFreshnessQuery) 1.35 else 1.15
        val wikiWeight = if (facets.isFreshnessQuery) 0.72 else 1.25

        val combined = mutableListOf<RawSearchHit>()
        coroutineScope {
            val newsDef = async {
                fetchGoogleNewsRss(facets.cleanedQuery, failures, weight = newsWeight)
            }
            val bingDef = async {
                fetchBingRss(facets.cleanedQuery, failures, weight = bingWeight)
            }
            val ddgDef = async {
                fetchDuckDuckGoHitsWithFallback(facets.cleanedQuery, failures)
            }
            val iaDef = async {
                fetchDuckDuckGoInstantAnswer(facets.cleanedQuery, failures)
            }
            val wikiMainDef = async {
                if (facets.subQueries.size >= 2) {
                    emptyList()
                } else {
                    fetchWikipediaExtracts(
                        query = facets.cleanedQuery,
                        rankQuery = rawPrompt,
                        failures = failures,
                        weight = wikiWeight
                    )
                }
            }
            val subWikiDefs = facets.subQueries.take(2).map { sub ->
                async {
                    val subQueryText = sub.replace("-", " ")
                    val w = async {
                        fetchWikipediaExtracts(
                            query = subQueryText,
                            rankQuery = "$subQueryText $rawPrompt",
                            failures = failures,
                            weight = 1.28,
                            entityTag = sub
                        )
                    }
                    val b = async { fetchBingRss(subQueryText, failures, weight = 1.15, entityTag = sub) }
                    val d = async {
                        fetchDuckDuckGoHitsWithFallback(subQueryText, failures)
                            .map { it.copy(entityTag = sub, sourceWeight = it.sourceWeight + 0.12) }
                    }
                    w.await() + b.await() + d.await()
                }
            }

            combined.addAll(newsDef.await())
            combined.addAll(bingDef.await())
            combined.addAll(iaDef.await())
            combined.addAll(ddgDef.await())
            combined.addAll(wikiMainDef.await())
            subWikiDefs.forEach { combined.addAll(it.await()) }
        }

        // Relaxed fallback query if strict query returned very few hits
        if (combined.size < 3 && facets.keywords.size >= 3) {
            val coreOnly = extractCoreEntities(facets.keywords)
            val relaxed = (if (coreOnly.size >= 2) coreOnly else facets.keywords.filterNot { it.matches(Regex("^20\\d{2}$")) })
                .take(4)
                .joinToString(" ")
            if (relaxed.isNotBlank() && !relaxed.equals(facets.cleanedQuery, ignoreCase = true)) {
                coroutineScope {
                    val b = async { fetchBingRss(relaxed, failures, weight = 0.95) }
                    val w = async {
                        fetchWikipediaExtracts(
                            query = relaxed,
                            rankQuery = rawPrompt,
                            failures = failures,
                            weight = 0.96
                        )
                    }
                    combined.addAll(b.await())
                    combined.addAll(w.await())
                }
            }
        }

        // Smart readable page rescue with Google News batchexecute URL resolution + FastBM25 chunking:
        // 1) Prioritize direct non-redirect, non-homepage URLs (DDG/Bing/review domains).
        // 2) If Deep Page Fetch is ON or we still lack candidates, decode up to 2 Google News RSS wrapper URLs
        //    via the two-step batchexecute flow instead of blindly feeding news.google.com into HTML/r.jina.ai.
        val isSpecQuery = SPEC_OR_COMPARE_QUERY_PATTERN.containsMatchIn(rawPrompt) || facets.subQueries.size >= 2
        val rssStubRatio = if (combined.isNotEmpty()) {
            combined.count { it.url.contains("news.google.com") }.toFloat() / combined.size.toFloat()
        } else 0f
        val rescueTargetCount = when {
            deepPageFetch -> 3
            facets.subQueries.size >= 2 -> 3
            rssStubRatio >= 0.40f -> 2
            combined.size < 2 -> 1
            else -> 0
        }
        val diagnostics = java.util.Collections.synchronizedList(mutableListOf<String>())
        var deepPagesAttempted = 0
        var deepPagesFetched = 0

        if (rescueTargetCount > 0) {
            val baseFilter: (RawSearchHit) -> Boolean = { hit ->
                val domain = extractDomain(hit.url).lowercase(Locale.ROOT)
                isSafeHttpUrl(hit.url) &&
                    !domain.contains("wikipedia.org") &&
                    !domain.contains("reddit.com") &&
                    !NOISE_DOMAINS.any { domain == it || domain.endsWith(".$it") } &&
                    !(isSpecQuery && MARKETPLACE_DOMAINS.any { domain == it || domain.endsWith(".$it") }) &&
                    !hit.url.lowercase(Locale.ROOT).endsWith(".pdf")
            }
            val directPool = combined
                .distinctBy { it.url }
                .filter { hit ->
                    baseFilter(hit) &&
                        !hit.url.contains("news.google.com") &&
                        !(isSpecQuery && isGenericHomepageUrl(hit.url))
                }
                .sortedByDescending { hit ->
                    val domain = extractDomain(hit.url).lowercase(Locale.ROOT)
                    val isAuthority = HIGH_AUTHORITY_DOMAINS.any { domain == it || domain.endsWith(".$it") }
                    hit.sourceWeight + if (isAuthority) 0.45 else 0.0
                }

            val directCandidates = if (facets.subQueries.size >= 2 && directPool.size >= 2) {
                val perTag = directPool.groupBy { it.entityTag }
                val balanced = mutableListOf<RawSearchHit>()
                for (tag in facets.subQueries.take(2)) {
                    perTag[tag]?.firstOrNull()?.let { balanced.add(it) }
                }
                perTag[null]?.firstOrNull()?.let { balanced.add(it) }
                (balanced + directPool).distinctBy { it.url }.take(rescueTargetCount)
            } else {
                directPool.take(rescueTargetCount)
            }

            // Fill remaining slots from Google News RSS wrappers ONLY by decoding them first.
            val gnewsBackfill = if (directCandidates.size < rescueTargetCount) {
                val needed = rescueTargetCount - directCandidates.size
                combined
                    .distinctBy { it.url }
                    .filter { hit -> baseFilter(hit) && hit.url.contains("news.google.com/rss/articles/") }
                    .take(needed)
            } else {
                emptyList()
            }

            val candidates = directCandidates + gnewsBackfill
            deepPagesAttempted = candidates.size
            if (candidates.isNotEmpty()) {
                coroutineScope {
                    val fetched = candidates.map { topHit ->
                        async {
                            runCatching {
                                fetchReadablePageWithDiagnostics(
                                    url = topHit.url,
                                    query = rawPrompt,
                                    maxChunks = if (deepPageFetch) 5 else 4,
                                    useReaderFallback = useReaderFallback
                                )
                            }.getOrElse { err ->
                                DeepFetchResult(
                                    requestedUrl = topHit.url,
                                    resolvedUrl = topHit.url,
                                    httpStatus = null,
                                    extractedChars = 0,
                                    chunksKept = 0,
                                    mode = "err",
                                    text = "",
                                    error = err.javaClass.simpleName.ifEmpty { "exception" }
                                )
                            } to topHit
                        }
                    }
                    for (def in fetched) {
                        val (res, topHit) = def.await()
                        val logLine = res.toLogLine()
                        diagnostics.add(logLine)
                        logDebug(logLine)
                        if (res.text.isNotBlank()) {
                            deepPagesFetched++
                            // Replace the original stub hit so the resolved URL and BM25 body supersede the headline.
                            combined.removeAll { it.url == topHit.url }
                            combined.add(
                                RawSearchHit(
                                    title = topHit.title,
                                    url = res.resolvedUrl,
                                    snippet = res.text,
                                    sourceWeight = 1.32,
                                    publishedDate = topHit.publishedDate,
                                    publisher = topHit.publisher,
                                    entityTag = topHit.entityTag
                                )
                            )
                        }
                    }
                }
            }
        }

        val distilled = distillHits(
            query = rawPrompt,
            hits = combined,
            tokenBudget = tokenBudget
        ).copy(
            diagnostics = diagnostics.toList(),
            deepPagesFetched = deepPagesFetched,
            deepPagesAttempted = deepPagesAttempted
        )

        if (!distilled.hasEvidence) {
            val shortReason = summarizeFailures(failures)
            return@withContext distilled.copy(errorMessage = shortReason)
        }
        distilled
    }

    private fun fetchGoogleNewsRss(
        query: String,
        failures: MutableList<String>,
        weight: Double = 1.35,
        entityTag: String? = null
    ): List<RawSearchHit> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://news.google.com/rss/search?q=$encoded&hl=en-US&gl=US&ceid=US:en"
        val res = httpGet(url, BROWSER_USER_AGENT)
        val body = res.body
        if (body.isNullOrBlank()) {
            res.failureReason?.let { failures.add(it) }
            return emptyList()
        }
        return parseRssItems(body, sourceWeight = weight, isNews = true, entityTag = entityTag)
    }

    private fun fetchBingRss(
        query: String,
        failures: MutableList<String>,
        weight: Double = 1.2,
        entityTag: String? = null
    ): List<RawSearchHit> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://www.bing.com/search?q=$encoded&format=rss"
        val res = httpGet(url, BROWSER_USER_AGENT)
        val body = res.body
        if (body.isNullOrBlank()) {
            res.failureReason?.let { failures.add(it) }
            return emptyList()
        }
        return parseRssItems(body, sourceWeight = weight, isNews = false, entityTag = entityTag)
    }

    internal fun parseRssItems(
        xml: String,
        sourceWeight: Double = 1.2,
        isNews: Boolean = false,
        entityTag: String? = null
    ): List<RawSearchHit> {
        val itemRegex = Regex("""<item\b[^>]*>(.*?)</item>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        return itemRegex.findAll(xml).take(10).mapIndexedNotNull { idx, match ->
            val block = match.groupValues[1]
            val rawTitle = extractXmlTag(block, "title").orEmpty()
            val link = extractXmlTag(block, "link").orEmpty().trim()
            val rawDesc = extractXmlTag(block, "description").orEmpty()
            val rawPubDate = extractXmlTag(block, "pubDate").orEmpty()
            val publisher = extractXmlTag(block, "source")?.let { cleanWhitespace(stripHtml(it)) }

            if (!isSafeHttpUrl(link)) return@mapIndexedNotNull null
            val title = cleanWhitespace(stripHtml(rawTitle))
            val desc = cleanWhitespace(stripHtml(rawDesc))
            val snippet = when {
                isNews && (desc.isBlank() || desc.equals(title, ignoreCase = true) || desc.length < 28) -> title
                desc.isBlank() -> title
                else -> desc
            }
            if (snippet.length < 18) return@mapIndexedNotNull null
            val shortDate = formatShortRssDate(rawPubDate)
            RawSearchHit(
                title = title.ifEmpty { publisher ?: extractDomain(link) },
                url = link,
                snippet = snippet,
                sourceWeight = (sourceWeight - idx * 0.04).coerceAtLeast(0.75),
                publishedDate = shortDate,
                publisher = publisher,
                entityTag = entityTag
            )
        }.toList()
    }

    private fun extractXmlTag(block: String, tag: String): String? {
        val regex = Regex("""<$tag\b[^>]*>(.*?)</$tag>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val raw = regex.find(block)?.groupValues?.get(1)?.trim() ?: return null
        return raw.removePrefix("<![CDATA[").removeSuffix("]]>").trim()
    }

    private fun formatShortRssDate(rawPubDate: String): String? {
        // RFC 822 e.g. "Tue, 29 Dec 2026 10:15:00 GMT" -> "29 Dec 2026"
        val m = Regex("""\b(\d{1,2}\s+[A-Za-z]{3}\s+20\d{2})\b""").find(rawPubDate)
        return m?.groupValues?.get(1)
    }

    private fun summarizeFailures(failures: List<String>): String {
        if (failures.isEmpty()) return "no results"
        return when {
            failures.any { it == "rate-limited" } && failures.none { it == "offline" } -> "rate-limited"
            failures.any { it.startsWith("HTTP ") } && failures.none { it == "offline" } ->
                failures.first { it.startsWith("HTTP ") }
            failures.any { it == "timeout" } && failures.none { it == "offline" } -> "timeout"
            failures.all { it == "offline" } -> "offline"
            else -> failures.firstOrNull { it != "empty" } ?: "no results"
        }
    }

    private fun fetchDuckDuckGoHitsWithFallback(
        query: String,
        failures: MutableList<String>
    ): List<RawSearchHit> {
        val encoded = URLEncoder.encode(query, "UTF-8")

        // 1) Try DuckDuckGo Lite first (tiny ~10 KB payload, fast on mobile)
        val liteRes = httpGet("https://lite.duckduckgo.com/lite/?q=$encoded", BROWSER_USER_AGENT)
        val liteBody = liteRes.body
        if (!liteBody.isNullOrBlank()) {
            val lower = liteBody.lowercase(Locale.ROOT)
            if (lower.contains("anomaly-modal") || lower.contains("unfortunately, bots")) {
                failures.add("rate-limited")
            } else {
                val parsed = parseDuckDuckGoLiteHtml(liteBody)
                if (parsed.isNotEmpty()) return parsed
            }
        } else if (liteRes.failureReason != null) {
            failures.add(liteRes.failureReason)
        }

        // 2) Fallback to DuckDuckGo HTML endpoint
        val htmlRes = httpGet("https://html.duckduckgo.com/html/?q=$encoded", BROWSER_USER_AGENT)
        val htmlBody = htmlRes.body
        if (!htmlBody.isNullOrBlank()) {
            val lower = htmlBody.lowercase(Locale.ROOT)
            if (lower.contains("anomaly-modal") || lower.contains("unfortunately, bots")) {
                failures.add("rate-limited")
                return emptyList()
            }
            return parseDuckDuckGoHtml(htmlBody)
        } else if (htmlRes.failureReason != null) {
            failures.add(htmlRes.failureReason)
        }
        return emptyList()
    }

    internal fun parseDuckDuckGoLiteHtml(html: String): List<RawSearchHit> {
        val anchorRegex = Regex("""<a\b([^>]*)>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val snippetRegex = Regex(
            """<td\b[^>]*class\s*=\s*["'][^"']*result-snippet[^"']*["'][^>]*>(.*?)</td>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val links = anchorRegex.findAll(html).mapNotNull { m ->
            val attrs = m.groupValues[1]
            val cls = extractHtmlAttribute(attrs, "class").orEmpty()
            if (!cls.contains("result-link", ignoreCase = true)) return@mapNotNull null
            val rawHref = decodeHtmlEntities(extractHtmlAttribute(attrs, "href").orEmpty())
            val resolvedUrl = unwrapDuckDuckGoUrl(rawHref)
            if (!isSafeHttpUrl(resolvedUrl)) return@mapNotNull null
            val title = cleanWhitespace(stripHtml(m.groupValues[2]))
            if (title.isEmpty()) return@mapNotNull null
            resolvedUrl to title
        }.take(6).toList()

        val snippets = snippetRegex.findAll(html)
            .take(6)
            .map { cleanWhitespace(stripHtml(it.groupValues[1])) }
            .toList()

        return links.mapIndexedNotNull { idx, (url, title) ->
            val snippet = snippets.getOrNull(idx).orEmpty()
            if (snippet.isEmpty()) return@mapIndexedNotNull null
            RawSearchHit(
                title = title,
                url = url,
                snippet = snippet,
                sourceWeight = 1.08 - (idx * 0.04)
            )
        }
    }

    internal fun parseDuckDuckGoHtml(html: String): List<RawSearchHit> {
        val anchorRegex = Regex("""<a\b([^>]*)>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val snippetRegex = Regex(
            """<(?:a|div)\b[^>]*class\s*=\s*["'][^"']*result__snippet[^"']*["'][^>]*>(.*?)</(?:a|div)>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val links = anchorRegex.findAll(html).mapNotNull { m ->
            val attrs = m.groupValues[1]
            val cls = extractHtmlAttribute(attrs, "class").orEmpty()
            if (!cls.contains("result__a", ignoreCase = true)) return@mapNotNull null
            val rawHref = decodeHtmlEntities(extractHtmlAttribute(attrs, "href").orEmpty())
            val resolvedUrl = unwrapDuckDuckGoUrl(rawHref)
            if (!isSafeHttpUrl(resolvedUrl)) return@mapNotNull null
            val title = cleanWhitespace(stripHtml(m.groupValues[2]))
            if (title.isEmpty()) return@mapNotNull null
            resolvedUrl to title
        }.take(6).toList()

        val snippets = snippetRegex.findAll(html)
            .take(6)
            .map { cleanWhitespace(stripHtml(it.groupValues[1])) }
            .toList()

        return links.mapIndexedNotNull { idx, (url, title) ->
            val snippet = snippets.getOrNull(idx).orEmpty()
            if (snippet.isEmpty()) return@mapIndexedNotNull null
            RawSearchHit(
                title = title,
                url = url,
                snippet = snippet,
                sourceWeight = 1.08 - (idx * 0.04)
            )
        }
    }

    private fun extractHtmlAttribute(attrs: String, name: String): String? {
        val regex = Regex("""(?:^|\s)$name\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""", RegexOption.IGNORE_CASE)
        val match = regex.find(attrs) ?: return null
        return match.groupValues[1].ifEmpty {
            match.groupValues[2].ifEmpty { match.groupValues[3] }
        }
    }

    private fun fetchDuckDuckGoInstantAnswer(
        query: String,
        failures: MutableList<String>
    ): List<RawSearchHit> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val res = httpGet(
            "https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1",
            BROWSER_USER_AGENT
        )
        val body = res.body
        if (body.isNullOrBlank()) {
            res.failureReason?.let { failures.add(it) }
            return emptyList()
        }
        return runCatching { parseDuckDuckGoInstantAnswerJson(body) }
            .getOrDefault(emptyList())
    }

    internal fun parseDuckDuckGoInstantAnswerJson(body: String): List<RawSearchHit> {
        val obj = JSONObject(body)
        val hits = mutableListOf<RawSearchHit>()
        val absText = obj.optString("AbstractText", "").trim()
        val absUrl = obj.optString("AbstractURL", "").trim()
        val heading = obj.optString("Heading", "").trim()
        if (absText.isNotEmpty() && isSafeHttpUrl(absUrl)) {
            hits.add(
                RawSearchHit(
                    title = heading.ifEmpty { extractDomain(absUrl) },
                    url = absUrl,
                    snippet = absText,
                    sourceWeight = 1.25
                )
            )
        }
        val answer = obj.optString("Answer", "").trim()
        if (answer.isNotEmpty() && absUrl.isNotEmpty() && isSafeHttpUrl(absUrl)) {
            hits.add(
                RawSearchHit(
                    title = heading.ifEmpty { "Direct Answer" },
                    url = absUrl,
                    snippet = answer,
                    sourceWeight = 1.3
                )
            )
        }
        // Fallback to RelatedTopics when AbstractText is empty (common on broad queries)
        val related = obj.optJSONArray("RelatedTopics")
        if (related != null && hits.size < 3) {
            for (i in 0 until related.length()) {
                if (hits.size >= 4) break
                val item = related.optJSONObject(i) ?: continue
                val text = item.optString("Text", "").trim()
                val firstUrl = item.optString("FirstURL", "").trim()
                if (text.isNotEmpty() && isSafeHttpUrl(firstUrl)) {
                    hits.add(
                        RawSearchHit(
                            title = text.substringBefore(" - ").take(48).ifEmpty { extractDomain(firstUrl) },
                            url = firstUrl,
                            snippet = text,
                            sourceWeight = 1.0
                        )
                    )
                }
            }
        }
        return hits
    }

    private fun fetchWikipediaExtracts(
        query: String,
        rankQuery: String = query,
        failures: MutableList<String>,
        weight: Double = 1.15,
        entityTag: String? = null
    ): List<RawSearchHit> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        // Fetch full plain-text article (no exintro=1!) so Plot/Specs/Battery/Price sections are scored by FastBM25.
        val apiUrl = "https://en.wikipedia.org/w/api.php?action=query&generator=search&gsrsearch=$encoded" +
            "&gsrlimit=3&prop=extracts|info&inprop=url&explaintext=1&exchars=8000&format=json"
        val res = httpGet(apiUrl, WIKI_USER_AGENT)
        val body = res.body
        if (body.isNullOrBlank()) {
            res.failureReason?.let { failures.add(it) }
            return emptyList()
        }
        val hits = runCatching { parseWikipediaExtractsJson(body, weight = weight, entityTag = entityTag) }
            .getOrDefault(emptyList())
        return hits.map { hit ->
            val sanitized = FastBM25.sanitizeNumbersForFp16(hit.snippet)
            val distilledSnippet = if (sanitized.length > 900) {
                FastBM25.selectTopChunks(
                    text = sanitized,
                    query = rankQuery,
                    maxChunks = 4,
                    windowChars = 600,
                    overlapChars = 120
                ).joinToString(" ")
            } else {
                sanitized
            }
            hit.copy(snippet = distilledSnippet)
        }
    }

    internal fun parseWikipediaExtractsJson(
        body: String,
        weight: Double = 1.15,
        entityTag: String? = null
    ): List<RawSearchHit> {
        val root = JSONObject(body)
        val pages = root.optJSONObject("query")?.optJSONObject("pages") ?: return emptyList()
        val out = mutableListOf<RawSearchHit>()
        val keys = pages.keys()
        while (keys.hasNext()) {
            val page = pages.optJSONObject(keys.next()) ?: continue
            val title = page.optString("title", "").trim()
            val url = page.optString("fullurl", "").trim()
            val extract = page.optString("extract", "").trim()
            if (title.isNotEmpty() && extract.isNotEmpty() && isSafeHttpUrl(url)) {
                out.add(
                    RawSearchHit(
                        title = title,
                        url = url,
                        snippet = extract,
                        sourceWeight = weight,
                        entityTag = entityTag
                    )
                )
            }
        }
        return out
    }

    private fun fetchReadablePageWithDiagnostics(
        url: String,
        query: String,
        maxChunks: Int = 4,
        useReaderFallback: Boolean = false
    ): DeepFetchResult {
        var resolvedUrl = url
        var decodeStatus: Int? = null
        var decodeErr: String? = null

        if (url.contains("news.google.com/rss/articles/") || url.contains("news.google.com/articles/")) {
            val decoded = resolveGoogleNewsUrl(url)
            resolvedUrl = decoded.first
            decodeStatus = decoded.second
            decodeErr = decoded.third
            if (resolvedUrl.contains("news.google.com")) {
                return DeepFetchResult(
                    requestedUrl = url,
                    resolvedUrl = resolvedUrl,
                    httpStatus = decodeStatus,
                    extractedChars = 0,
                    chunksKept = 0,
                    mode = "gnews_decode_failed",
                    text = "",
                    error = decodeErr ?: "redirect_unresolved"
                )
            }
        }

        val directRes = httpGet(
            urlStr = resolvedUrl,
            userAgent = BROWSER_USER_AGENT,
            connectTimeoutMs = PAGE_CONNECT_TIMEOUT_MS,
            readTimeoutMs = PAGE_READ_TIMEOUT_MS,
            maxBytes = MAX_PAGE_FETCH_BYTES
        )
        val effectiveUrl = directRes.finalUrl?.takeIf { isSafeHttpUrl(it) } ?: resolvedUrl
        val directExtracted = if (!directRes.body.isNullOrBlank()) extractReadableHtmlBody(directRes.body) else ""
        var rawBody = directExtracted
        var httpStatus = directRes.statusCode
        var mode = if (directExtracted.length >= 220) "direct" else "direct_thin"
        var err = directRes.failureReason

        if (rawBody.length < 220 && useReaderFallback && isSafeHttpUrl(effectiveUrl)) {
            val jinaRes = fetchJinaReaderText(effectiveUrl)
            if (jinaRes.first.length > rawBody.length) {
                rawBody = jinaRes.first
                httpStatus = jinaRes.second ?: httpStatus
                mode = "jina"
                err = jinaRes.third
            } else {
                mode = "jina_failed"
                err = jinaRes.third ?: err
            }
        }

        if (rawBody.isBlank()) {
            return DeepFetchResult(
                requestedUrl = url,
                resolvedUrl = effectiveUrl,
                httpStatus = httpStatus ?: decodeStatus,
                extractedChars = 0,
                chunksKept = 0,
                mode = mode,
                text = "",
                error = err ?: decodeErr ?: "empty_body"
            )
        }

        val sanitized = FastBM25.sanitizeNumbersForFp16(rawBody)
        val selectedChunks = if (sanitized.length > 700) {
            FastBM25.selectTopChunks(
                text = sanitized,
                query = query,
                maxChunks = maxChunks,
                windowChars = 600,
                overlapChars = 120
            )
        } else {
            listOf(sanitized)
        }
        return DeepFetchResult(
            requestedUrl = url,
            resolvedUrl = effectiveUrl,
            httpStatus = httpStatus ?: decodeStatus,
            extractedChars = rawBody.length,
            chunksKept = selectedChunks.size,
            mode = mode,
            text = selectedChunks.joinToString(" "),
            error = err
        )
    }

    internal fun extractGoogleNewsArticleId(url: String): String? =
        Regex("""news\.google\.com/(?:rss/)?articles/([A-Za-z0-9_\-]+)""")
            .find(url)?.groupValues?.get(1)

    internal fun parseGoogleNewsDecodeParams(html: String): Triple<String, String, String>? {
        val id = Regex("""data-n-a-id\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1) ?: return null
        val ts = Regex("""data-n-a-ts\s*=\s*["'](\d+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1) ?: return null
        val sg = Regex("""data-n-a-sg\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1) ?: return null
        return Triple(id, ts, sg)
    }

    internal fun parseBatchExecuteDecodedUrl(body: String): String? {
        val unescaped = body.replace("\\\"", "\"").replace("\\/", "/")
        val match = Regex("""\["garturlres"\s*,\s*"(https?://[^"]+)"""").find(unescaped)
            ?: Regex("""garturlres.*?["'](https?://[^"'\s\\]+)""").find(unescaped)
        val url = match?.groupValues?.get(1)?.replace("\\u003d", "=")?.replace("\\u0026", "&")
        return url?.takeIf { isSafeHttpUrl(it) && !it.contains("news.google.com") }
    }

    /**
     * Two-step Google News RSS wrapper decoder (2024+ format):
     * 1) GET https://news.google.com/articles/<id> to obtain data-n-a-id/ts/sg.
     * 2) POST https://news.google.com/_/DotsSplashUi/data/batchexecute to get the real publisher URL.
     */
    private fun resolveGoogleNewsUrl(rssUrl: String): Triple<String, Int?, String?> {
        val articleId = extractGoogleNewsArticleId(rssUrl) ?: return Triple(rssUrl, null, "no_article_id")
        val pageRes = httpGet(
            urlStr = "https://news.google.com/articles/$articleId?hl=en-US&gl=US&ceid=US:en",
            userAgent = BROWSER_USER_AGENT,
            connectTimeoutMs = 2200,
            readTimeoutMs = 2800
        )
        val landed = pageRes.finalUrl
        if (!landed.isNullOrBlank() && isSafeHttpUrl(landed) && !landed.contains("news.google.com")) {
            return Triple(landed, pageRes.statusCode, null)
        }
        val html = pageRes.body ?: return Triple(rssUrl, pageRes.statusCode, pageRes.failureReason ?: "gnews_html_empty")
        val (id, ts, sg) = parseGoogleNewsDecodeParams(html)
            ?: return Triple(rssUrl, pageRes.statusCode, "gnews_missing_params")

        val payloadInner = "[\"garturlreq\",[[\"X\",\"X\",[\"X\",\"X\"],null,null,1,1,\"US:en\",null,1,null,null,null,null,null,0,1],\"X\",\"X\",1,[1,1,1],1,1,null,0,0,null,0],\"$id\",$ts,\"$sg\"]"
        val escapedInner = JSONObject.quote(payloadInner)
        val formBody = "f.req=" + URLEncoder.encode("[[[\"Fbv4je\",$escapedInner]]]", "UTF-8")

        val postRes = httpPostForm(
            urlStr = "https://news.google.com/_/DotsSplashUi/data/batchexecute",
            formBody = formBody,
            userAgent = BROWSER_USER_AGENT,
            connectTimeoutMs = 2200,
            readTimeoutMs = 2800
        )
        val decoded = postRes.body?.let { parseBatchExecuteDecodedUrl(it) }
        return if (!decoded.isNullOrBlank()) {
            Triple(decoded, postRes.statusCode, null)
        } else {
            Triple(rssUrl, postRes.statusCode ?: pageRes.statusCode, postRes.failureReason ?: "batchexecute_parse_miss")
        }
    }

    internal fun isGenericHomepageUrl(url: String): Boolean = runCatching {
        val path = URI(url).path.orEmpty().trim('/')
        if (path.isEmpty()) return@runCatching true
        val segments = path.split('/').filter { it.isNotEmpty() }
        // Single locale segment like /en, /en-us, /id, /us, /en-id
        segments.size == 1 && segments[0].matches(Regex("""^[a-z]{2}(?:-[a-z]{2})?$""", RegexOption.IGNORE_CASE))
    }.getOrDefault(false)

    private fun logDebug(message: String) {
        runCatching { android.util.Log.d("MicroWebSearch", message) }
    }

    internal fun extractReadableHtmlBody(html: String): String {
        val withoutNoise = html
            .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<script[^>]*>.*$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<style[^>]*>.*$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<(?:nav|header|footer|aside|noscript|svg|form)[^>]*>.*?</(?:nav|header|footer|aside|noscript|svg|form)>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")

        // Focus on <article> or <main> when present and substantial to drop sidebar/footer noise.
        val focusedHtml = Regex("<article\\b[^>]*>(.*?)</article>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(withoutNoise)
            .map { it.groupValues[1] }
            .maxByOrNull { it.length }
            ?.takeIf { it.length >= 600 }
            ?: Regex("<main\\b[^>]*>(.*?)</main>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(withoutNoise)?.groupValues?.get(1)
                ?.takeIf { it.length >= 600 }
            ?: withoutNoise

        val rowRegex = Regex("<tr[^>]*>(.*?)</tr>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val cellRegex = Regex("<(?:td|th)[^>]*>(.*?)</(?:td|th)>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val tableRows = rowRegex.findAll(focusedHtml).mapNotNull { rowMatch ->
            val cells = cellRegex.findAll(rowMatch.groupValues[1])
                .map { cleanWhitespace(stripHtml(it.groupValues[1])) }
                .filter { it.isNotBlank() }
                .toList()
            if (cells.size >= 2) {
                val joined = "${cells[0]}: ${cells.drop(1).joinToString(" | ")}"
                joined.takeIf { it.length in 16..520 }
            } else {
                cells.firstOrNull()?.takeIf { it.length in 24..520 }
            }
        }.filterNot { row ->
            val lower = row.lowercase(Locale.ROOT)
            BOILERPLATE_MARKERS.any { lower.contains(it) }
        }.take(50).toList()

        val withoutTables = rowRegex.replace(focusedHtml, " ")
        val blocks = Regex("<(?:p|li|h[1-4])[^>]*>(.*?)</(?:p|li|h[1-4])>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(withoutTables)
            .map { cleanWhitespace(stripHtml(it.groupValues[1])) }
            .filter { it.length in 24..520 }
            .filterNot { block ->
                val lower = block.lowercase(Locale.ROOT)
                BOILERPLATE_MARKERS.any { lower.contains(it) }
            }
            .take(80)
            .toList()

        return (blocks + tableRows).joinToString(". ")
    }

    private fun fetchJinaReaderText(targetUrl: String): Triple<String, Int?, String?> {
        val proxyUrl = "https://r.jina.ai/$targetUrl"
        val res = httpGet(
            urlStr = proxyUrl,
            userAgent = WIKI_USER_AGENT,
            connectTimeoutMs = 2500,
            readTimeoutMs = 3500,
            maxBytes = MAX_PAGE_FETCH_BYTES,
            extraHeaders = mapOf(
                "Accept" to "text/plain",
                "X-Timeout" to "3"
            )
        )
        val body = res.body ?: return Triple("", res.statusCode, res.failureReason ?: "jina_empty")
        val cleaned = body.lines()
            .map { it.trim() }
            .filterNot { line ->
                line.isEmpty() ||
                    line.startsWith("URL Source:") ||
                    line.startsWith("Markdown Content:") ||
                    line.startsWith("![") ||
                    BOILERPLATE_MARKERS.any { line.lowercase(Locale.ROOT).contains(it) }
            }
            .joinToString(" ")
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
            .take(16000)
        return Triple(cleaned, res.statusCode, null)
    }

    private fun httpPostForm(
        urlStr: String,
        formBody: String,
        userAgent: String,
        connectTimeoutMs: Int = 2200,
        readTimeoutMs: Int = 2800
    ): HttpFetchResult {
        if (!isSafeHttpUrl(urlStr)) return HttpFetchResult(failureReason = "blocked url")
        val conn = runCatching { URL(urlStr).openConnection() as? HttpURLConnection }
            .getOrElse { return HttpFetchResult(failureReason = "offline") }
            ?: return HttpFetchResult(failureReason = "offline")
        return try {
            val bytes = formBody.toByteArray(StandardCharsets.UTF_8)
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", userAgent)
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
            conn.setRequestProperty("Content-Length", bytes.size.toString())
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            if (code == 202 || code == 429) {
                return HttpFetchResult(statusCode = code, failureReason = "rate-limited", finalUrl = conn.url?.toString())
            }
            if (code !in 200..299) {
                return HttpFetchResult(statusCode = code, failureReason = "HTTP $code", finalUrl = conn.url?.toString())
            }
            val text = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                var total = 0
                while (total < MAX_FETCH_BYTES) {
                    val read = input.read(buf, 0, minOf(buf.size, MAX_FETCH_BYTES - total))
                    if (read <= 0) break
                    out.write(buf, 0, read)
                    total += read
                }
                String(out.toByteArray(), StandardCharsets.UTF_8)
            }
            HttpFetchResult(body = text, statusCode = code, finalUrl = conn.url?.toString())
        } catch (_: java.net.SocketTimeoutException) {
            HttpFetchResult(failureReason = "timeout")
        } catch (e: Exception) {
            HttpFetchResult(failureReason = e.javaClass.simpleName.ifEmpty { "network error" })
        } finally {
            conn.disconnect()
        }
    }

    private fun httpGet(
        urlStr: String,
        userAgent: String,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
        maxBytes: Int = MAX_FETCH_BYTES,
        extraHeaders: Map<String, String> = emptyMap()
    ): HttpFetchResult {
        if (!isSafeHttpUrl(urlStr)) return HttpFetchResult(failureReason = "blocked url")
        val conn = runCatching { URL(urlStr).openConnection() as? HttpURLConnection }
            .getOrElse { return HttpFetchResult(failureReason = "offline") }
            ?: return HttpFetchResult(failureReason = "offline")
        return try {
            conn.requestMethod = "GET"
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", userAgent)
            conn.setRequestProperty("Accept", extraHeaders["Accept"] ?: "text/html,application/json;q=0.9,*/*;q=0.8")
            conn.setRequestProperty("Accept-Language", "en-US,en;q=0.8")
            for ((k, v) in extraHeaders) {
                if (!k.equals("Accept", ignoreCase = true)) conn.setRequestProperty(k, v)
            }
            val code = conn.responseCode
            val landed = conn.url?.toString()
            if (code == 202 || code == 429) {
                return HttpFetchResult(statusCode = code, failureReason = "rate-limited", finalUrl = landed)
            }
            if (code !in 200..299) {
                return HttpFetchResult(statusCode = code, failureReason = "HTTP $code", finalUrl = landed)
            }
            val text = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                var total = 0
                while (total < maxBytes) {
                    val read = input.read(buf, 0, minOf(buf.size, maxBytes - total))
                    if (read <= 0) break
                    out.write(buf, 0, read)
                    total += read
                }
                String(out.toByteArray(), StandardCharsets.UTF_8)
            }
            HttpFetchResult(body = text, statusCode = code, finalUrl = landed)
        } catch (_: java.net.UnknownHostException) {
            HttpFetchResult(failureReason = "offline")
        } catch (_: java.net.ConnectException) {
            HttpFetchResult(failureReason = "offline")
        } catch (_: java.net.SocketTimeoutException) {
            HttpFetchResult(failureReason = "timeout")
        } catch (e: Exception) {
            HttpFetchResult(failureReason = e.javaClass.simpleName.ifEmpty { "network error" })
        } finally {
            conn.disconnect()
        }
    }

    internal fun unwrapDuckDuckGoUrl(rawHref: String): String {
        val href = rawHref.trim()
        if (href.startsWith("http://") || href.startsWith("https://")) {
            return if (href.contains("uddg=")) {
                val uddg = Regex("[?&]uddg=([^&]+)").find(href)?.groupValues?.get(1)
                if (uddg != null) runCatching { URLDecoder.decode(uddg, "UTF-8") }.getOrDefault(href) else href
            } else href
        }
        if (href.startsWith("//duckduckgo.com/l/?") || href.startsWith("/l/?")) {
            val uddg = Regex("[?&]uddg=([^&]+)").find(href)?.groupValues?.get(1)
            if (uddg != null) {
                return runCatching { URLDecoder.decode(uddg, "UTF-8") }.getOrDefault("")
            }
        }
        if (href.startsWith("//")) return "https:$href"
        return href
    }

    fun isSafeHttpUrl(url: String): Boolean {
        val lower = url.trim().lowercase(Locale.ROOT)
        return lower.startsWith("http://") || lower.startsWith("https://")
    }

    fun extractDomain(url: String): String =
        runCatching {
            val host = URI(url).host.orEmpty()
            host.removePrefix("www.").ifEmpty { "web" }
        }.getOrDefault("web")

    internal fun stripHtml(raw: String): String {
        val noTags = raw.replace(Regex("<[^>]+>"), " ")
        return decodeHtmlEntities(noTags)
    }

    private fun decodeHtmlEntities(text: String): String = text
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
        .replace("&#x27;", "'")
        .replace(Regex("&#(\\d+);")) { m ->
            val code = m.groupValues[1].toIntOrNull()
            if (code != null && code in 32..126) code.toChar().toString() else " "
        }

    private fun cleanWhitespace(text: String): String =
        text.replace(Regex("\\s+"), " ").trim()

    internal fun splitIntoSentences(text: String): List<String> =
        text.split(Regex("(?<=[.!?])\\s+"))
            .map { it.trim() }
            .filter { it.isNotBlank() }

    private fun trimToClause(text: String, maxChars: Int): String {
        val clean = cleanWhitespace(text)
        if (clean.length <= maxChars) return clean
        val cut = clean.take(maxChars)
        val lastSpace = cut.lastIndexOf(' ')
        return (if (lastSpace > maxChars / 2) cut.take(lastSpace) else cut).trimEnd(',', ';', ':', ' ') + "…"
    }

    private fun tokenizeContent(text: String): Set<String> =
        text.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 2 && it !in STOP_WORDS }
            .toSet()

    internal fun jaccardSimilarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val inter = a.intersect(b).size.toDouble()
        val union = (a.size + b.size - inter).coerceAtLeast(1.0)
        return inter / union
    }
}
