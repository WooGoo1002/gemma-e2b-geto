package com.example

import com.example.engine.FrontierPromptOptimizer
import com.example.engine.MicroWebSearch
import com.example.model.TuningConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MicroWebSearchTest {

    @Test
    fun extractFacetsCapturesKeywordsPhrasesNumbersAndBigrams() {
        val facets = MicroWebSearch.extractFacets(
            "Compare \"Dimensity 8300\" LPDDR5X bandwidth 2024 vs Snapdragon 8s"
        )
        assertTrue(facets.phrases.contains("dimensity 8300"))
        assertTrue(facets.numbers.contains("2024"))
        assertTrue(facets.keywords.contains("lpddr5x"))
        assertTrue(facets.keywords.contains("bandwidth"))
        assertTrue(facets.keywords.contains("snapdragon"))
        assertTrue(facets.bigrams.any { it.contains("dimensity 8300") })
        assertFalse(facets.keywords.contains("compare"))
    }

    @Test
    fun distillHitsRespectsTokenBudgetRemovesBoilerplateAndDeduplicates() {
        val hits = listOf(
            MicroWebSearch.RawSearchHit(
                title = "Dimensity 8300 Specs",
                url = "https://example.com/d8300",
                snippet = "Accept cookies and view our privacy policy before continuing. " +
                    "MediaTek Dimensity 8300 supports LPDDR5X-8533 memory delivering 68.2 GB/s peak bandwidth in 2024. " +
                    "The chip uses an octa-core Armv9 CPU manufactured on TSMC 4nm process."
            ),
            MicroWebSearch.RawSearchHit(
                title = "Duplicate Mirror",
                url = "https://mirror.example.org/d8300",
                snippet = "MediaTek Dimensity 8300 supports LPDDR5X-8533 memory delivering 68.2 GB/s peak bandwidth in 2024. " +
                    "It pairs a Mali-G615 MC6 GPU with an APU 780 for local AI workloads and faster prefill."
            ),
            MicroWebSearch.RawSearchHit(
                title = "Unsafe Link Ignored",
                url = "javascript:alert(1)",
                snippet = "Dimensity 8300 memory bandwidth 68.2 GB/s."
            ),
            MicroWebSearch.RawSearchHit(
                title = "Extra Filler",
                url = "https://tech.example.net/notes",
                snippet = "Mobile LPDDR5X bandwidth determines decode tokens per second on 4-bit quantized LLMs. " +
                    "Sign up for our newsletter to read more about our terms of service. " +
                    "Real sustained smartphone bandwidth sits near 50 GB/s under prolonged decode loops."
            )
        )

        val bundle = MicroWebSearch.distillHits(
            query = "Dimensity 8300 LPDDR5X bandwidth 2024",
            hits = hits,
            tokenBudget = 120
        )

        assertTrue(bundle.hasEvidence)
        assertTrue("Expected token estimate <= 120, got ${bundle.estimatedTokens}", bundle.estimatedTokens <= 120)
        assertFalse(bundle.contextBlock.lowercase().contains("cookies"))
        assertFalse(bundle.contextBlock.lowercase().contains("newsletter"))
        assertFalse(bundle.sources.any { it.url.startsWith("javascript:") })
        assertTrue(bundle.contextBlock.contains("[1]"))
        assertEquals(1, bundle.sources.first().index)
        // Near-duplicate sentence should not be packed twice
        val bandwidthOccurrences = Regex("68\\.2 GB/s").findAll(bundle.contextBlock).count()
        assertEquals(1, bandwidthOccurrences)
    }

    @Test
    fun parseDuckDuckGoHtmlAndUnwrapRedirectUrls() {
        val unwrapped = MicroWebSearch.unwrapDuckDuckGoUrl(
            "//duckduckgo.com/l/?uddg=https%3A%2F%2Fen.wikipedia.org%2Fwiki%2FLiteRT&rut=abc123"
        )
        assertEquals("https://en.wikipedia.org/wiki/LiteRT", unwrapped)
        assertTrue(MicroWebSearch.isSafeHttpUrl(unwrapped))
        assertFalse(MicroWebSearch.isSafeHttpUrl("file:///etc/passwd"))
        assertFalse(MicroWebSearch.isSafeHttpUrl("content://media/external/images/1"))

        val html = """
            <div class="result">
              <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fen.wikipedia.org%2Fwiki%2FGemma&rut=1">
                Gemma <b>Models</b>
              </a>
              <div class="result__snippet">Gemma is a family of lightweight open models built by Google.</div>
            </div>
            <div class="result">
              <a class="result__a" href="javascript:void(0)">Bad Link</a>
              <div class="result__snippet">Should be skipped.</div>
            </div>
        """.trimIndent()

        val parsed = MicroWebSearch.parseDuckDuckGoHtml(html)
        assertEquals(1, parsed.size)
        assertEquals("Gemma Models", parsed.first().title)
        assertEquals("https://en.wikipedia.org/wiki/Gemma", parsed.first().url)
        assertTrue(parsed.first().snippet.contains("lightweight open models"))

        // Attribute order reversed + data-href decoy + single quotes
        val reorderedHtml = """
            <div class='result'>
              <a data-href='https://decoy.example' href='//duckduckgo.com/l/?uddg=https%3A%2F%2Fkotlinlang.org%2Fdocs&rut=2' class='result__a'>Kotlin Docs</a>
              <div class='result__snippet'>Official Kotlin documentation and guides.</div>
            </div>
        """.trimIndent()
        val reordered = MicroWebSearch.parseDuckDuckGoHtml(reorderedHtml)
        assertEquals(1, reordered.size)
        assertEquals("https://kotlinlang.org/docs", reordered.first().url)

        // DuckDuckGo Lite format
        val liteHtml = """
            <tr>
              <td><a rel="nofollow" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fdeveloper.android.com%2Fai" class="result-link">Android AI</a></td>
            </tr>
            <tr>
              <td class="result-snippet">Run LiteRT models efficiently on Android devices.</td>
            </tr>
        """.trimIndent()
        val liteParsed = MicroWebSearch.parseDuckDuckGoLiteHtml(liteHtml)
        assertEquals(1, liteParsed.size)
        assertEquals("Android AI", liteParsed.first().title)
        assertEquals("https://developer.android.com/ai", liteParsed.first().url)
        assertTrue(liteParsed.first().snippet.contains("LiteRT models"))
    }

    @Test
    fun frontierOptimizerClassifiesIntentsAndCalibratesSamplers() {
        val base = TuningConfig(temperature = 0.9f, topK = 40, enableL3TopKGuard = true)

        assertEquals(
            FrontierPromptOptimizer.PromptIntent.SEARCH_GROUNDED,
            FrontierPromptOptimizer.classifyIntent("Write a Kotlin function", hasWebEvidence = true)
        )
        assertEquals(
            FrontierPromptOptimizer.PromptIntent.CODING,
            FrontierPromptOptimizer.classifyIntent("Refactor this Kotlin coroutine exception handler", hasWebEvidence = false)
        )
        assertEquals(
            FrontierPromptOptimizer.PromptIntent.REASONING,
            FrontierPromptOptimizer.classifyIntent("Compare trade-offs and calculate why decode is slower", hasWebEvidence = false)
        )
        assertEquals(
            FrontierPromptOptimizer.PromptIntent.CREATIVE,
            FrontierPromptOptimizer.classifyIntent("Write a story about a quiet lighthouse", hasWebEvidence = false)
        )
        assertEquals(
            FrontierPromptOptimizer.PromptIntent.CONCISE_QA,
            FrontierPromptOptimizer.classifyIntent("What is the capital of Portugal?", hasWebEvidence = false)
        )

        val groundedPlan = FrontierPromptOptimizer.buildTurnPlan(
            prompt = "Latest LPDDR5X speed",
            hasWebEvidence = true,
            frontierModeEnabled = true,
            baseConfig = base
        )
        val groundedSampler = groundedPlan.samplerOverride
        assertNotNull(groundedSampler)
        assertTrue(groundedSampler!!.temperature <= 0.35f)
        assertTrue(groundedSampler.topK <= 16)
        assertTrue(groundedPlan.systemInstruction.contains("[Web Evidence]"))

        val creativePlan = FrontierPromptOptimizer.buildTurnPlan(
            prompt = "Write a poem about neon rain",
            hasWebEvidence = false,
            frontierModeEnabled = true,
            baseConfig = base.copy(temperature = 0.5f, topK = 16)
        )
        val creativeSampler = creativePlan.samplerOverride
        assertNotNull(creativeSampler)
        assertTrue(creativeSampler!!.temperature >= 0.82f)
        assertTrue(creativeSampler.topK >= 44)

        val plainPlan = FrontierPromptOptimizer.buildTurnPlan(
            prompt = "Write a Kotlin class",
            hasWebEvidence = false,
            frontierModeEnabled = false,
            baseConfig = base
        )
        assertNull(plainPlan.samplerOverride)

        val wrapped = FrontierPromptOptimizer.wrapPromptWithEvidence("Who won?", "[Web Evidence] Alice won [1].")
        assertTrue(wrapped.startsWith("[Web Evidence]"))
        assertTrue(wrapped.endsWith("User question: Who won?"))
    }

    @Test
    fun stripsConversationalPrefixesAndPreservesMultiEntityVersionQueries() {
        val indoFacets = MicroWebSearch.extractFacets(
            "alright next question. why are people so mad at the president of indonesia"
        )
        assertTrue(indoFacets.isFreshnessQuery)
        assertFalse(indoFacets.cleanedQuery.contains("alright"))
        assertFalse(indoFacets.cleanedQuery.contains("next"))
        assertFalse(indoFacets.cleanedQuery.contains("question"))
        assertTrue(indoFacets.cleanedQuery.contains("president"))
        assertTrue(indoFacets.cleanedQuery.contains("indonesia"))

        val gptFacets = MicroWebSearch.extractFacets("what is the story of gpt 1 and gpt 2")
        assertFalse(gptFacets.isFreshnessQuery)
        assertEquals(listOf("gpt-1", "gpt-2"), gptFacets.subQueries)
        assertTrue(gptFacets.cleanedQuery.contains("1"))
        assertTrue(gptFacets.cleanedQuery.contains("2"))

        val ramFacets = MicroWebSearch.extractFacets("hows the ram prices for december 2026")
        assertTrue(ramFacets.isFreshnessQuery)
        assertFalse(ramFacets.cleanedQuery.contains("hows"))
        assertTrue(ramFacets.cleanedQuery.contains("ram"))
        assertTrue(ramFacets.cleanedQuery.contains("2026"))
    }

    @Test
    fun distillHitsBalancesMultiEntityQueriesAndPrioritizesFreshNews() {
        val gptHits = listOf(
            MicroWebSearch.RawSearchHit(
                title = "GPT-1",
                url = "https://en.wikipedia.org/wiki/GPT-1",
                snippet = "GPT-1 was introduced by OpenAI in June 2018 with 117 million parameters. " +
                    "It demonstrated generative pre-training on the BookCorpus dataset using a transformer decoder.",
                sourceWeight = 1.25,
                entityTag = "gpt-1"
            ),
            MicroWebSearch.RawSearchHit(
                title = "GPT-2",
                url = "https://en.wikipedia.org/wiki/GPT-2",
                snippet = "GPT-2 was released by OpenAI in February 2019 with 1.5 billion parameters.",
                sourceWeight = 1.15,
                entityTag = "gpt-2"
            )
        )
        val gptBundle = MicroWebSearch.distillHits("what is the story of gpt 1 and gpt 2", gptHits, tokenBudget = 260)
        assertTrue(gptBundle.contextBlock.contains("GPT-1"))
        assertTrue(gptBundle.contextBlock.contains("GPT-2"))
        assertEquals(2, gptBundle.sources.size)

        val ramHits = listOf(
            MicroWebSearch.RawSearchHit(
                title = "DRAM price fixing",
                url = "https://en.wikipedia.org/wiki/DRAM_price_fixing",
                snippet = "In 2002 the US Department of Justice investigated DRAM memory manufacturers for price fixing.",
                sourceWeight = 0.55
            ),
            MicroWebSearch.RawSearchHit(
                title = "DDR5 RAM prices surge in December 2026",
                url = "https://news.example.com/ram-dec-2026",
                snippet = "Consumer DDR5 RAM kits jumped 22% in December 2026 amid tight server HBM allocation.",
                sourceWeight = 1.45,
                publishedDate = "28 Dec 2026",
                publisher = "HardwareDaily"
            )
        )
        val ramBundle = MicroWebSearch.distillHits("hows the ram prices for december 2026", ramHits, tokenBudget = 220)
        assertTrue(ramBundle.contextBlock.contains("28 Dec 2026"))
        assertTrue(ramBundle.contextBlock.indexOf("DDR5 RAM") < ramBundle.contextBlock.indexOf("2002").let { if (it < 0) Int.MAX_VALUE else it })
    }

    @Test
    fun parseRssItemsExtractsTitleDatePublisherAndCdata() {
        val xml = """
            <rss version="2.0"><channel>
              <item>
                <title><![CDATA[RAM prices climb in late 2026 - TechNews]]></title>
                <link>https://news.google.com/rss/articles/abc123</link>
                <pubDate>Tue, 29 Dec 2026 04:00:00 GMT</pubDate>
                <description><![CDATA[<a href="https://news.example.com">RAM prices climb in late 2026</a> due to AI demand.]]></description>
                <source url="https://news.example.com">TechNews</source>
              </item>
              <item>
                <title>Bad Item</title>
                <link>javascript:alert(1)</link>
                <description>Should be dropped by URL safety check.</description>
              </item>
            </channel></rss>
        """.trimIndent()
        val items = MicroWebSearch.parseRssItems(xml, sourceWeight = 1.4, isNews = true)
        assertEquals(1, items.size)
        assertEquals("TechNews", items.first().publisher)
        assertEquals("29 Dec 2026", items.first().publishedDate)
        assertTrue(items.first().snippet.contains("AI demand"))
    }

    @Test
    fun distillHitsIncludesTodayDateAnchorAndSupportsLargerBudget() {
        val hits = listOf(
            MicroWebSearch.RawSearchHit(
                title = "DRAM Spot Prices Hold Firm",
                url = "https://example.com/ram-1",
                snippet = "Taiwan spot trackers report DDR5 16Gb chips steadied near $4.80 after November volatility across Asia-Pacific distributors.",
                publishedDate = "29 Dec 2026",
                publisher = "TrendWire"
            ),
            MicroWebSearch.RawSearchHit(
                title = "European Retail Kit Survey",
                url = "https://example.com/ram-2",
                snippet = "German PC builders saw 32GB CL30 desktop bundles decline 6% during holiday clearance events compared with October highs.",
                publishedDate = "28 Dec 2026",
                publisher = "EuroBench"
            ),
            MicroWebSearch.RawSearchHit(
                title = "HBM4 Capacity Allocation",
                url = "https://example.com/ram-3",
                snippet = "Korean wafer fabs shifted additional EUV lithography lines toward high-bandwidth accelerator stacks for cloud customers.",
                publishedDate = "27 Dec 2026",
                publisher = "SiliconDigest"
            ),
            MicroWebSearch.RawSearchHit(
                title = "DDR4 Legacy Contract Trends",
                url = "https://example.com/ram-4",
                snippet = "Industrial motherboard OEMs locked flat quarterly contracts for older 8Gb modules with minimal inventory swings expected.",
                publishedDate = "26 Dec 2026",
                publisher = "ChannelWatch"
            ),
            MicroWebSearch.RawSearchHit(
                title = "India Brick-and-Mortar Check",
                url = "https://example.com/ram-5",
                snippet = "Mumbai and Bengaluru dealers trimmed sticker prices on mainstream laptop SODIMMs while NVMe storage stayed unchanged.",
                publishedDate = "29 Dec 2026",
                publisher = "TechBazaar"
            ),
            MicroWebSearch.RawSearchHit(
                title = "US Retailer Holiday Index",
                url = "https://example.com/ram-6",
                snippet = "North American online merchants discounted RGB workstation 64GB kits by roughly fifteen dollars before year-end audits.",
                publishedDate = "28 Dec 2026",
                publisher = "HardwareBeat"
            )
        )
        val bundle = MicroWebSearch.distillHits("ram prices december 2026", hits, tokenBudget = MicroWebSearch.DEFAULT_TOKEN_BUDGET)
        assertTrue(bundle.contextBlock.contains("Today:"))
        assertTrue(bundle.estimatedTokens in 100..MicroWebSearch.DEFAULT_TOKEN_BUDGET)
        assertTrue(bundle.sources.size >= 5)
    }

    @Test
    fun splitsChannelThoughtsAndInlineThinkTagsWithoutPollutingAnswer() {
        assertEquals(
            "Let me check the numbers.",
            com.example.engine.LiteRtLmRunner.extractChannelThought(mapOf("thought" to "Let me check the numbers."))
        )
        assertEquals(
            "",
            com.example.engine.LiteRtLmRunner.extractChannelThought(emptyMap())
        )

        val liveChannel = com.example.engine.LiteRtLmRunner.splitThoughtAndAnswer(
            rawText = "",
            channelThought = "Comparing DDR5 sources..."
        )
        assertTrue(liveChannel.isInsideThinkBlock)
        assertEquals("Comparing DDR5 sources...", liveChannel.thinking)
        assertEquals("", liveChannel.answer)

        val doneChannel = com.example.engine.LiteRtLmRunner.splitThoughtAndAnswer(
            rawText = "DDR5 rose 1% over 30 days [1].",
            channelThought = "Comparing DDR5 sources..."
        )
        assertFalse(doneChannel.isInsideThinkBlock)
        assertEquals("Comparing DDR5 sources...", doneChannel.thinking)
        assertEquals("DDR5 rose 1% over 30 days [1].", doneChannel.answer)

        val inlineThink = com.example.engine.LiteRtLmRunner.splitThoughtAndAnswer(
            rawText = "<think>Check 2018 vs 2020 date.</think>GPT-1 launched in June 2018.",
            channelThought = ""
        )
        assertFalse(inlineThink.isInsideThinkBlock)
        assertEquals("Check 2018 vs 2020 date.", inlineThink.thinking)
        assertEquals("GPT-1 launched in June 2018.", inlineThink.answer)

        val gemmaChannel = com.example.engine.LiteRtLmRunner.splitThoughtAndAnswer(
            rawText = "<|channel>thought\nVerify NPR report.\n<channel|>NPR reported an allegation.",
            channelThought = ""
        )
        assertFalse(gemmaChannel.isInsideThinkBlock)
        assertEquals("Verify NPR report.", gemmaChannel.thinking)
        assertEquals("NPR reported an allegation.", gemmaChannel.answer)
    }

    @Test
    fun cleansColloquialQueriesAndEnforcesRegionalScope() {
        val nvidia = MicroWebSearch.extractFacets("what the hell is going on with nvidia")
        assertTrue(nvidia.isFreshnessQuery)
        assertFalse(nvidia.keywords.contains("hell"))
        assertFalse(nvidia.cleanedQuery.contains("hell"))
        assertEquals("nvidia news", nvidia.cleanedQuery)

        val anime = MicroWebSearch.extractFacets("what do people think of season 3 of apothecary diaries?")
        assertTrue(anime.isFreshnessQuery)
        assertFalse(anime.keywords.contains("people"))
        assertFalse(anime.keywords.contains("think"))
        assertTrue(anime.cleanedQuery.contains("apothecary diaries"))
        assertTrue(anime.cleanedQuery.endsWith("review"))

        val eclipse = MicroWebSearch.extractFacets("when is the last time a solar eclipse happened")
        assertTrue(eclipse.isFreshnessQuery)
        assertTrue(eclipse.cleanedQuery.contains("last"))
        assertTrue(eclipse.cleanedQuery.contains("solar eclipse"))

        val groundedPlan = FrontierPromptOptimizer.buildTurnPlan(
            prompt = "when is the last time a solar eclipse happened",
            hasWebEvidence = true,
            frontierModeEnabled = true,
            baseConfig = TuningConfig()
        )
        assertTrue(groundedPlan.systemInstruction.contains("local or regional claims"))
    }
}
