package com.example

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = EdgeTuneApp::class)
class MainActivitySmokeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun launchesAndNavigatesAllTabsAndNewFlows() {
        composeRule.waitForIdle()
        // Temporary Assistant Chat tab
        composeRule.onNodeWithTag("nav_chat").assertExists()
        composeRule.onNodeWithTag("chat_temp_chip").assertExists()
        composeRule.onNodeWithTag("chat_thinking_chip").assertExists().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("top_toast_pill").assertExists()
        // Toggle back off so default remains disabled
        composeRule.onNodeWithTag("chat_thinking_chip").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_input").assertExists()

        // Lab & Host tabs should NOT appear in primary bottom nav
        composeRule.onNodeWithTag("nav_server").assertDoesNotExist()
        composeRule.onNodeWithTag("nav_arena").assertDoesNotExist()
        composeRule.onNodeWithTag("nav_roofline").assertDoesNotExist()
        composeRule.onNodeWithTag("nav_telemetry").assertDoesNotExist()

        // Text Size dialog via chat Tools menu
        composeRule.onNodeWithTag("chat_tools_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_menu_font_size").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("font_size_preset_18").performClick()
        composeRule.onNodeWithTag("font_size_apply_button").performClick()
        composeRule.waitForIdle()

        // Context Shift dialog via chat Tools menu
        composeRule.onNodeWithTag("chat_tools_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_menu_context_shift").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("context_shift_greeting_switch").assertExists()
        composeRule.onNodeWithTag("context_shift_apply_button").performClick()
        composeRule.waitForIdle()

        // Character Shelf tab + editor dialog
        composeRule.onNodeWithTag("nav_characters").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("create_character_fab").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("card_editor_name").assertExists()
        composeRule.onNodeWithTag("save_character_button").assertExists()

        // Close editor via activity back press
        composeRule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()

        // Engine Arena via Tools menu
        composeRule.onNodeWithTag("nav_chat").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_tools_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_open_arena").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("arena_list").performScrollToNode(hasTestTag("gpu_lab_header"))
        composeRule.onNodeWithTag("gpu_lab_header").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("arena_list").performScrollToNode(hasTestTag("apply_gpu_ir_int8"))
        composeRule.onNodeWithTag("apply_gpu_ir_int8").assertExists()
        composeRule.onNodeWithTag("arena_list").performScrollToNode(hasTestTag("cpu_lab_header"))
        composeRule.onNodeWithTag("cpu_lab_header").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("arena_list").performScrollToNode(hasTestTag("apply_cpu_xnn_4t_auto"))
        composeRule.onNodeWithTag("apply_cpu_xnn_4t_auto").assertExists()
        composeRule.onNodeWithTag("lab_overlay_back_button").performClick()
        composeRule.waitForIdle()

        // Roofline + Playbook via Tools menu
        composeRule.onNodeWithTag("chat_tools_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_open_roofline").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("open_playbook_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lab_overlay_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lab_overlay_back_button").performClick()
        composeRule.waitForIdle()

        // Telemetry -> Local API Host secondary screen via Tools menu
        composeRule.onNodeWithTag("chat_tools_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_open_telemetry").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("open_server_utility_card").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("server_toggle_button").assertExists()
        composeRule.onNodeWithTag("server_list").performScrollToNode(hasTestTag("server_backend_hybrid"))
        composeRule.onNodeWithTag("server_backend_hybrid").performClick()
    }
}
