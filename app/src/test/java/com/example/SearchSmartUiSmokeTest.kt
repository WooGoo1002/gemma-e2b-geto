package com.example

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.example.engine.MicroWebSearch
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = EdgeTuneApp::class)
class SearchSmartUiSmokeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun opensAndTweaksSearchSmartFromChatMenuAndSettings() {
        composeRule.waitForIdle()

        // 1) Open Search & Smart from Chat Tools Menu
        composeRule.onNodeWithTag("chat_tools_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_menu_search_smart").assertExists().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("search_budget_preset_1400").assertExists().performClick()
        composeRule.onNodeWithTag("search_smart_condense_switch").assertExists().performClick()
        composeRule.onNodeWithTag("search_deep_fetch_switch").assertExists().performClick()
        composeRule.onNodeWithTag("search_smart_save_button").assertExists().performClick()
        composeRule.waitForIdle()

        // 2) Open Search & Smart from Settings (TelemetryScreen)
        composeRule.onNodeWithTag("chat_tools_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_open_telemetry").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("settings_search_smart_card"))
        composeRule.onNodeWithTag("settings_search_smart_card").assertExists().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("search_budget_preset_2200").assertExists().performClick()
        composeRule.onNodeWithTag("search_budget_preset_3000").assertExists().performClick()
        composeRule.onNodeWithTag("search_smart_condense_switch").assertExists().performClick()
        composeRule.onNodeWithTag("search_reader_fallback_switch").assertExists().performClick()
        composeRule.onNodeWithTag("search_smart_save_button").assertExists().performClick()
        composeRule.waitForIdle()

        // 3) Verify MicroWebSearch core regex & distiller work on Android SDK 36
        val resolved = MicroWebSearch.resolveFollowUpQuery(
            "why does everyone allow him to get away with it",
            listOf("user" to "what is dr house season 2 episode 2 about")
        )
        assertTrue(resolved.contains("house", ignoreCase = true))
        val facets = MicroWebSearch.extractFacets("compare the iphone 18 to the samsung galaxy ultra 26")
        assertTrue(facets.subQueries.size == 2)
        val bundle = MicroWebSearch.distillHits(
            "compare the iphone 18 to the samsung galaxy ultra 26",
            listOf(
                MicroWebSearch.RawSearchHit(
                    title = "iPhone 18 vs Samsung Galaxy S26 Ultra",
                    url = "https://www.gsmarena.com/compare-test",
                    snippet = "iPhone 18 features A20 Pro while Samsung Galaxy S26 Ultra packs Snapdragon 8 Elite Gen 5."
                )
            )
        )
        assertTrue(bundle.hasEvidence)
    }
}
