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
        assertTrue(groundedPlan.systemInstruction.contains("<source>"))
    }

    @Test
    fun filtersContractionsNoiseDomainsAndFalseSubstringMatches() {
        // Conversation 4: "Im worried I have rabies in surabaya" must not match IM, imo, IMDb, Instagram
        val rabiesFacets = MicroWebSearch.extractFacets(
            "Im worried I have rabies in surabaya. am I imagining it or is there a chance I have it"
        )
        assertFalse(rabiesFacets.keywords.contains("im"))
        assertFalse(rabiesFacets.keywords.contains("worried"))
        assertFalse(rabiesFacets.keywords.contains("imagining"))
        assertTrue(rabiesFacets.keywords.contains("rabies"))
        assertTrue(rabiesFacets.keywords.contains("surabaya"))

        val rabiesBundle = MicroWebSearch.distillHits(
            query = "Im worried I have rabies in surabaya. am I imagining it or is there a chance I have it",
            hits = listOf(
                MicroWebSearch.RawSearchHit("IM - Wikipedia", "https://en.wikipedia.org/wiki/IM", "IM may refer to instant messaging or other acronyms."),
                MicroWebSearch.RawSearchHit("IMDb", "https://www.imdb.com/", "Ratings, reviews, and where to watch movies."),
                MicroWebSearch.RawSearchHit("imo HD", "https://play.google.com/store/apps/details?id=com.imo", "Free video calls and messages on imo."),
                MicroWebSearch.RawSearchHit("Dinkes Surabaya Rabies", "https://www.suarasurabaya.net/kelanakota/2023/cegah-rabies", "Surabaya Health Department advises washing animal bite wounds with soap for 15 minutes to prevent rabies.")
            )
        )
        assertEquals(1, rabiesBundle.sources.size)
        assertTrue(rabiesBundle.sources.first().domain.contains("suarasurabaya.net"))
        assertTrue(rabiesBundle.contextBlock.contains("<source id=\"1\" type=\"web_excerpt\">"))
        assertTrue(rabiesBundle.contextBlock.contains("</source>"))

        // Conversation 5: "who is making the bible in 2027?" must not match SPORTbible, BroBible, GAMINGbible
        val bibleBundle = MicroWebSearch.distillHits(
            query = "who is making the bible in 2027?",
            hits = listOf(
                MicroWebSearch.RawSearchHit("Sabalenka 2027 - SPORTbible", "https://news.google.com/rss/articles/1", "Aryna Sabalenka makes a crucial career decision for 2027.", publisher = "SPORTbible"),
                MicroWebSearch.RawSearchHit("Baba Vanga 2027 - BroBible", "https://news.google.com/rss/articles/2", "Baba Vanga alleged predictions for 2027 include superpowers.", publisher = "BroBible"),
                MicroWebSearch.RawSearchHit("Bend Studio 2027 - GAMINGbible", "https://news.google.com/rss/articles/3", "Days Gone successor rumored for 2027 reveal.", publisher = "GAMINGbible"),
                MicroWebSearch.RawSearchHit("Joint Bible app 2027", "https://www.christiandaily.com/bible-app-2027", "ERF and German Bible Society will launch a joint Bible app in 2027.")
            )
        )
        assertEquals(1, bibleBundle.sources.size)
        assertTrue(bibleBundle.sources.first().title.contains("Bible app"))
    }

    @Test
    fun gatesCoreEntityRejectsUnrelatedTvShowsAndHouseGov() {
        val houseQuery = "what is dr house season 2 episode 2 about and analyse dr house's behavior"
        assertTrue(
            "Season/Episode must not split into comparison subQueries: ${MicroWebSearch.extractFacets(houseQuery).subQueries}",
            MicroWebSearch.extractFacets(houseQuery).subQueries.isEmpty()
        )
        // Conversation 2 Turn 1: "dr house season 2 episode 2" must reject other TV shows matching only Season/Episode 2
        val houseBundle = MicroWebSearch.distillHits(
            query = houseQuery,
            hits = listOf(
                MicroWebSearch.RawSearchHit("Episode 2", "https://en.wikipedia.org/wiki/Episode_2", "Episode 2 may refer to several TV episodes."),
                MicroWebSearch.RawSearchHit("Best Medicine Season 2 Episode 8", "https://tvfanatic.example/1", "Best Medicine season 2 episode 8 review explores past lessons."),
                MicroWebSearch.RawSearchHit("The Last of Us season 2", "https://en.wikipedia.org/wiki/The_Last_of_Us_season_2", "The second season of The Last of Us premiered in April 2025."),
                MicroWebSearch.RawSearchHit("House.gov Hearing", "https://www.house.gov/hearing/birth-tourism", "House committee hearing wrap up on immigration enforcement."),
                MicroWebSearch.RawSearchHit("Gregory House - Wikipedia", "https://en.wikipedia.org/wiki/Gregory_House", "Dr. Gregory House is a cynical, misanthropic diagnostician who alienates patients while solving medical puzzles in House season 2.")
            )
        )
        assertEquals(1, houseBundle.sources.size)
        assertTrue(houseBundle.sources.first().url.contains("Gregory_House"))
    }

    @Test
    fun resolvesFollowUpCoreferencesWithoutLlm() {
        // Conversation 2 Turn 3: pronoun follow-up
        val houseHistory = listOf(
            "user" to "what is dr house season 2 episode 2 about",
            "assistant" to "Dr. Gregory House is cynical and emotionally detached."
        )
        val resolvedHouse = MicroWebSearch.resolveFollowUpQuery("why does everyone allow him to get away with it", houseHistory)
        assertTrue("Expected 'dr house' in '$resolvedHouse'", resolvedHouse.contains("dr house", ignoreCase = true))

        // Conversation 1 Turn 2: elliptical smartphone follow-up
        val phoneHistory = listOf(
            "user" to "compare the iphone 18 to the samsung galaxy ultra 26 in specs, price, reviews and features",
            "assistant" to "Here is the comparison between the two flagship smartphones."
        )
        val resolvedPhones = MicroWebSearch.resolveFollowUpQuery("what about the other 2026 flagships", phoneHistory)
        assertTrue("Expected smartphone anchor in '$resolvedPhones'", resolvedPhones.contains("smartphones", ignoreCase = true))
    }

    @Test
    fun splitsCompareToQueriesAndBalancesComparisonEntities() {
        // Conversation 1 Turn 1: "compare X to Y in specs, price, reviews and features"
        val phoneFacets = MicroWebSearch.extractFacets(
            "compare the iphone 18 to the samsung galaxy ultra 26 in specs, price, reviews and features"
        )
        assertEquals(2, phoneFacets.subQueries.size)
        assertTrue(phoneFacets.subQueries[0].contains("iphone"))
        assertTrue(phoneFacets.subQueries[1].contains("samsung"))

        // Conversation 3 Turn 2: Helio G100 Ultra vs UNISOC must include both and drop Pinkbike ads
        val chipBundle = MicroWebSearch.distillHits(
            query = "compare the helio g100 ultra vs the unisoc",
            hits = listOf(
                MicroWebSearch.RawSearchHit("Decoy - Pinkbike", "https://www.pinkbike.com/buysell/list/?q=Decoy", "Buy and sell YT Decoy bikes online."),
                MicroWebSearch.RawSearchHit("UNISOC T7500", "https://tech.example/unisoc-1", "UNISOC T7500 launches as a flagship 4G smartphone chipset.", entityTag = "unisoc"),
                MicroWebSearch.RawSearchHit("UNISOC T8200", "https://tech.example/unisoc-2", "UNISOC T8200 processor specs and benchmark scores.", entityTag = "unisoc"),
                MicroWebSearch.RawSearchHit("UNISOC History", "https://en.wikipedia.org/wiki/UNISOC", "UNISOC is one of the largest mobile SoC suppliers by shipment volume.", entityTag = "unisoc"),
                MicroWebSearch.RawSearchHit("MediaTek Helio G100 Ultra", "https://tech.example/helio-g100", "MediaTek Helio G100 Ultra uses a 6nm octa-core CPU with Mali-G57 GPU and 200MP camera support.", entityTag = "helio g100 ultra")
            ),
            tokenBudget = 760
        )
        assertTrue(chipBundle.contextBlock.contains("Helio G100 Ultra"))
        assertTrue(chipBundle.contextBlock.contains("UNISOC"))
        assertFalse(chipBundle.sources.any { it.domain.contains("pinkbike") })
    }

    @Test
    fun houseMdDisambiguatesDragonRealEstateAndFireNews() {
        // c2 Turn 1: "House M.D." must preserve "md" and reject House of the Dragon
        val mdFacets = MicroWebSearch.extractFacets("what is House M.D. season 2 episode 2 about?")
        assertTrue("Expected 'md' in ${mdFacets.keywords}", mdFacets.keywords.contains("md"))
        assertTrue(mdFacets.keywords.contains("house"))

        val mdBundle = MicroWebSearch.distillHits(
            query = "what is House M.D. season 2 episode 2 about?",
            hits = listOf(
                MicroWebSearch.RawSearchHit(
                    title = "House of the Dragon Season 3 Episode 2 Preview",
                    url = "https://tv.example/hotd-s3e2",
                    snippet = "House of the Dragon season 2 episode 2 recap and season 3 preview."
                ),
                MicroWebSearch.RawSearchHit(
                    title = "Villard Houses - Wikipedia",
                    url = "https://en.wikipedia.org/wiki/Villard_Houses",
                    snippet = "The Villard Houses are a landmark mansion complex in Midtown Manhattan."
                ),
                MicroWebSearch.RawSearchHit(
                    title = "Two injured in downtown house fire",
                    url = "https://localnews.example/house-fire",
                    snippet = "Fire department crews responded to a two-alarm house fire overnight."
                ),
                MicroWebSearch.RawSearchHit(
                    title = "Autopsy (House) - Wikipedia",
                    url = "https://en.wikipedia.org/wiki/Autopsy_(House)",
                    snippet = "Autopsy is the second episode of the second season of House M.D., where Dr. Gregory House treats a nine-year-old girl with terminal cancer."
                )
            )
        )
        assertEquals(1, mdBundle.sources.size)
        assertTrue(mdBundle.sources.first().title.contains("Autopsy"))

        // c2 Turn 3: follow-up must keep "house md" / "gregory" instead of bare "house"
        val resolvedTurn3 = MicroWebSearch.resolveFollowUpQuery(
            "why does everyone allow him to get away with it?",
            listOf(
                "user" to "what is House M.D. season 2 episode 2 about?",
                "assistant" to "In House M.D., Dr. Gregory House treats Andie and bends hospital rules."
            )
        )
        assertTrue("Expected 'md' in '$resolvedTurn3'", resolvedTurn3.contains("md", ignoreCase = true))
        assertTrue("Expected 'gregory' in '$resolvedTurn3'", resolvedTurn3.contains("gregory", ignoreCase = true))
    }

    @Test
    fun rabiesSurabayaRejectsZooArticlesWithoutRabiesAndPreservesCrawlSpaceFollowUp() {
        // c4: Surabaya Zoo articles without "rabies" must be dropped
        val c4Bundle = MicroWebSearch.distillHits(
            query = "Im worried I have rabies in Surabaya, what should I do?",
            hits = listOf(
                MicroWebSearch.RawSearchHit(
                    title = "Surabaya Zoo animal care controversy",
                    url = "https://news.example/surabaya-zoo-2014",
                    snippet = "Officials inspect enclosures at Surabaya Zoo following visitor complaints in 2014."
                ),
                MicroWebSearch.RawSearchHit(
                    title = "Kemenkes RI Rabies Exposure Protocol",
                    url = "https://www.kemkes.go.id/rabies-protocol",
                    snippet = "Wash bite wounds immediately with soap and running water for 15 minutes and visit a Surabaya hospital for rabies PEP vaccine."
                )
            )
        )
        assertEquals(1, c4Bundle.sources.size)
        assertTrue(c4Bundle.sources.first().domain.contains("kemkes.go.id"))

        // c6: follow-up referencing "that episode" supplements quoted title "Crawl Space" from assistant turn
        val resolvedBb = MicroWebSearch.resolveFollowUpQuery(
            "why did he laugh at the end of that episode?",
            listOf(
                "user" to "when did Breaking Bad season 4 episode 11 end?",
                "assistant" to "Season 4 Episode 11 of Breaking Bad is titled \"Crawl Space\", where Walter White breaks down laughing."
            )
        )
        assertTrue("Expected 'breaking' in '$resolvedBb'", resolvedBb.contains("breaking", ignoreCase = true))
        assertTrue("Expected 'crawl space' in '$resolvedBb'", resolvedBb.contains("crawl space", ignoreCase = true))
        assertTrue("Expected 'season 4 episode 11' in '$resolvedBb'", resolvedBb.contains("season 4 episode 11", ignoreCase = true))
    }

    @Test
    fun extractsReadableHtmlBodyAndBansRoboticPromptOpeners() {
        val html = """
            <html><body>
              <nav><a href="/">Home Menu Navigation Bar</a></nav>
              <script>var secret = "ignore me";</script>
              <p>Welcome to our review overview covering flagship smartphone launch news and editorial context.</p>
              <table>
                <tr><td>Battery Capacity</td><td>5k mAh silicon-carbon cell with 45W wired charging.</td></tr>
                <tr><td>Weight and Price</td><td>Chassis weighs 218g and retail price starts at $1,299.</td></tr>
              </table>
              <footer>Accept cookies and view our privacy policy.</footer>
            </body></html>
        """.trimIndent()
        val extracted = MicroWebSearch.extractReadableHtmlBody(html)
        assertFalse(extracted.contains("ignore me"))
        assertFalse(extracted.lowercase().contains("accept cookies"))
        assertTrue(extracted.contains("5k mAh"))
        assertTrue(extracted.contains("218g"))

        val bundle = MicroWebSearch.distillHits(
            query = "compare phone battery price weight",
            hits = listOf(
                MicroWebSearch.RawSearchHit(
                    title = "Flagship Specs",
                    url = "https://www.gsmarena.com/flagship-specs",
                    snippet = extracted
                )
            )
        )
        assertTrue("Expected FP16-safe 5000 mAh in ${bundle.contextBlock}", bundle.contextBlock.contains("5000 mAh"))
        assertTrue("Expected FP16-safe $1299 in ${bundle.contextBlock}", bundle.contextBlock.contains("$1299"))

        val plan = FrontierPromptOptimizer.buildTurnPlan(
            prompt = "Sony WH-1000XM6 vs Bose QuietComfort Ultra 2",
            hasWebEvidence = true,
            frontierModeEnabled = true,
            baseConfig = TuningConfig()
        )
        assertFalse(plan.systemInstruction.contains("provided web evidence", ignoreCase = true))
        assertFalse(plan.systemInstruction.contains("According to the sources", ignoreCase = true))
        assertFalse(plan.systemInstruction.contains("In the provided excerpts", ignoreCase = true))
        assertTrue(plan.systemInstruction.contains("Answer directly in natural prose"))
        assertTrue(plan.systemInstruction.contains("local or regional claims"))
        assertTrue(plan.systemInstruction.contains("<source>"))
    }

    @Test
    fun decodesRecordedGoogleNewsRedirectAndFormatsDeepFetchLogLine() {
        val gnewsRssUrl = "https://news.google.com/rss/articles/CBMiWWh0dHBzOi8vd3d3LndhcmVhYmxlLmNvbS9nYXJtaW4tZm9yZXJ1bm5lci0yNjUtdnMtY29yb3MtcGFjZS0z?oc=5"
        assertEquals(
            "CBMiWWh0dHBzOi8vd3d3LndhcmVhYmxlLmNvbS9nYXJtaW4tZm9yZXJ1bm5lci0yNjUtdnMtY29yb3MtcGFjZS0z",
            MicroWebSearch.extractGoogleNewsArticleId(gnewsRssUrl)
        )

        val gnewsHtml = """
            <html><body>
              <c-wiz><div data-n-a-id="CBMiTestId123" data-n-a-ts="1767225600" data-n-a-sg="AbCdEf_Sig99"></div></c-wiz>
            </body></html>
        """.trimIndent()
        val params = MicroWebSearch.parseGoogleNewsDecodeParams(gnewsHtml)
        assertNotNull(params)
        assertEquals("CBMiTestId123", params!!.first)
        assertEquals("1767225600", params.second)
        assertEquals("AbCdEf_Sig99", params.third)

        val batchResp = ")]}'\n\n[[\"wrb.fr\",\"Fbv4je\",\"[\\\"garturlres\\\",\\\"https://www.wareable.com/garmin/forerunner-265-vs-coros-pace-3\\\",1]\",null,null,null,\"generic\"]]"
        val decoded = MicroWebSearch.parseBatchExecuteDecodedUrl(batchResp)
        assertEquals("https://www.wareable.com/garmin/forerunner-265-vs-coros-pace-3", decoded)

        val diag = MicroWebSearch.DeepFetchResult(
            requestedUrl = gnewsRssUrl,
            resolvedUrl = decoded!!,
            httpStatus = 200,
            extractedChars = 4120,
            chunksKept = 4,
            mode = "direct",
            text = "body"
        ).toLogLine()
        assertTrue(diag.startsWith("[DeepFetch]"))
        assertTrue(diag.contains("http=200"))
        assertTrue(diag.contains("chars=4120"))
        assertTrue(diag.contains("chunks=4"))
        assertTrue(diag.contains("mode=direct"))
        assertTrue(diag.contains("wareable.com"))
    }

    @Test
    fun bearSeason3RejectsSeason5AndBjAndTheBearAndExtractsPlot() {
        val bearBundle = MicroWebSearch.distillHits(
            query = "what happens in The Bear season 3 finale?",
            hits = listOf(
                MicroWebSearch.RawSearchHit(
                    title = "The Bear Season 5 renewal and 2026 release news - Yahoo",
                    url = "https://www.yahoo.com/entertainment/the-bear-season-5",
                    snippet = "FX confirmed The Bear season 5 production updates for 2026."
                ),
                MicroWebSearch.RawSearchHit(
                    title = "B. J. and the Bear - Wikipedia",
                    url = "https://en.wikipedia.org/wiki/B._J._and_the_Bear",
                    snippet = "B. J. and the Bear is a 1979 American television comedy-drama about a truck driver."
                ),
                MicroWebSearch.RawSearchHit(
                    title = "The Bear season 3 - Wikipedia",
                    url = "https://en.wikipedia.org/wiki/The_Bear_season_3",
                    snippet = "In the season 3 finale Forever, Carmy attends the funeral dinner for Ever, confronts Chef David Fields, and checks his phone as the Chicago Tribune review notifications arrive."
                )
            )
        )
        assertEquals(1, bearBundle.sources.size)
        assertTrue(bearBundle.sources.first().url.contains("The_Bear_season_3"))
        assertTrue(bearBundle.contextBlock.contains("Forever"))
        assertFalse(bearBundle.contextBlock.contains("Season 5"))
        assertFalse(bearBundle.contextBlock.contains("1979"))
    }

    @Test
    fun garminVsCorosDropsHomepagesAndMarketplacesAndExtractsSpecs() {
        assertTrue(MicroWebSearch.isGenericHomepageUrl("https://www.garmin.com/"))
        assertTrue(MicroWebSearch.isGenericHomepageUrl("https://www.garmin.co.id/en-ID/"))
        assertFalse(MicroWebSearch.isGenericHomepageUrl("https://www.wareable.com/garmin/forerunner-265-vs-coros-pace-3"))

        val reviewHtml = """
            <html><body>
              <article>
                <p>Comparing two lightweight GPS running watches after weeks of road and track testing for battery life, weight, and street price. The Garmin Forerunner 265 weighs 47g with up to 20 hours of GPS battery life and a $449 retail price. The Coros Pace 3 weighs 29g with nylon band, delivers 38 hours of standard GPS battery life, and sells for $229.</p>
                <p>Both watches support dual-frequency GNSS tracking, structured workouts, and race pace prediction for marathon runners looking to compare weight and endurance across price tiers.</p>
              </article>
            </body></html>
        """.trimIndent()
        val extractedBody = MicroWebSearch.extractReadableHtmlBody(reviewHtml)
        assertTrue(extractedBody.contains("47g") && extractedBody.contains("29g"))
        assertTrue(extractedBody.contains("38 hours") && extractedBody.contains("$229"))

        val bundle = MicroWebSearch.distillHits(
            query = "compare Garmin Forerunner 265 vs Coros Pace 3 weight GPS battery price",
            hits = listOf(
                MicroWebSearch.RawSearchHit(
                    title = "Garmin Indonesia Official Store",
                    url = "https://www.garmin.co.id/",
                    snippet = "Explore Garmin smartwatches, GPS devices, and accessories."
                ),
                MicroWebSearch.RawSearchHit(
                    title = "Garmin Official Store - Tokopedia",
                    url = "https://www.tokopedia.com/garmin",
                    snippet = "Buy Garmin Forerunner 265 online with fast shipping and cashback."
                ),
                MicroWebSearch.RawSearchHit(
                    title = "Garmin Forerunner 265 vs Coros Pace 3 review - Wareable",
                    url = "https://www.wareable.com/garmin/forerunner-265-vs-coros-pace-3",
                    snippet = extractedBody
                )
            ),
            tokenBudget = 760
        )
        assertFalse(bundle.sources.any { it.domain.contains("tokopedia.com") })
        assertTrue(bundle.contextBlock.contains("47g"))
        assertTrue(bundle.contextBlock.contains("29g"))
        assertTrue(bundle.contextBlock.contains("38 hours"))
        assertTrue(bundle.contextBlock.contains("$449"))
        assertTrue(bundle.contextBlock.contains("$229"))
    }
}
