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
    private const val CONNECT_TIMEOUT_MS = 6000
    private const val READ_TIMEOUT_MS = 7500
    private const val MAX_FETCH_BYTES = 256 * 1024
    private const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
    private const val WIKI_USER_AGENT =
        "AgniteRT/1.0 (Android on-device LLM assistant; https://github.com/agnite-rt)"

    private data class HttpFetchResult(
        val body: String? = null,
        val statusCode: Int? = null,
        val failureReason: String? = null
    )

    private val STOP_WORDS = setOf(
        "the", "a", "an", "and", "or", "but", "in", "on", "at", "to", "for", "of", "with", "by",
        "from", "as", "is", "was", "are", "were", "be", "been", "being", "it", "its", "this",
        "that", "these", "those", "what", "which", "who", "whom", "whose", "where", "when", "why",
        "how", "hows", "whats", "whys", "whos", "can", "could", "should", "would", "do", "does",
        "did", "have", "has", "had", "tell", "me", "about", "please", "find", "search", "web",
        "lookup", "latest", "current", "explain", "give", "summary", "summarize", "compare", "vs",
        "versus", "you", "your", "my", "some", "any", "into", "over", "after", "before", "between",
        "under", "again", "then", "just", "only", "very", "more", "most", "much", "many", "also",
        "like", "know", "want", "alright", "okay", "ok", "next", "question", "another", "hey",
        "hi", "hello", "well", "now", "so", "story", "history", "really", "actually", "going",
        "got", "get", "getting", "make", "makes", "up", "happening", "happened", "deal", "matter",
        "wrong", "stuff", "things", "time", "people", "think", "feel", "saying", "seriously",
        "literally", "basically", "honestly", "earth", "hell", "heck", "damn", "dammit", "crap",
        "fuck", "fucking", "shit", "wtf", "freaking", "bloody"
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

    private val BOILERPLATE_MARKERS = listOf(
        "accept cookies", "cookie policy", "privacy policy", "terms of service", "terms of use",
        "sign up", "log in", "subscribe", "newsletter", "all rights reserved", "javascript",
        "click here", "read more about our", "skip to content", "enable cookies", "copyright",
        "advertisement", "sponsored content", "manage preferences"
    )

    private val HIGH_AUTHORITY_DOMAINS = setOf(
        "reuters.com", "apnews.com", "bbc.com", "bbc.co.uk", "npr.org", "bloomberg.com",
        "cnbc.com", "ft.com", "wsj.com", "theverge.com", "arstechnica.com", "tomshardware.com",
        "anandtech.com", "techpowerup.com", "nasa.gov", "space.com", "timeanddate.com",
        "myanimelist.net", "anilist.co", "animenewsnetwork.com", "ign.com", "rottentomatoes.com",
        "metacritic.com", "reddit.com", "wikipedia.org"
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
        val score: Double
    )

    data class SearchResultBundle(
        val query: String,
        val contextBlock: String,
        val sources: List<WebSourceRef>,
        val estimatedTokens: Int,
        val scannedCandidates: Int,
        val errorMessage: String? = null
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
        val versionRegex = Regex("""\b([a-zA-Z]{2,})\s+(\d{1,2})\b""")
        val versionTokens = versionRegex.findAll(stripped)
            .map { "${it.groupValues[1].lowercase(Locale.ROOT)}-${it.groupValues[2]}" }
            .distinct()
            .toList()

        val numbers = Regex("\\b\\d+(?:[.,]\\d+)?[a-zA-Z%]*\\b")
            .findAll(stripped)
            .map { it.value.lowercase(Locale.ROOT) }
            .toSet()

        val alphaWords = stripped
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

    private fun detectSubQueries(prompt: String, versionTokens: List<String>): List<String> {
        // Explicit versioned pairs like "gpt 1 and gpt 2" -> ["gpt-1", "gpt-2"]
        if (versionTokens.size in 2..3) {
            return versionTokens.take(2)
        }
        // "compare X and Y" / "X vs Y" / "story of X and Y"
        val pairMatch = Regex(
            """\b(?:compare|difference between|story of|history of)?\s*([a-zA-Z0-9][a-zA-Z0-9\s\-]{1,28}?)\s+(?:vs\.?|versus|and)\s+([a-zA-Z0-9][a-zA-Z0-9\s\-]{1,28}?)(?:[?.!,]|$)""",
            RegexOption.IGNORE_CASE
        ).find(prompt) ?: return emptyList()

        val left = cleanSubEntity(pairMatch.groupValues[1])
        val right = cleanSubEntity(pairMatch.groupValues[2])
        if (left.isBlank() || right.isBlank() || left.equals(right, ignoreCase = true)) return emptyList()
        if (left.split(" ").size > 4 || right.split(" ").size > 4) return emptyList()
        return listOf(left, right)
    }

    private fun cleanSubEntity(raw: String): String {
        val words = raw.trim().lowercase(Locale.ROOT)
            .split(Regex("\\s+"))
            .dropWhile { it in STOP_WORDS }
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
        maxSources: Int = 8
    ): SearchResultBundle {
        val safeBudget = tokenBudget.coerceIn(120, 1200)
        val facets = extractFacets(query)
        val validHits = hits.filter { isSafeHttpUrl(it.url) && it.snippet.isNotBlank() }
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

            var score = 0.0
            var matchedKw = 0
            for (k in kwSet) {
                val baseKey = k.replace("-", " ")
                if (k in toks) {
                    val df = (docFreq[k] ?: 1).toDouble()
                    val idf = ln((docCount + 1.0) / (df + 0.5)) + 0.6
                    score += idf * 1.4
                    matchedKw++
                } else if (lower.contains(k) || lower.contains(baseKey)) {
                    score += 0.8
                    matchedKw++
                }
                if (titleLower.contains(k) || titleLower.contains(baseKey)) score += 0.55
            }

            if (kwSet.isNotEmpty()) {
                val coverage = matchedKw.toDouble() / kwSet.size.toDouble()
                score += coverage * 2.0
            }

            for (phrase in facets.phrases) {
                if (combinedLower.contains(phrase)) score += 3.2
            }
            for (bg in facets.bigrams) {
                if (combinedLower.contains(bg)) score += 1.7
            }
            if (facets.numbers.isNotEmpty()) {
                for (num in facets.numbers) {
                    if (combinedLower.contains(num)) score += 1.6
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
            if (Regex("\\$\\d|\\b(19|20)\\d{2}\\b|\\d+\\s*(%|gb|mb|tb|ghz|mhz|nm|km|mi|kg|ms|s|w|hz|fps|tok|billion|million)\\b", RegexOption.IGNORE_CASE)
                    .containsMatchIn(sent)
            ) {
                score += 0.8
            }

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
            score = (score.coerceAtLeast(0.05)) * lenFactor * hit.sourceWeight * authorityBoost

            if (score <= 0.12 && kwSet.isNotEmpty()) return@mapIndexedNotNull null
            ScoredSentence(
                hit = hit,
                sentence = sent.trim(),
                tokens = toks,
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

        fun tryAdd(cand: ScoredSentence): Boolean {
            if (lines.size >= 12) return false
            if (sourceIndexByUrl.size >= maxSources && cand.hit.url !in sourceIndexByUrl) return false
            val currentForUrl = perUrlCount[cand.hit.url] ?: 0
            if (currentForUrl >= 3) return false
            if (selected.any { jaccardSimilarity(it.tokens, cand.tokens) > 0.52 }) return false

            val existingRef = sourceIndexByUrl[cand.hit.url]
            val idx = existingRef?.index ?: (sourceIndexByUrl.size + 1)
            val domain = extractDomain(cand.hit.url)
            val label = cand.hit.publisher?.takeIf { it.isNotBlank() }?.take(28)
                ?: cand.hit.title.trim().take(54).ifEmpty { domain }
            val dateSuffix = cand.hit.publishedDate?.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
            val clippedFact = trimToClause(cand.sentence, 320)
            val bullet = "[$idx] $label ($domain$dateSuffix): $clippedFact"
            val bulletTokens = AlternativeSwipeCodec.estimateTokens(bullet) + 1

            if (lines.isNotEmpty() && usedTokens + bulletTokens > safeBudget) {
                if (lines.size >= 4) return false
                val shorterFact = trimToClause(cand.sentence, 180)
                val shorterBullet = "[$idx] $label$dateSuffix: $shorterFact"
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

        // Pass 1: guarantee at least 1 top bullet per distinct sub-query entity tag
        val entityTags = scored.mapNotNull { it.hit.entityTag }.distinct()
        if (entityTags.size >= 2) {
            for (tag in entityTags) {
                scored.firstOrNull { it.hit.entityTag == tag }?.let { tryAdd(it) }
            }
        }
        // Pass 2: fill remaining budget globally by highest score
        for (cand in scored) {
            if (lines.size >= 12) break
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
            scannedCandidates = rawSentences.size
        )
    }

    /**
     * Runs live zero-key web retrieval in parallel on Dispatchers.IO.
     * Gracefully returns a descriptive errorMessage when offline, blocked, or empty without crashing.
     */
    suspend fun search(
        rawPrompt: String,
        tokenBudget: Int = DEFAULT_TOKEN_BUDGET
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
        val wikiWeight = if (facets.isFreshnessQuery) 0.55 else 1.22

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
                    // Multi-entity split: fetch each entity separately so GPT-1 & GPT-2 both get hits
                    emptyList()
                } else {
                    fetchWikipediaExtracts(facets.cleanedQuery, failures, weight = wikiWeight)
                }
            }
            val subWikiDefs = facets.subQueries.take(2).map { sub ->
                async {
                    val w = fetchWikipediaExtracts(sub.replace("-", " "), failures, weight = 1.25, entityTag = sub)
                    val b = fetchBingRss(sub.replace("-", " "), failures, weight = 1.1, entityTag = sub)
                    w + b
                }
            }

            combined.addAll(newsDef.await())
            combined.addAll(bingDef.await())
            combined.addAll(iaDef.await())
            combined.addAll(ddgDef.await())
            combined.addAll(wikiMainDef.await())
            subWikiDefs.forEach { combined.addAll(it.await()) }
        }

        // Optional top-1 readable page rescue if snippets are sparse
        if (combined.size < 2) {
            val topUrl = combined.firstOrNull {
                isSafeHttpUrl(it.url) &&
                    !it.url.contains("news.google.com") &&
                    !it.url.lowercase(Locale.ROOT).endsWith(".pdf")
            }
            if (topUrl != null) {
                val rescuedText = runCatching { fetchReadablePageText(topUrl.url) }.getOrNull()
                if (!rescuedText.isNullOrBlank()) {
                    combined.add(
                        RawSearchHit(
                            title = topUrl.title,
                            url = topUrl.url,
                            snippet = rescuedText,
                            sourceWeight = 1.05,
                            entityTag = topUrl.entityTag
                        )
                    )
                }
            }
        }

        val distilled = distillHits(
            query = rawPrompt,
            hits = combined,
            tokenBudget = tokenBudget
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
        failures: MutableList<String>,
        weight: Double = 1.15,
        entityTag: String? = null
    ): List<RawSearchHit> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val apiUrl = "https://en.wikipedia.org/w/api.php?action=query&generator=search&gsrsearch=$encoded" +
            "&gsrlimit=3&prop=extracts|info&inprop=url&exintro=1&explaintext=1&exchars=1400&format=json"
        val res = httpGet(apiUrl, WIKI_USER_AGENT)
        val body = res.body
        if (body.isNullOrBlank()) {
            res.failureReason?.let { failures.add(it) }
            return emptyList()
        }
        return runCatching { parseWikipediaExtractsJson(body, weight = weight, entityTag = entityTag) }
            .getOrDefault(emptyList())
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

    private fun fetchReadablePageText(url: String): String {
        val html = httpGet(url, BROWSER_USER_AGENT).body ?: return ""
        val withoutNoise = html
            .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<(?:nav|header|footer|aside|noscript|svg)[^>]*>.*?</(?:nav|header|footer|aside|noscript|svg)>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
        val paragraphs = Regex("<(?:p|li)[^>]*>(.*?)</(?:p|li)>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(withoutNoise)
            .map { cleanWhitespace(stripHtml(it.groupValues[1])) }
            .filter { it.length in 45..420 }
            .take(10)
            .toList()
        return paragraphs.joinToString(" ")
    }

    private fun httpGet(urlStr: String, userAgent: String): HttpFetchResult {
        if (!isSafeHttpUrl(urlStr)) return HttpFetchResult(failureReason = "blocked url")
        val conn = runCatching { URL(urlStr).openConnection() as? HttpURLConnection }
            .getOrElse { return HttpFetchResult(failureReason = "offline") }
            ?: return HttpFetchResult(failureReason = "offline")
        return try {
            conn.requestMethod = "GET"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", userAgent)
            conn.setRequestProperty("Accept", "text/html,application/json;q=0.9,*/*;q=0.8")
            conn.setRequestProperty("Accept-Language", "en-US,en;q=0.8")
            val code = conn.responseCode
            if (code == 202 || code == 429) {
                return HttpFetchResult(statusCode = code, failureReason = "rate-limited")
            }
            if (code !in 200..299) {
                return HttpFetchResult(statusCode = code, failureReason = "HTTP $code")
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
            HttpFetchResult(body = text, statusCode = code)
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
