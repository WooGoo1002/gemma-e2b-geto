package com.example.engine

import android.content.Context
import com.example.model.NpuDispatchSource
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment

/**
 * Executes standalone AOT-compiled Gemma 4 mt6897 `.tflite` multimodal sections
 * (Vision Encoder/Adapter & Audio Encoder/Adapter) via `litert-api` `Environment` +
 * `CompiledModel(Accelerator.NPU, Accelerator.CPU)` so restored BOOL/INT8 fallback ops
 * stay on CPU while `DISPATCH_OP` partitions execute on MediaTek NeuroPilot NPU 780.
 */
object NpuSectionRunner {

    fun testSectionExecution(
        context: Context,
        section: NpuSectionArtifactStatus,
        dispatchSource: NpuDispatchSource
    ): NpuSectionArtifactStatus {
        if (!section.role.isNpuTarget) {
            return section.copy(
                isTesting = false,
                testPassed = true,
                errorNote = "CPU/GPU section (intentionally kept off NPU)."
            )
        }
        val path = section.resolvedPath
        if (path.isNullOrBlank() || !section.readable) {
            val msg = section.errorNote ?: "Section .tflite file is missing or unreadable."
            MediaTekNpuProbe.appendAbiLog(section.role.sectionLabel, "WARN", msg)
            return section.copy(
                isTesting = false,
                testPassed = false,
                errorNote = msg
            )
        }

        val dispatchDir = MediaTekNpuProbe.resolveDispatchDir(context, dispatchSource)
        val compilerPluginDir = MediaTekNpuProbe.resolveCompilerPluginDir(context, dispatchSource)
        MediaTekNpuProbe.appendAbiLog(
            section.role.sectionLabel,
            "INFO",
            "Initializing LiteRT Environment dispatchDir=$dispatchDir compilerDir=$compilerPluginDir file=${section.role.expectedFileName}"
        )

        val optionsMap = buildMap {
            if (dispatchDir.isNotBlank()) {
                put(Environment.Option.DispatchLibraryDir, dispatchDir)
            }
            if (compilerPluginDir.isNotBlank()) {
                put(Environment.Option.CompilerPluginLibraryDir, compilerPluginDir)
            }
        }

        return try {
            MediaTekNpuProbe.markNativeStep(context, "Environment.create(dispatchDir=$dispatchDir) [${section.role.sectionLabel}]")
            val env = try {
                Environment.create(context, optionsMap)
            } finally {
                MediaTekNpuProbe.clearNativeStep(context)
            }

            env.use { activeEnv ->
                val available = runCatching { activeEnv.getAvailableAccelerators() }
                    .getOrDefault(emptySet())
                MediaTekNpuProbe.appendAbiLog(
                    section.role.sectionLabel,
                    "INFO",
                    "Environment accelerators=${available.joinToString(",") { it.name }}"
                )
                if (!available.contains(Accelerator.NPU)) {
                    MediaTekNpuProbe.appendAbiLog(
                        section.role.sectionLabel,
                        "WARN",
                        "Accelerator.NPU not reported by Environment; attempting CompiledModel(NPU, CPU) fallback check."
                    )
                }

                val compileStartNs = System.nanoTime()
                MediaTekNpuProbe.markNativeStep(context, "CompiledModel.create(${section.role.expectedFileName}, NPU+CPU)")
                val model = try {
                    CompiledModel.create(
                        path,
                        CompiledModel.Options(Accelerator.NPU, Accelerator.CPU),
                        activeEnv
                    )
                } finally {
                    MediaTekNpuProbe.clearNativeStep(context)
                }
                val compileMs = ((System.nanoTime() - compileStartNs) / 1_000_000L).coerceAtLeast(1L)

                model.use { compiled ->
                    val fullyAcc = runCatching { compiled.isFullyAccelerated() }.getOrDefault(false)
                    val nonCpuFullyAcc = runCatching { compiled.isNonCpuFullyAccelerated() }.getOrDefault(false)

                    val inputBuffers = compiled.createInputBuffers()
                    val outputBuffers = compiled.createOutputBuffers()
                    try {
                        val runStartNs = System.nanoTime()
                        MediaTekNpuProbe.markNativeStep(context, "CompiledModel.run(${section.role.sectionLabel})")
                        try {
                            compiled.run(inputBuffers, outputBuffers)
                        } finally {
                            MediaTekNpuProbe.clearNativeStep(context)
                        }
                        val wallRunMs = (System.nanoTime() - runStartNs) / 1_000_000.0
                        val nativeNs = runCatching { compiled.lastNativeInferenceDurationNanoseconds }.getOrDefault(-1L)
                        val inferMs = if (nativeNs > 0L) nativeNs / 1_000_000.0 else wallRunMs

                        MediaTekNpuProbe.appendAbiLog(
                            section.role.sectionLabel,
                            "OK",
                            "Smoke test (zeroed input) OK in ${String.format("%.2f", inferMs)} ms (compile ${compileMs} ms) • fullyAcc=$fullyAcc nonCpuAcc=$nonCpuFullyAcc"
                        )
                        section.copy(
                            isTesting = false,
                            testPassed = true,
                            compileMs = compileMs,
                            inferenceMs = inferMs,
                            fullyAccelerated = fullyAcc,
                            nonCpuFullyAccelerated = nonCpuFullyAcc,
                            errorNote = null
                        )
                    } finally {
                        inputBuffers.forEach { runCatching { it.close() } }
                        outputBuffers.forEach { runCatching { it.close() } }
                    }
                }
            }
        } catch (t: Throwable) {
            val classified = MediaTekNpuProbe.classifyAbiOrDelegateError(t)
            val fullMsg = "${classified.headline}: ${t.localizedMessage ?: t.javaClass.simpleName}"
            MediaTekNpuProbe.appendAbiLog(
                section.role.sectionLabel,
                "ERROR",
                "[${classified.category}] $fullMsg -> ${classified.remediation}"
            )
            section.copy(
                isTesting = false,
                testPassed = false,
                errorNote = "$fullMsg\n${classified.remediation}"
            )
        }
    }
}
