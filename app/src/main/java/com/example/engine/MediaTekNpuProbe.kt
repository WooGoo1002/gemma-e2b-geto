package com.example.engine

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.example.model.ModelDiagnostics
import com.example.model.NpuDispatchSource
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class NpuLibraryCheck(
    val name: String,
    val path: String,
    val present: Boolean,
    val sizeBytes: Long = 0L,
    val loadStatus: String = "Not probed"
)

enum class NpuModelCompat(val label: String) {
    NO_MODEL("No model loaded"),
    GENERIC_JIT_ONLY("Generic bundle (no AOT NPU bytecode)"),
    MEDIATEK_MATCH("MediaTek AOT Match"),
    MEDIATEK_SOC_MISMATCH("MediaTek AOT (Different SoC)"),
    OTHER_NPU_VENDOR("Non-MediaTek NPU Bundle")
}

data class NpuModelCompatReport(
    val compat: NpuModelCompat,
    val summary: String,
    val detail: String
)

enum class Gemma4SectionRole(
    val sectionLabel: String,
    val componentName: String,
    val expectedFileName: String,
    val targetBackendLabel: String,
    val isNpuTarget: Boolean,
    val note: String
) {
    SECTION_0(
        sectionLabel = "Section 0",
        componentName = "Embedder",
        expectedFileName = "(Uncompiled)",
        targetBackendLabel = "CPU / GPU",
        isNpuTarget = false,
        note = "Remains on CPU/GPU (blocked in NeuroPilot 8.2.30 on large embedding table)"
    ),
    SECTION_3(
        sectionLabel = "Section 3",
        componentName = "LLM",
        expectedFileName = "(Uncompiled)",
        targetBackendLabel = "CPU / GPU",
        isNpuTarget = false,
        note = "Remains on CPU/GPU (NeuronModel_setOperandValue int4 limit in NeuroPilot 8.2.30)"
    ),
    SECTION_4(
        sectionLabel = "Section 4",
        componentName = "Vision Encoder",
        expectedFileName = "Section4_mt6897.tflite",
        targetBackendLabel = "NPU (DISPATCH_OP)",
        isNpuTarget = true,
        note = "219 MB AOT-compiled Vision Encoder"
    ),
    SECTION_5(
        sectionLabel = "Section 5",
        componentName = "Vision Adapter",
        expectedFileName = "Section5_TFLiteModel_tf_lite_vision_adapter_mt6897.tflite",
        targetBackendLabel = "NPU (DISPATCH_OP)",
        isNpuTarget = true,
        note = "4.5 MB AOT-compiled Vision Adapter"
    ),
    SECTION_7(
        sectionLabel = "Section 7",
        componentName = "Audio Encoder",
        expectedFileName = "Section7_mt6897_fixed.tflite",
        targetBackendLabel = "NPU + CPU BOOL",
        isNpuTarget = true,
        note = "148 MB AOT NPU (36 DISPATCH_OP + 26 restored BOOL mask ops)"
    ),
    SECTION_8(
        sectionLabel = "Section 8",
        componentName = "Audio Adapter",
        expectedFileName = "Section8_mt6897.tflite",
        targetBackendLabel = "NPU + CPU INT8",
        isNpuTarget = true,
        note = "4.5 MB AOT NPU (2 DISPATCH_OP + INT8 RESHAPE/CAST)"
    )
}

data class NpuSectionArtifactStatus(
    val role: Gemma4SectionRole,
    val resolvedPath: String? = null,
    val sourceLabel: String = "Not found",
    val sizeBytes: Long = 0L,
    val readable: Boolean = false,
    val isTesting: Boolean = false,
    val testPassed: Boolean? = null,
    val compileMs: Long? = null,
    val inferenceMs: Double? = null,
    val fullyAccelerated: Boolean? = null,
    val nonCpuFullyAccelerated: Boolean? = null,
    val errorNote: String? = null
)

data class NpuAbiErrorClassification(
    val category: String,
    val headline: String,
    val remediation: String
)

data class NpuAbiLogEntry(
    val timestampLabel: String,
    val tag: String,
    val severity: String,
    val message: String
)

data class NpuProbeReport(
    val deviceSoc: String,
    val nativeLibraryDir: String,
    val bundledDispatchFound: Boolean,
    val bundledCompilerFound: Boolean,
    val systemLibraries: List<NpuLibraryCheck>,
    val bundledLibraries: List<NpuLibraryCheck>,
    val preferredAdapterPath: String?,
    val linkerProbeRan: Boolean = false,
    val linkerProbePassed: Boolean = false,
    val linkerProbeDetail: String = "Tap Probe Linker to test live dlopen inside Android 16 sandbox.",
    val previousCrashStep: String? = null,
    val dispatchSourceUsed: NpuDispatchSource = NpuDispatchSource.BUNDLED_APK,
    val activeDispatchDir: String = nativeLibraryDir,
    val activeDispatchHasSo: Boolean = bundledDispatchFound,
    val stagedTmpDirExists: Boolean = false,
    val stagedTmpDispatchFound: Boolean = false,
    val privateDispatchFound: Boolean = false,
    val sampledAtMs: Long = System.currentTimeMillis()
) {
    val hasAnySystemNeuronLib: Boolean
        get() = systemLibraries.any { it.present }

    val hasAidlV9Adapter: Boolean
        get() = systemLibraries.any { it.name == "libneuronusdk_adapter.9.mtk.so" && it.present }

    val readyForDispatch: Boolean
        get() = (bundledDispatchFound || activeDispatchHasSo) && hasAnySystemNeuronLib
}

/**
 * Real MediaTek NeuroPilot NPU 780 (MT6897) diagnostic probe, staged Gemma 4 mt6897
 * artifact scanner, ABI compatibility logger, and synchronous crash-breadcrumb tracker.
 */
object MediaTekNpuProbe {

    private const val PREFS_NAME = "agnite_npu_diagnostics"
    private const val KEY_INFLIGHT_STEP = "npu_inflight_native_step"

    const val DISPATCH_SO = "libLiteRtDispatch_MediaTek.so"
    const val COMPILER_SO = "libLiteRtCompilerPlugin_MediaTek.so"
    const val AIDL_V9_ADAPTER_PATH = "/system_ext/lib64/libneuronusdk_adapter.9.mtk.so"
    const val STAGED_TMP_DIR = "/data/local/tmp/gemma4_mt6897"

    private const val MAX_ABI_LOGS = 80
    private val abiLogLock = Any()
    private val abiLogs = ArrayDeque<NpuAbiLogEntry>(MAX_ABI_LOGS)

    private val SYSTEM_CANDIDATES = listOf(
        "libneuronusdk_adapter.9.mtk.so" to "/system_ext/lib64/libneuronusdk_adapter.9.mtk.so",
        "libneuronusdk_adapter.mtk.so" to "/system_ext/lib64/libneuronusdk_adapter.mtk.so",
        "libneuron_sys_util.mtk.so" to "/system_ext/lib64/libneuron_sys_util.mtk.so",
        "libneuron_runtime.7.so" to "/vendor/lib64/libneuron_runtime.7.so",
        "libneuron_runtime.so" to "/vendor/lib64/libneuron_runtime.so",
        "libneuron_runtime.7.so (mt6897)" to "/vendor/lib64/mt6897/libneuron_runtime.7.so",
        "libneuron_runtime.so (mt6897)" to "/vendor/lib64/mt6897/libneuron_runtime.so",
        "libneuron_adapter_mgvi.so" to "/vendor/lib64/libneuron_adapter_mgvi.so",
        "libneuron_wrapper.so" to "/vendor/lib64/libneuron_wrapper.so",
        "libneuron_platform.so" to "/vendor/lib64/libneuron_platform.so",
        "libneuron_adapter.so" to "/vendor/lib64/libneuron_adapter.so",
        "libneuron_sys_util.mtk.so (vendor)" to "/vendor/lib64/libneuron_sys_util.mtk.so"
    )

    private val SONAME_PROBE_NAMES = mapOf(
        "libneuronusdk_adapter.9.mtk.so" to "neuronusdk_adapter.9.mtk",
        "libneuronusdk_adapter.mtk.so" to "neuronusdk_adapter.mtk",
        "libneuron_sys_util.mtk.so" to "neuron_sys_util.mtk",
        "libneuron_adapter_mgvi.so" to "neuron_adapter_mgvi"
    )

    fun privateDispatchDir(context: Context): File =
        File(context.filesDir, "npu_dispatch").apply { mkdirs() }

    fun privateSectionsDir(context: Context): File =
        File(context.filesDir, "npu_sections").apply { mkdirs() }

    fun resolveDispatchDir(context: Context, source: NpuDispatchSource): String = when (source) {
        NpuDispatchSource.BUNDLED_APK -> context.applicationInfo.nativeLibraryDir.orEmpty()
        NpuDispatchSource.LOCAL_TMP_STAGED -> STAGED_TMP_DIR
        NpuDispatchSource.APP_PRIVATE_COPY -> privateDispatchDir(context).absolutePath
    }

    /**
     * Always prefers the bundled ARM64 compiler plugin inside `nativeLibraryDir` when present,
     * avoiding the host-side x86_64 `libLiteRtCompilerPlugin_MediaTek.so` staged in `/data/local/tmp`.
     */
    fun resolveCompilerPluginDir(context: Context, source: NpuDispatchSource): String {
        val nativeDir = context.applicationInfo.nativeLibraryDir.orEmpty()
        val bundledCompiler = if (nativeDir.isNotBlank()) File(nativeDir, COMPILER_SO) else null
        if (bundledCompiler != null && runCatching { bundledCompiler.isFile && bundledCompiler.length() > 0L }.getOrDefault(false)) {
            return nativeDir
        }
        return resolveDispatchDir(context, source)
    }

    /**
     * Safe filesystem-only scan of bundled/staged LiteRT MediaTek libs and on-device NeuroPilot libs.
     */
    fun scanEnvironment(
        context: Context,
        dispatchSource: NpuDispatchSource = NpuDispatchSource.BUNDLED_APK
    ): NpuProbeReport {
        val nativeDir = context.applicationInfo.nativeLibraryDir.orEmpty()
        val activeDir = resolveDispatchDir(context, dispatchSource)
        val soc = readDeviceSoc()

        val scanDir = activeDir.ifBlank { nativeDir }
        val activeLibs = listOf(DISPATCH_SO, COMPILER_SO).map { fileName ->
            val file = if (scanDir.isNotBlank()) File(scanDir, fileName) else null
            val exists = runCatching { file?.isFile == true && file.length() > 0L }.getOrDefault(false)
            val size = if (exists) runCatching { file!!.length() }.getOrDefault(0L) else 0L
            NpuLibraryCheck(
                name = fileName,
                path = file?.absolutePath ?: "$scanDir/$fileName",
                present = exists,
                sizeBytes = size
            )
        }

        val bundledDispatchPresent = if (nativeDir.isNotBlank()) {
            runCatching { File(nativeDir, DISPATCH_SO).let { it.isFile && it.length() > 0L } }.getOrDefault(false)
        } else false
        val bundledCompilerPresent = if (nativeDir.isNotBlank()) {
            runCatching { File(nativeDir, COMPILER_SO).let { it.isFile && it.length() > 0L } }.getOrDefault(false)
        } else false

        val stagedTmpDirExists = runCatching { File(STAGED_TMP_DIR).exists() }.getOrDefault(false)
        val stagedTmpDispatchFound = runCatching {
            File(STAGED_TMP_DIR, DISPATCH_SO).let { it.isFile && it.canRead() && it.length() > 0L }
        }.getOrDefault(false)
        val privateDispatchFound = runCatching {
            File(privateDispatchDir(context), DISPATCH_SO).let { it.isFile && it.length() > 0L }
        }.getOrDefault(false)

        val systemChecks = SYSTEM_CANDIDATES.map { (name, path) ->
            val file = File(path)
            val exists = runCatching { file.exists() }.getOrDefault(false)
            val size = if (exists) runCatching { file.length() }.getOrDefault(0L) else 0L
            NpuLibraryCheck(
                name = name,
                path = path,
                present = exists,
                sizeBytes = size
            )
        }

        val preferredAdapter = systemChecks.firstOrNull {
            it.present && it.name in setOf(
                "libneuronusdk_adapter.9.mtk.so",
                "libneuronusdk_adapter.mtk.so",
                "libneuron_runtime.7.so",
                "libneuron_adapter_mgvi.so",
                "libneuron_adapter.so"
            )
        }?.path

        return NpuProbeReport(
            deviceSoc = soc,
            nativeLibraryDir = nativeDir,
            bundledDispatchFound = bundledDispatchPresent,
            bundledCompilerFound = bundledCompilerPresent,
            systemLibraries = systemChecks,
            bundledLibraries = activeLibs,
            preferredAdapterPath = preferredAdapter,
            previousCrashStep = peekInflightStep(context),
            dispatchSourceUsed = dispatchSource,
            activeDispatchDir = activeDir,
            activeDispatchHasSo = activeLibs.firstOrNull { it.name == DISPATCH_SO }?.present == true,
            stagedTmpDirExists = stagedTmpDirExists,
            stagedTmpDispatchFound = stagedTmpDispatchFound,
            privateDispatchFound = privateDispatchFound
        )
    }

    /**
     * Tests real in-process dynamic linking of active Dispatch / CompilerPlugin .so files
     * (from nativeLibraryDir, /data/local/tmp/gemma4_mt6897, or filesDir/npu_dispatch)
     * plus the system NeuroPilot adapters inside Android's linker namespace.
     */
    fun probeLinker(
        context: Context,
        dispatchSource: NpuDispatchSource = NpuDispatchSource.BUNDLED_APK
    ): NpuProbeReport {
        val base = scanEnvironment(context, dispatchSource)
        val notes = mutableListOf<String>()
        appendAbiLog("ProbeLinker", "INFO", "Source=${dispatchSource.name} dispatchDir=${base.activeDispatchDir}")

        val updatedActive = base.bundledLibraries.map { check ->
            if (!check.present) {
                val tmpHint = if (dispatchSource == NpuDispatchSource.LOCAL_TMP_STAGED) {
                    "missing/SELinux denied in $STAGED_TMP_DIR"
                } else {
                    "missing in ${base.activeDispatchDir}"
                }
                notes += "${check.name}: $tmpHint"
                appendAbiLog("ProbeLinker", "WARN", "${check.name}: $tmpHint")
                check.copy(loadStatus = "Missing/Denied")
            } else {
                markNativeStep(context, "System.load(${check.path})")
                val res = runCatching { System.load(check.path) }
                clearNativeStep(context)
                if (res.isSuccess) {
                    notes += "${check.name}: LOADED OK"
                    appendAbiLog("ProbeLinker", "OK", "${check.name} loaded from ${base.activeDispatchDir}")
                    check.copy(loadStatus = "Loaded OK")
                } else {
                    val err = res.exceptionOrNull()
                    val msg = err?.message?.take(180) ?: "unknown error"
                    notes += "${check.name}: FAIL ($msg)"
                    val cls = err?.let { classifyAbiOrDelegateError(it) }
                    appendAbiLog(
                        "ProbeLinker",
                        "ERROR",
                        "${check.name} dlopen failed: $msg" + (cls?.let { " [${it.category}] ${it.remediation}" } ?: "")
                    )
                    check.copy(loadStatus = "Failed: $msg")
                }
            }
        }

        var systemAdapterLoaded = false
        val updatedSystem = base.systemLibraries.map { check ->
            val soname = SONAME_PROBE_NAMES[check.name]
            if (soname == null) {
                check
            } else {
                markNativeStep(context, "System.loadLibrary($soname)")
                val byName = runCatching { System.loadLibrary(soname) }
                clearNativeStep(context)
                if (byName.isSuccess) {
                    systemAdapterLoaded = true
                    notes += "${check.name}: OK (namespace)"
                    check.copy(loadStatus = "Loaded OK (namespace)")
                } else if (check.present) {
                    markNativeStep(context, "System.load(${check.path})")
                    val byPath = runCatching { System.load(check.path) }
                    clearNativeStep(context)
                    if (byPath.isSuccess) {
                        systemAdapterLoaded = true
                        notes += "${check.name}: OK (direct path)"
                        check.copy(loadStatus = "Loaded OK (path)")
                    } else {
                        val err = byPath.exceptionOrNull()?.message?.take(140)
                            ?: byName.exceptionOrNull()?.message?.take(140)
                            ?: "blocked"
                        notes += "${check.name}: BLOCKED ($err)"
                        check.copy(loadStatus = "Blocked: $err")
                    }
                } else {
                    val err = byName.exceptionOrNull()?.message?.take(100) ?: "not found"
                    check.copy(loadStatus = "Not found ($err)")
                }
            }
        }

        val dispatchLoaded = updatedActive.firstOrNull { it.name == DISPATCH_SO }?.loadStatus == "Loaded OK"
        val compilerLoaded = updatedActive.firstOrNull { it.name == COMPILER_SO }?.loadStatus == "Loaded OK"
        val passed = dispatchLoaded && systemAdapterLoaded

        val summary = buildString {
            append(if (passed) "LINKER READY" else "LINKER INCOMPLETE")
            append(" • Source: ${dispatchSource.label}")
            append(" • Dispatch: ${if (dispatchLoaded) "OK" else "FAIL"}")
            append(" • Compiler: ${if (compilerLoaded) "OK" else "FAIL"}")
            append(" • Adapter: ${if (systemAdapterLoaded) "OK" else "BLOCKED/MISSING"}")
            if (notes.isNotEmpty()) {
                append("\n")
                append(notes.joinToString("\n"))
            }
        }

        return base.copy(
            bundledLibraries = updatedActive,
            systemLibraries = updatedSystem,
            linkerProbeRan = true,
            linkerProbePassed = passed,
            linkerProbeDetail = summary,
            previousCrashStep = null,
            sampledAtMs = System.currentTimeMillis()
        )
    }

    /**
     * Scans all 6 Gemma 4 mt6897 pipeline sections across app-private storage (`filesDir/npu_sections`)
     * and the ADB-staged directory (`/data/local/tmp/gemma4_mt6897/`), noting SELinux read status.
     */
    fun scanStagedSections(
        context: Context,
        previousResults: List<NpuSectionArtifactStatus> = emptyList()
    ): List<NpuSectionArtifactStatus> {
        val prevByRole = previousResults.associateBy { it.role }
        val privateDir = privateSectionsDir(context)
        val tmpDir = File(STAGED_TMP_DIR)

        return Gemma4SectionRole.entries.map { role ->
            val prev = prevByRole[role]
            if (!role.isNpuTarget) {
                NpuSectionArtifactStatus(
                    role = role,
                    resolvedPath = null,
                    sourceLabel = "CPU / GPU (Monolithic .litertlm)",
                    sizeBytes = 0L,
                    readable = true
                )
            } else {
                val privateFile = findMatchingSectionFile(privateDir, role)
                val tmpFile = findMatchingSectionFile(tmpDir, role)
                val chosen = privateFile ?: tmpFile
                val sourceLabel = when {
                    privateFile != null -> "App Private (files/npu_sections)"
                    tmpFile != null -> "Staged (/data/local/tmp/gemma4_mt6897)"
                    else -> "Missing"
                }
                val exists = chosen != null && runCatching { chosen.exists() }.getOrDefault(false)
                val readable = exists && runCatching { chosen!!.canRead() && chosen.length() > 0L }.getOrDefault(false)
                val size = if (readable) runCatching { chosen!!.length() }.getOrDefault(0L) else 0L
                val seLinuxDenied = exists && !readable
                val preserveTest = prev != null && prev.resolvedPath == chosen?.absolutePath

                NpuSectionArtifactStatus(
                    role = role,
                    resolvedPath = chosen?.absolutePath,
                    sourceLabel = if (seLinuxDenied) "$sourceLabel (SELinux Denied)" else sourceLabel,
                    sizeBytes = size,
                    readable = readable,
                    isTesting = if (preserveTest) prev!!.isTesting else false,
                    testPassed = if (preserveTest) prev!!.testPassed else null,
                    compileMs = if (preserveTest) prev!!.compileMs else null,
                    inferenceMs = if (preserveTest) prev!!.inferenceMs else null,
                    fullyAccelerated = if (preserveTest) prev!!.fullyAccelerated else null,
                    nonCpuFullyAccelerated = if (preserveTest) prev!!.nonCpuFullyAccelerated else null,
                    errorNote = when {
                        seLinuxDenied -> "SELinux blocked reading ${chosen?.absolutePath}. Import via 'Import Section' into private storage."
                        preserveTest -> prev!!.errorNote
                        else -> null
                    }
                )
            }
        }
    }

    private fun findMatchingSectionFile(dir: File, role: Gemma4SectionRole): File? {
        if (!role.isNpuTarget) return null
        val exact = File(dir, role.expectedFileName)
        if (runCatching { exact.exists() && exact.isFile }.getOrDefault(false)) return exact
        val candidates = runCatching { dir.listFiles()?.toList().orEmpty() }.getOrDefault(emptyList())
        return candidates.firstOrNull { file ->
            file.isFile && matchSectionRole(file.name) == role
        }
    }

    fun matchSectionRole(fileName: String): Gemma4SectionRole? {
        val lower = fileName.trim().lowercase()
        if (!lower.endsWith(".tflite")) return null
        return when {
            lower == Gemma4SectionRole.SECTION_4.expectedFileName.lowercase() ||
                lower.startsWith("section4") -> Gemma4SectionRole.SECTION_4
            lower == Gemma4SectionRole.SECTION_5.expectedFileName.lowercase() ||
                lower.startsWith("section5") ||
                lower.contains("vision_adapter") -> Gemma4SectionRole.SECTION_5
            lower == Gemma4SectionRole.SECTION_7.expectedFileName.lowercase() ||
                (lower.startsWith("section7") && lower.contains("fixed")) ||
                lower.startsWith("section7") ||
                lower.contains("audio_encoder") -> Gemma4SectionRole.SECTION_7
            lower == Gemma4SectionRole.SECTION_8.expectedFileName.lowercase() ||
                lower.startsWith("section8") ||
                lower.contains("audio_adapter") -> Gemma4SectionRole.SECTION_8
            else -> null
        }
    }

    /**
     * Imports a user-selected `.tflite` section (via SAF photo/document picker) into `filesDir/npu_sections/`
     * so SELinux allows full read + mmap + LiteRT CompiledModel loading.
     */
    fun importSectionFromUri(context: Context, uri: Uri): NpuSectionArtifactStatus {
        val resolver = context.contentResolver
        var displayName = "npu_section.tflite"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && !c.isNull(idx)) {
                    displayName = c.getString(idx)
                }
            }
        }
        val cleanName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        if (!cleanName.lowercase().endsWith(".tflite")) {
            throw IllegalArgumentException("Expected a .tflite NPU section file (got: $displayName).")
        }
        val matchedRole = matchSectionRole(cleanName)
            ?: throw IllegalArgumentException(
                "Unrecognized section filename '$displayName'. Expected Section4, Section5, Section7, or Section8 .tflite."
            )

        val destDir = privateSectionsDir(context)
        val destFile = File(destDir, matchedRole.expectedFileName)
        val partFile = File(destDir, "${matchedRole.expectedFileName}.part")
        resolver.openInputStream(uri)?.use { input ->
            FileOutputStream(partFile).use { output ->
                input.copyTo(output, 256 * 1024)
                output.flush()
            }
        } ?: throw IllegalStateException("Could not read selected .tflite file.")

        if (destFile.exists()) destFile.delete()
        if (!partFile.renameTo(destFile)) {
            partFile.copyTo(destFile, overwrite = true)
            partFile.delete()
        }
        appendAbiLog(
            "SectionImport",
            "OK",
            "Imported ${matchedRole.sectionLabel} (${matchedRole.componentName}) -> ${destFile.name} (${formatCompactByteSize(destFile.length())})"
        )
        return NpuSectionArtifactStatus(
            role = matchedRole,
            resolvedPath = destFile.absolutePath,
            sourceLabel = "App Private (files/npu_sections)",
            sizeBytes = destFile.length(),
            readable = true
        )
    }

    /**
     * Attempts to copy staged MediaTek dispatch & compiler `.so` files from `/data/local/tmp/gemma4_mt6897/`
     * (or falls back to the bundled APK 2.5.0 `.so` libs if SELinux denies reading `/data/local/tmp/`)
     * into `filesDir/npu_dispatch/`.
     */
    fun copyStagedLibsToPrivate(context: Context): Pair<Boolean, String> {
        val destDir = privateDispatchDir(context)
        val nativeDir = context.applicationInfo.nativeLibraryDir.orEmpty()
        var copiedFromTmp = 0
        var copiedFromBundled = 0
        val errors = mutableListOf<String>()

        listOf(DISPATCH_SO, COMPILER_SO).forEach { name ->
            val tmpFile = File(STAGED_TMP_DIR, name)
            val bundledFile = if (nativeDir.isNotBlank()) File(nativeDir, name) else null
            val target = File(destDir, name)
            when {
                runCatching { tmpFile.isFile && tmpFile.canRead() && tmpFile.length() > 0L }.getOrDefault(false) -> {
                    runCatching {
                        tmpFile.copyTo(target, overwrite = true)
                        target.setReadable(true, false)
                        target.setExecutable(true, false)
                        copiedFromTmp++
                    }.onFailure { err ->
                        errors += "$name from /tmp: ${err.message}"
                    }
                }
                bundledFile != null && runCatching { bundledFile.isFile && bundledFile.canRead() && bundledFile.length() > 0L }.getOrDefault(false) -> {
                    runCatching {
                        bundledFile.copyTo(target, overwrite = true)
                        target.setReadable(true, false)
                        target.setExecutable(true, false)
                        copiedFromBundled++
                    }.onFailure { err ->
                        errors += "$name from APK: ${err.message}"
                    }
                }
                else -> {
                    errors += "$name not readable in /data/local/tmp or nativeLibraryDir"
                }
            }
        }

        val wxNote = "Note: Android 10+ W^X (SELinux) blocks dlopen() from writable filesDir; use Bundled APK (2.5.0) for executable dispatch."
        val detail = when {
            copiedFromTmp > 0 -> "Copied $copiedFromTmp staged 2.4.1 .so file(s) from $STAGED_TMP_DIR into ${destDir.absolutePath}. $wxNote"
            copiedFromBundled > 0 -> "SELinux blocked $STAGED_TMP_DIR; copied $copiedFromBundled bundled 2.5.0 .so file(s) into ${destDir.absolutePath}. $wxNote"
            else -> "Failed to populate ${destDir.absolutePath}: ${errors.joinToString("; ")}"
        }
        val ok = copiedFromTmp > 0 || copiedFromBundled > 0
        appendAbiLog("DispatchCopy", if (ok) "WARN" else "WARN", detail)
        return ok to detail
    }

    /**
     * Classifies LiteRT / LiteRT-LM delegate and engine initialization exceptions so ABI mismatches
     * ("Unsupported dispatch runtime version", "Neuron SDK version check"), SELinux denials, and
     * unresolved DISPATCH_OP graphs surface clearly in NPU Lab.
     */
    fun classifyAbiOrDelegateError(err: Throwable): NpuAbiErrorClassification {
        val chain = generateSequence(err) { it.cause }.mapNotNull { it.message }.joinToString(" | ")
        val lower = chain.lowercase()
        return when {
            lower.contains("unsupported dispatch runtime version") ||
                (lower.contains("dispatch") && lower.contains("version")) -> NpuAbiErrorClassification(
                category = "DISPATCH_ABI_MISMATCH",
                headline = "Unsupported dispatch runtime version",
                remediation = "Staged 2.4.1 $DISPATCH_SO does not match LiteRT 2.5.0 ABI. Switch Dispatch Source to 'Bundled APK (2.5.0)'."
            )
            lower.contains("neuron sdk") ||
                (lower.contains("neuron") && lower.contains("version")) ||
                lower.contains("incompatible neuron") -> NpuAbiErrorClassification(
                category = "NEURON_SDK_MISMATCH",
                headline = "Neuron SDK version check failed",
                remediation = "Device /vendor/lib64 NeuroPilot SDK version differs from AOT/runtime target. Inspect vendor Neuron libs above."
            )
            lower.contains("permission denied") ||
                lower.contains("selinux") ||
                lower.contains("dlopen failed") -> NpuAbiErrorClassification(
                category = "SELINUX_DLOPEN_BLOCKED",
                headline = "SELinux blocked reading or dlopen() on /data/local/tmp",
                remediation = "Use 'Bundled APK (2.5.0)' for dispatch libs and 'Import Section' for .tflite files into app-private storage."
            )
            lower.contains("dispatch_op") ||
                lower.contains("unresolved custom op") -> NpuAbiErrorClassification(
                category = "UNRESOLVED_DISPATCH_OP",
                headline = "DISPATCH_OP custom op failed to prepare",
                remediation = "$DISPATCH_SO was not loaded from dispatchDir or the AOT bytecode could not initialize on NPU."
            )
            lower.contains("neuronmodel_setoperandvalue") -> NpuAbiErrorClassification(
                category = "NEURON_OPERAND_LIMIT",
                headline = "NeuronModel_setOperandValue limit hit",
                remediation = "Section 0 (Embedder) / Section 3 (LLM) large int4 tensors must remain routed to CPU/GPU."
            )
            else -> NpuAbiErrorClassification(
                category = "DELEGATE_INIT_ERROR",
                headline = err.javaClass.simpleName.ifBlank { "NPU Error" },
                remediation = chain.take(220).ifBlank { "Check NPU ABI log details." }
            )
        }
    }

    fun appendAbiLog(tag: String, severity: String, message: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        synchronized(abiLogLock) {
            if (abiLogs.size >= MAX_ABI_LOGS) {
                abiLogs.removeFirst()
            }
            abiLogs.addLast(
                NpuAbiLogEntry(
                    timestampLabel = ts,
                    tag = tag,
                    severity = severity,
                    message = message.trim()
                )
            )
        }
    }

    fun getAbiLogs(): List<NpuAbiLogEntry> = synchronized(abiLogLock) { abiLogs.toList() }

    fun clearAbiLogs() {
        synchronized(abiLogLock) {
            abiLogs.clear()
        }
    }

    fun formatAbiLogsForCopy(): String {
        val snapshot = getAbiLogs()
        if (snapshot.isEmpty()) return "No NPU ABI/delegate events recorded yet."
        return snapshot.joinToString("\n") { "[${it.timestampLabel}] [${it.severity}] ${it.tag}: ${it.message}" }
    }

    /**
     * Classifies whether the imported .litertlm contains precompiled AOT bytecode matching this SoC.
     */
    fun classifyModelCompatibility(
        diagnostics: ModelDiagnostics?,
        deviceSoc: String
    ): NpuModelCompatReport {
        if (diagnostics == null) {
            return NpuModelCompatReport(
                compat = NpuModelCompat.NO_MODEL,
                summary = "Import a .litertlm model to inspect NPU bytecode",
                detail = "LiteRT-LM reads npuBrand and socName straight from the model metadata header."
            )
        }
        val brand = diagnostics.npuBrand.trim().uppercase()
        val modelSoc = diagnostics.socName.trim()
        val normalizedDeviceSoc = deviceSoc.trim().lowercase()
        val normalizedModelSoc = modelSoc.lowercase()
        val advertisesNpu = diagnostics.supportedTextBackends.any { it.equals("NPU", ignoreCase = true) }

        return when {
            brand == "MEDIATEK" -> {
                val socMatches = modelSoc.isBlank() ||
                    normalizedDeviceSoc.contains(normalizedModelSoc) ||
                    normalizedModelSoc.contains("mt6897") && isMt6897Family(normalizedDeviceSoc) ||
                    normalizedModelSoc.contains("8300") && isMt6897Family(normalizedDeviceSoc)
                if (socMatches) {
                    NpuModelCompatReport(
                        compat = NpuModelCompat.MEDIATEK_MATCH,
                        summary = "MediaTek AOT bundle ready (${modelSoc.ifBlank { "generic MTK" }})",
                        detail = "Compiled specifically for MediaTek NeuroPilot. LiteRT Dispatch can load TF_LITE_AUX directly onto NPU 780."
                    )
                } else {
                    NpuModelCompatReport(
                        compat = NpuModelCompat.MEDIATEK_SOC_MISMATCH,
                        summary = "MediaTek bundle targets $modelSoc (device: ${deviceSoc.ifBlank { "unknown" }})",
                        detail = "AOT NeuroPilot bytecode is SoC-locked; running on a different Dimensity chip will fail bytecode verification."
                    )
                }
            }
            brand.isNotEmpty() && brand != "UNKNOWN" -> {
                NpuModelCompatReport(
                    compat = NpuModelCompat.OTHER_NPU_VENDOR,
                    summary = "Compiled for $brand NPU (${modelSoc.ifBlank { "unknown SoC" }})",
                    detail = "This model targets a different NPU vendor and cannot execute on MediaTek NPU 780."
                )
            }
            advertisesNpu -> {
                NpuModelCompatReport(
                    compat = NpuModelCompat.MEDIATEK_MATCH,
                    summary = "Model declares NPU backend support",
                    detail = "Attempting Backend.NPU(dispatchDir) will dispatch through libLiteRtDispatch_MediaTek.so."
                )
            }
            else -> {
                NpuModelCompatReport(
                    compat = NpuModelCompat.GENERIC_JIT_ONLY,
                    summary = "Generic LLM bundle (no AOT NPU bytecode in .litertlm)",
                    detail = "Section 0 (Embedder) and Section 3 (LLM) run on CPU/GPU. Imported mt6897 .tflite sections below can be smoke-tested independently via LiteRT CompiledModel."
                )
            }
        }
    }

    fun isMt6897Family(raw: String): Boolean {
        val lower = raw.lowercase()
        return lower.contains("mt6897") ||
            lower.contains("8300") ||
            lower.contains("duchamp") ||
            lower.contains("2311drk48")
    }

    fun markNativeStep(context: Context, step: String) {
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_INFLIGHT_STEP, step)
                .commit()
        }
    }

    fun clearNativeStep(context: Context) {
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_INFLIGHT_STEP)
                .commit()
        }
    }

    fun peekInflightStep(context: Context): String? = runCatching {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_INFLIGHT_STEP, null)
            ?.takeIf { it.isNotBlank() }
    }.getOrNull()

    fun consumePreviousNativeCrashStep(context: Context): String? {
        val step = peekInflightStep(context)
        if (step != null) {
            clearNativeStep(context)
        }
        return step
    }

    fun formatCompactByteSize(bytes: Long): String = when {
        bytes <= 0L -> "0 B"
        bytes >= 1_048_576L -> String.format("%.2f MB", bytes / 1_048_576.0)
        bytes >= 1_024L -> String.format("%.0f KB", bytes / 1_024.0)
        else -> "$bytes B"
    }

    private fun readDeviceSoc(): String {
        val sdkSoc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.takeIf { it.isNotBlank() && it != "unknown" }
        } else null
        return sdkSoc ?: Build.HARDWARE.orEmpty().ifBlank { "unknown" }
    }
}
