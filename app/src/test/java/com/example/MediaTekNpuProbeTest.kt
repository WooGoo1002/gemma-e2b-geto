package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.data.local.SettingsStore
import com.example.engine.HybridOptimizer
import com.example.engine.MediaTekNpuProbe
import com.example.engine.NpuModelCompat
import com.example.engine.canShareWarmEngine
import com.example.engine.resolveChatEngineBackend
import com.example.model.BackendMode
import com.example.model.LocalServerConfig
import com.example.model.ModelDiagnostics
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
class MediaTekNpuProbeTest {

    @Test
    fun classifiesModelBytecodeCompatibilityAccurately() {
        val noModel = MediaTekNpuProbe.classifyModelCompatibility(null, "MT6897")
        assertEquals(NpuModelCompat.NO_MODEL, noModel.compat)

        val mtMatch = MediaTekNpuProbe.classifyModelCompatibility(
            ModelDiagnostics(npuBrand = "MEDIATEK", socName = "mt6897", supportedTextBackends = listOf("NPU", "CPU")),
            deviceSoc = "MT6897"
        )
        assertEquals(NpuModelCompat.MEDIATEK_MATCH, mtMatch.compat)

        val mtMismatch = MediaTekNpuProbe.classifyModelCompatibility(
            ModelDiagnostics(npuBrand = "MEDIATEK", socName = "mt6989", supportedTextBackends = listOf("NPU")),
            deviceSoc = "MT6897"
        )
        assertEquals(NpuModelCompat.MEDIATEK_SOC_MISMATCH, mtMismatch.compat)

        val qcomOther = MediaTekNpuProbe.classifyModelCompatibility(
            ModelDiagnostics(npuBrand = "QUALCOMM", socName = "SM8650"),
            deviceSoc = "MT6897"
        )
        assertEquals(NpuModelCompat.OTHER_NPU_VENDOR, qcomOther.compat)

        val genericJit = MediaTekNpuProbe.classifyModelCompatibility(
            ModelDiagnostics(npuBrand = "UNKNOWN", socName = "", supportedTextBackends = listOf("CPU", "GPU")),
            deviceSoc = "MT6897"
        )
        assertEquals(NpuModelCompat.GENERIC_JIT_ONLY, genericJit.compat)
    }

    @Test
    fun crashBreadcrumbPersistsAndConsumesSynchronously() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        MediaTekNpuProbe.clearNativeStep(ctx)
        assertNull(MediaTekNpuProbe.peekInflightStep(ctx))

        MediaTekNpuProbe.markNativeStep(ctx, "Engine.initialize(Backend.NPU) [arena]")
        assertEquals("Engine.initialize(Backend.NPU) [arena]", MediaTekNpuProbe.peekInflightStep(ctx))

        val consumed = MediaTekNpuProbe.consumePreviousNativeCrashStep(ctx)
        assertEquals("Engine.initialize(Backend.NPU) [arena]", consumed)
        assertNull(MediaTekNpuProbe.peekInflightStep(ctx))
    }

    @Test
    fun resolveNpuConfigDowngradesAdaptiveSpeculativeAndIsolatesEngine() {
        val adaptiveInput = TuningConfig(
            preferredBackend = BackendMode.CPU,
            enableYnnpack = true,
            gpuUseIrModel = true,
            pinBigCoresOnly = true,
            speculativeMode = SpeculativeMode.ADAPTIVE,
            speculativeLenience = 0.25f
        )
        val resolved = HybridOptimizer.resolveNpuConfig(adaptiveInput)
        assertEquals(BackendMode.NPU, resolved.preferredBackend)
        assertFalse(resolved.enableYnnpack)
        assertFalse(resolved.gpuUseIrModel)
        assertFalse(resolved.pinBigCoresOnly)
        assertTrue(resolved.enableDiskCache)
        assertTrue(resolved.filterKvChannels)
        assertEquals(SpeculativeMode.OFF, resolved.speculativeMode)
        assertEquals(0.0f, resolved.speculativeLenience, 0.0001f)

        assertEquals(BackendMode.NPU, resolveChatEngineBackend(BackendMode.NPU))
        assertTrue(canShareWarmEngine(BackendMode.NPU, BackendMode.NPU))
        assertFalse(canShareWarmEngine(BackendMode.NPU, BackendMode.CPU))
        assertFalse(canShareWarmEngine(BackendMode.NPU, BackendMode.GPU))
        assertFalse(canShareWarmEngine(BackendMode.NPU, BackendMode.HYBRID))
    }

    @Test
    fun settingsStorePersistsNpuBackendAndNpuLabExpanded() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val writer = SettingsStore(ctx)
        writer.saveTuningConfig(TuningConfig(preferredBackend = BackendMode.NPU))
        writer.saveChatBackend(BackendMode.NPU)
        writer.saveServerConfig(LocalServerConfig(backendMode = BackendMode.NPU))
        writer.saveNpuLabExpanded(true)

        val reader = SettingsStore(ctx)
        assertEquals(BackendMode.NPU, reader.loadTuningConfig().preferredBackend)
        assertEquals(BackendMode.NPU, reader.loadChatBackend())
        assertEquals(BackendMode.NPU, reader.loadServerConfig().backendMode)
        assertTrue(reader.loadNpuLabExpanded())
    }

    @Test
    fun matchesGemma4Mt6897SectionArtifactsAndRoles() {
        assertEquals(
            com.example.engine.Gemma4SectionRole.SECTION_4,
            MediaTekNpuProbe.matchSectionRole("Section4_mt6897.tflite")
        )
        assertEquals(
            com.example.engine.Gemma4SectionRole.SECTION_5,
            MediaTekNpuProbe.matchSectionRole("Section5_TFLiteModel_tf_lite_vision_adapter_mt6897.tflite")
        )
        assertEquals(
            com.example.engine.Gemma4SectionRole.SECTION_7,
            MediaTekNpuProbe.matchSectionRole("Section7_mt6897_fixed.tflite")
        )
        assertEquals(
            com.example.engine.Gemma4SectionRole.SECTION_8,
            MediaTekNpuProbe.matchSectionRole("Section8_mt6897.tflite")
        )
        assertNull(MediaTekNpuProbe.matchSectionRole("gemma4.litertlm"))

        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val sections = MediaTekNpuProbe.scanStagedSections(ctx)
        assertEquals(6, sections.size)
        assertFalse(sections.first { it.role == com.example.engine.Gemma4SectionRole.SECTION_0 }.role.isNpuTarget)
        assertFalse(sections.first { it.role == com.example.engine.Gemma4SectionRole.SECTION_3 }.role.isNpuTarget)
        assertTrue(sections.first { it.role == com.example.engine.Gemma4SectionRole.SECTION_7 }.role.isNpuTarget)
    }

    @Test
    fun resolvesDispatchDirsAndClassifiesAbiAndSelinuxErrors() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals(
            MediaTekNpuProbe.STAGED_TMP_DIR,
            MediaTekNpuProbe.resolveDispatchDir(ctx, com.example.model.NpuDispatchSource.LOCAL_TMP_STAGED)
        )
        assertTrue(
            MediaTekNpuProbe.resolveDispatchDir(ctx, com.example.model.NpuDispatchSource.APP_PRIVATE_COPY)
                .endsWith("npu_dispatch")
        )

        val abiErr = MediaTekNpuProbe.classifyAbiOrDelegateError(
            IllegalStateException("Unsupported dispatch runtime version 2.4.1")
        )
        assertEquals("DISPATCH_ABI_MISMATCH", abiErr.category)

        val neuronErr = MediaTekNpuProbe.classifyAbiOrDelegateError(
            IllegalStateException("Neuron SDK version check failed")
        )
        assertEquals("NEURON_SDK_MISMATCH", neuronErr.category)

        val selinuxErr = MediaTekNpuProbe.classifyAbiOrDelegateError(
            UnsatisfiedLinkError("dlopen failed: couldn't map \"/data/local/tmp/gemma4_mt6897/libLiteRtDispatch_MediaTek.so\": Permission denied")
        )
        assertEquals("SELINUX_DLOPEN_BLOCKED", selinuxErr.category)

        val opErr = MediaTekNpuProbe.classifyAbiOrDelegateError(
            RuntimeException("Encountered unresolved custom op: DISPATCH_OP")
        )
        assertEquals("UNRESOLVED_DISPATCH_OP", opErr.category)

        MediaTekNpuProbe.clearAbiLogs()
        MediaTekNpuProbe.appendAbiLog("TestRunner", "INFO", "mt6897 probe ready")
        assertTrue(MediaTekNpuProbe.formatAbiLogsForCopy().contains("mt6897 probe ready"))

        val scanTmp = MediaTekNpuProbe.scanEnvironment(ctx, com.example.model.NpuDispatchSource.LOCAL_TMP_STAGED)
        assertTrue(scanTmp.systemLibraries.any { it.path == "/vendor/lib64/libneuron_runtime.so" })
        assertTrue(scanTmp.systemLibraries.any { it.path == "/vendor/lib64/libneuron_runtime.7.so" })
        assertFalse(scanTmp.bundledDispatchFound)
    }
}
