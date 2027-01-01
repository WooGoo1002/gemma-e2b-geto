package com.example

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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
        // Persistent AI Chat tab
        composeRule.onNodeWithTag("nav_chat").assertExists()
        composeRule.onNodeWithTag("chat_web_search_chip").assertExists()
        composeRule.onNodeWithTag("chat_frontier_chip").assertExists()
        composeRule.onNodeWithTag("chat_thinking_chip").assertExists().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("top_toast_pill").assertExists()
        // Toggle back off so default remains disabled
        composeRule.onNodeWithTag("chat_thinking_chip").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_input").assertExists()
        composeRule.onNodeWithTag("chat_attach_button").assertExists()
        composeRule.onNodeWithTag("chat_call_button").assertExists()
        composeRule.onNodeWithTag("chat_backend_npu").assertExists()

        // AI Chat History sub-screen
        composeRule.onNodeWithTag("ai_chat_history_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ai_history_new_chat_fab").assertExists().performClick()
        composeRule.waitForIdle()

        // Lab & Host tabs should NOT appear in primary bottom nav
        composeRule.onNodeWithTag("nav_server").assertDoesNotExist()
        composeRule.onNodeWithTag("nav_arena").assertDoesNotExist()
        composeRule.onNodeWithTag("nav_roofline").assertDoesNotExist()
        composeRule.onNodeWithTag("nav_telemetry").assertDoesNotExist()

        // Font size should be moved out of Chat Tools menu; Context Shift remains
        composeRule.onNodeWithTag("chat_tools_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_menu_font_size").assertDoesNotExist()
        composeRule.onNodeWithTag("chat_menu_context_shift").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("context_shift_greeting_switch").assertExists()
        composeRule.onNodeWithTag("context_shift_apply_button").performClick()
        composeRule.waitForIdle()

        // Character Shelf tab: Import is now the primary FAB with 2-option choice; Create Card is in the menu
        composeRule.onNodeWithTag("nav_characters").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("import_character_fab").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("import_choice_single_file").assertExists()
        composeRule.onNodeWithTag("import_choice_folder").assertExists()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("characters_tools_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_create_character").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("card_editor_name").assertExists()
        composeRule.onNodeWithTag("card_editor_file_sending_switch").performScrollTo().assertExists()
        composeRule.onNodeWithTag("save_character_button").assertExists()

        // Close editor via activity back press
        composeRule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()

        // Transcribe navigation tab + toggle / PTT modes + listening model sheet
        composeRule.onNodeWithTag("nav_transcribe").assertExists().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("transcribe_screen").assertExists()
        composeRule.onNodeWithTag("transcribe_toggle_button").assertExists()
        composeRule.onNodeWithTag("transcribe_mode_push_to_talk").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("transcribe_ptt_button").assertExists()
        composeRule.onNodeWithTag("transcribe_mode_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("transcribe_settings_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("transcribe_import_model_button").assertExists()
        composeRule.onNodeWithTag("transcribe_download_model_button").assertExists()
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
        composeRule.onNodeWithTag("arena_list").performScrollToNode(hasTestTag("npu_lab_header"))
        composeRule.onNodeWithTag("npu_lab_header").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("arena_list").performScrollToNode(hasTestTag("npu_apply_backend_button"))
        composeRule.onNodeWithTag("npu_probe_linker_button").assertExists()
        composeRule.onNodeWithTag("npu_apply_backend_button").assertExists()
        composeRule.onNodeWithTag("arena_list").performScrollToNode(hasTestTag("npu_dispatch_source_local_tmp_staged"))
        composeRule.onNodeWithTag("npu_dispatch_source_local_tmp_staged").assertExists().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("arena_list").performScrollToNode(hasTestTag("npu_offload_multimodal_switch"))
        composeRule.onNodeWithTag("npu_offload_multimodal_switch").assertExists()
        composeRule.onNodeWithTag("arena_list").performScrollToNode(hasTestTag("test_npu_sections_button"))
        composeRule.onNodeWithTag("test_npu_sections_button").assertExists()
        composeRule.onNodeWithTag("arena_list").performScrollToNode(hasTestTag("npu_abi_log_box"))
        composeRule.onNodeWithTag("npu_abi_log_box").assertExists()
        composeRule.onNodeWithTag("arena_list").performScrollToNode(hasTestTag("arena_token_monitor"))
        composeRule.onNodeWithTag("arena_token_monitor").assertExists()
        composeRule.onNodeWithTag("arena_list").performScrollToNode(hasTestTag("arena_slot_output_cpu"))
        composeRule.onNodeWithTag("arena_slot_output_cpu").assertExists()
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

        // Other Settings & Info (storage cleanup, theme, font size, global RP boost) -> Local API Host
        composeRule.onNodeWithTag("chat_tools_menu").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_open_telemetry").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("storage_cleanup_card"))
        composeRule.onNodeWithTag("storage_cleanup_card").assertExists()
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("clean_heavy_junk_button"))
        composeRule.onNodeWithTag("clean_heavy_junk_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("top_toast_pill").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("top_toast_pill").assertExists()
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("theme_mode_dark"))
        composeRule.onNodeWithTag("theme_mode_dark").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("color_theme_ocean_teal"))
        composeRule.onNodeWithTag("color_theme_ocean_teal").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("settings_font_preset_18"))
        composeRule.onNodeWithTag("settings_font_preset_18").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("settings_global_rp_boost_card"))
        composeRule.onNodeWithTag("settings_global_rp_boost_card").assertExists()
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("settings_live_monitor_card"))
        composeRule.onNodeWithTag("settings_live_monitor_card").assertExists()
        composeRule.onNodeWithTag("monitor_toggle_bandwidth").assertExists().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("filter_chip_npu"))
        composeRule.onNodeWithTag("filter_chip_npu").assertExists()
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasTestTag("open_server_utility_card"))
        composeRule.onNodeWithTag("open_server_utility_card").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("server_toggle_button").assertExists()
        composeRule.onNodeWithTag("server_list").performScrollToNode(hasTestTag("server_backend_hybrid"))
        composeRule.onNodeWithTag("server_backend_hybrid").performClick()
    }
}
