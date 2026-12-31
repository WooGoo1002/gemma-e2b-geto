package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.data.local.SettingsStore
import com.example.model.AppColorTheme
import com.example.model.AppThemeMode
import com.example.model.BackendMode
import com.example.model.EngineActivationType
import com.example.model.LocalServerConfig
import com.example.model.RoleplayBoostStyle
import com.example.model.ServerBindMode
import com.example.model.SpeculativeMode
import com.example.model.TuningConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsStoreTest {

    @Test
    fun persistsAllTuningServerAndUiSettingsAcrossReloads() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val writer = SettingsStore(ctx)

        assertFalse(writer.loadTuningConfig().enableThinking)
        assertEquals(AppThemeMode.SYSTEM, writer.loadAppThemeMode())
        assertEquals(AppColorTheme.DYNAMIC, writer.loadAppColorTheme())
        assertFalse(writer.loadWebSearchEnabled())
        assertTrue(writer.loadFrontierModeEnabled())
        assertNull(writer.loadActiveAiChatSessionId())

        val customTuning = TuningConfig(
            presetName = "Poco Custom",
            preferredBackend = BackendMode.GPU,
            cpuThreads = 3,
            maxContextTokens = 4096,
            promptTokensModel = 1024,
            enableDiskCache = false,
            enableSlidingWindowOpt = false,
            enableYnnpack = false,
            gpuUseIrModel = true,
            filterKvChannels = true,
            activationType = EngineActivationType.INT8,
            gpuActivationType = EngineActivationType.INT16,
            cpuActivationType = EngineActivationType.INT8,
            smartContextTrim = false,
            contextShiftKeepGreeting = false,
            contextShiftDiscardPct = 35,
            speculativeMode = SpeculativeMode.ADAPTIVE,
            speculativeLenience = 0.25f,
            boostWorkerPriority = false,
            pinBigCoresOnly = true,
            cpuAffinityMask = "0xfc",
            useRawSessionPath = true,
            benchmarkPrefillTokens = 1024,
            benchmarkDecodeTokens = 256,
            temperature = 1.15f,
            topK = 32,
            topP = 0.85f,
            enableThinking = true,
            enableKvCloneCheckpoint = false,
            enableL3TopKGuard = false,
            offloadVisionAudioToNpu = true,
            npuDispatchSource = com.example.model.NpuDispatchSource.LOCAL_TMP_STAGED,
            rpBoostEnabled = true,
            rpBoostStyle = RoleplayBoostStyle.VIVID,
            rpAntiSlopEnabled = false,
            rpCreativeSamplerEnabled = false,
            rpSceneGroundingEnabled = false,
            rpInitiativeEnabled = true,
            rpNsfwEnabled = true,
            rpDynamicEnabled = true
        )
        writer.saveTuningConfig(customTuning)

        val customMonitor = com.example.model.LiveMonitorConfig(
            visible = false,
            showTps = true,
            showTokenCount = false,
            showTtft = true,
            showBandwidth = false,
            showKvCloneBadge = false,
            showShiftBadge = true,
            showContextCounter = false,
            showContextBar = true
        )
        writer.saveLiveMonitorConfig(customMonitor)

        val customServer = LocalServerConfig(
            port = 11434,
            bindMode = ServerBindMode.LOOPBACK_ONLY,
            backendMode = BackendMode.HYBRID,
            spoofLlamaCpp = false,
            spoofedModelId = "custom-model",
            acceptAnyModelAlias = false,
            apiKey = "secret123"
        )
        writer.saveServerConfig(customServer)
        writer.saveChatBackend(BackendMode.HYBRID)
        writer.saveUserPersonaName("Maya")
        writer.saveGpuLabExpanded(true)
        writer.saveCpuLabExpanded(true)
        writer.saveChatFontSizeSp(20)
        writer.saveAppThemeMode(AppThemeMode.DARK)
        writer.saveAppColorTheme(AppColorTheme.OCEAN_TEAL)
        writer.saveWebSearchEnabled(true)
        writer.saveFrontierModeEnabled(false)
        writer.saveActiveAiChatSessionId("ai_session_42")

        // Fresh SettingsStore instance simulating app restart / APK update
        val reader = SettingsStore(ctx)
        assertEquals(customTuning, reader.loadTuningConfig())
        assertEquals(customMonitor, reader.loadLiveMonitorConfig())
        assertEquals(customServer, reader.loadServerConfig())
        assertEquals(BackendMode.HYBRID, reader.loadChatBackend())
        assertEquals("Maya", reader.loadUserPersonaName())
        assertTrue(reader.loadGpuLabExpanded())
        assertTrue(reader.loadCpuLabExpanded())
        assertEquals(20, reader.loadChatFontSizeSp())
        assertEquals(AppThemeMode.DARK, reader.loadAppThemeMode())
        assertEquals(AppColorTheme.OCEAN_TEAL, reader.loadAppColorTheme())
        assertTrue(reader.loadWebSearchEnabled())
        assertFalse(reader.loadFrontierModeEnabled())
        assertEquals("ai_session_42", reader.loadActiveAiChatSessionId())
    }
}
