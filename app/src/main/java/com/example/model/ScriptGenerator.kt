package com.example.model

object ScriptGenerator {

    fun generateKotlinConfig(config: TuningConfig): String {
        val backendExpr = when (config.preferredBackend) {
            BackendMode.CPU -> "Backend.CPU(numOfThreads = ${config.cpuThreads})"
            BackendMode.GPU -> "Backend.GPU()"
            BackendMode.HYBRID -> "Backend.GPU() // Prefill stage, then swap to Backend.CPU(numOfThreads = ${config.cpuThreads})"
            BackendMode.NPU -> "Backend.NPU(nativeLibraryDir = context.applicationInfo.nativeLibraryDir)"
        }
        val cacheExpr = if (config.enableDiskCache) "context.cacheDir.absolutePath" else "\":nocache\""
        val actExpr = when (config.activationType) {
            EngineActivationType.AUTO -> "null"
            EngineActivationType.FLOAT16 -> "ActivationDataType.FLOAT16"
            EngineActivationType.INT16 -> "ActivationDataType.INT16"
            EngineActivationType.INT8 -> "ActivationDataType.INT8"
            EngineActivationType.FLOAT32 -> "ActivationDataType.FLOAT32"
        }
        val specModeExpr = "SpeculativeDecodingMode.${config.speculativeMode.name}"
        val lenienceExpr = if (config.speculativeMode == SpeculativeMode.OFF) "null" else "${String.format("%.2f", config.speculativeLenience)}f"

        return buildString {
            appendLine("// Agnite RT — LiteRT-LM 0.21.0 engine flags (Poco X6 Pro 5G)")
            appendLine("@OptIn(ExperimentalApi::class)")
            appendLine("ExperimentalFlags.enableBenchmark = true")
            appendLine("ExperimentalFlags.enableYnnpack = ${config.enableYnnpack}")
            appendLine("ExperimentalFlags.gpuUseIrModel = ${config.gpuUseIrModel}")
            appendLine("ExperimentalFlags.filterChannelContentFromKvCache = ${config.filterKvChannels}")
            appendLine("ExperimentalFlags.enableSpeculativeDecoding = ${config.speculativeMode != SpeculativeMode.OFF}")
            appendLine()
            appendLine("val specConfig = SpeculativeDecodingConfig(")
            appendLine("    mode = $specModeExpr,")
            appendLine("    lenience = $lenienceExpr")
            appendLine(")")
            appendLine()
            appendLine("val engineConfig = EngineConfig(")
            appendLine("    modelPath = localModelFile.absolutePath,")
            appendLine("    backend = $backendExpr,")
            appendLine("    cacheDir = $cacheExpr,")
            appendLine("    maxNumTokens = ${config.maxContextTokens},")
            appendLine("    activationDataType = $actExpr,")
            appendLine("    speculativeDecodingConfig = specConfig")
            appendLine(")")
            appendLine()
            appendLine("val engine = Engine(engineConfig).apply { initialize() }")
            appendLine("val conversationConfig = ConversationConfig(")
            appendLine("    samplerConfig = SamplerConfig(")
            appendLine("        topK = ${config.topK},")
            appendLine("        topP = ${String.format("%.2f", config.topP)},")
            appendLine("        temperature = ${String.format("%.2f", config.temperature)}")
            appendLine("    ),")
            appendLine("    speculativeDecodingConfig = specConfig")
            appendLine(")")
        }
    }

    fun generateManifestSnippet(): String = """
        <!-- Required inside <application> for Mali-G615 MC6 OpenCL GPU acceleration -->
        <application
            android:largeHeap="true"
            ... >

            <uses-native-library
                android:name="libvndksupport.so"
                android:required="false" />
            <uses-native-library
                android:name="libOpenCL.so"
                android:required="false" />
        </application>
    """.trimIndent()

    fun generateAdbProfilingScript(config: TuningConfig): String {
        val affinityMask = when (config.cpuThreads) {
            1 -> "80" // Prime A715 @ 3.35 GHz (cpu7)
            2 -> "C0" // cpu6-cpu7
            3 -> "E0" // cpu5-cpu7
            4 -> "F0" // All 4x Cortex-A715 big cores (cpu4-cpu7)
            else -> "FF" // All 8 cores (warning: includes A510 stragglers)
        }
        return buildString {
            appendLine("# Poco X6 Pro 5G (Dimensity 8300-Ultra) benchmark shell checks")
            appendLine("adb shell getprop ro.soc.model")
            appendLine("adb shell cat /sys/devices/system/cpu/cpu4/cpufreq/scaling_cur_freq")
            appendLine("adb shell cat /sys/devices/system/cpu/cpu7/cpufreq/scaling_cur_freq")
            appendLine("adb shell dumpsys thermalservice | grep -E 'Temperature|Status'")
            appendLine("adb shell ls -l /vendor/lib64/libOpenCL.so /vendor/lib64/libneuron_adapter*.so")
            appendLine()
            appendLine("# Pin native LiteRT-LM CLI test to mask 0x$affinityMask (${config.cpuThreads} threads)")
            appendLine("adb shell taskset $affinityMask ./litert_lm_benchmark \\")
            appendLine("  --model=/data/local/tmp/gemma-4-e2b-it.litertlm \\")
            appendLine("  --num_cpu_threads=${config.cpuThreads} \\")
            appendLine("  --max_num_tokens=${config.maxContextTokens} \\")
            appendLine("  --prompt_length=${config.promptTokensModel} \\")
            appendLine("  --cache_dir=${if (config.enableDiskCache) "/data/local/tmp/cache" else ":nocache"}")
        }
    }
}
