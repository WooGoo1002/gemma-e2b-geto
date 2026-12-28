package com.example.model

data class PlaybookItem(
    val id: String,
    val title: String,
    val category: String,
    val impactBadge: String,
    val targetMetric: String,
    val summary: String,
    val technicalDetail: String
)

object PlaybookContent {
    val items: List<PlaybookItem> = listOf(
        PlaybookItem(
            id = "a715_pinning",
            title = "Pin CPU Decode to 4x Cortex-A715",
            category = "CPU / YNNPACK",
            impactBadge = "+40–80% Decode",
            targetMetric = "Beats 15 t/s CPU",
            summary = "Dimensity 8300-Ultra pairs 4 big A715 cores (3.2–3.35 GHz) with 4 little A510 cores (2.2 GHz). Using 8 threads stalls barrier syncs on A510 cores and thrashes the 4 MB L3 cache.",
            technicalDetail = "Keep numOfThreads = 4 so YNNPACK/XNNPACK schedules exclusively across the A715 Armv9 cluster with SDOT/I8MM/FP16 kernels. On Android shell runs, affinity mask 0xF0 locks threads to cpu4..cpu7."
        ),
        PlaybookItem(
            id = "gpu_opencl_cache",
            title = "Persist OpenCL Shader & Weight Cache",
            category = "GPU / Mali-G615",
            impactBadge = "+2.2x Prefill",
            targetMetric = "Beats 400 t/s GPU",
            summary = "Mali-G615 MC6 pays steep cold shader compile penalties on first run. Supplying a writable cacheDir eliminates repeat OpenCL compilation and unlocks full FP16/INT4 prefill throughput.",
            technicalDetail = "Always declare optional libOpenCL.so and libvndksupport.so in AndroidManifest.xml and point EngineConfig.cacheDir to context.cacheDir.absolutePath."
        ),
        PlaybookItem(
            id = "hybrid_split",
            title = "GPU Prefill + CPU Decode Hybrid Split",
            category = "Hybrid Strategy",
            impactBadge = "Best Overall",
            targetMetric = "Beats Both Records",
            summary = "Prefill is compute-bound (Mali-G615 shines at 900–1,400+ t/s). Single-token decode is memory-bandwidth-bound and hit by Valhall OpenCL dispatch latency — tuned 4xA715 CPU avoids that overhead.",
            technicalDetail = "Measure handoff/switch cost honestly. Even with a 40–95 ms boundary cost, splitting long prompts (512–2048 tokens) slashes TTFT dramatically while keeping sustained decode ahead of GPU-only runs."
        ),
        PlaybookItem(
            id = "ple_residency",
            title = "Exploit Gemma 4 E2B Per-Layer Embeddings",
            category = "Memory Layout",
            impactBadge = "12 GB Advantage",
            targetMetric = "LPDDR5X Efficiency",
            summary = "E2B stores ~5.1B total params (~2.58 GB in 4-bit) but only executes ~2.3B effective compute params per token because Per-Layer Embeddings (PLE) are sparse lookups.",
            technicalDetail = "Your 12 GB RAM Poco X6 Pro keeps both active FFN/attention weights and PLE tables resident with zero swap pressure. Only one LiteRT-LM Engine stays loaded during 3-way races to respect per-app LMK limits."
        ),
        PlaybookItem(
            id = "kv_sharing",
            title = "Cap Context to Leverage 20/35 KV Sharing",
            category = "KV Cache",
            impactBadge = "-57% KV Memory",
            targetMetric = "Sustained Decode",
            summary = "Gemma 4 E2B shares KV projections across 20 of 35 layers and uses a 4:1 local-to-global pattern with a 512-token sliding window on local layers.",
            technicalDetail = "Keeping maxNumTokens at 2048–4096 cuts bandwidth reads per decoded token and avoids thermal spikes caused by scanning oversized attention caches."
        ),
        PlaybookItem(
            id = "thermal_headroom",
            title = "Manage Dimensity 8300-Ultra Thermal Envelope",
            category = "Thermals",
            impactBadge = "Stability",
            targetMetric = "No Throttling",
            summary = "Running CPU + GPU back-to-back in a sustained race heats the SoC quickly, dropping LPDDR5X and A715 boost clocks by 20–30% past 42 °C battery temp.",
            technicalDetail = "Watch the live thermal pill in Telemetry. Allow a brief cool-down pause between 3-way benchmark passes if comparing fine-grained thread counts."
        ),
        PlaybookItem(
            id = "npu_apu780",
            title = "MediaTek APU 780 (NeuroPilot) Readiness",
            category = "NPU Delegate",
            impactBadge = "Future Ceiling",
            targetMetric = "Low Wattage",
            summary = "The Dimensity 8300-Ultra includes MediaTek's APU 780 transformer accelerator, which requires NeuroPilot-compiled model artifacts and vendor libraries.",
            technicalDetail = "EdgeTune G4 probes /vendor/lib64 for Neuron/NeuroPilot delegate libraries directly on your phone. Standard uncompiled .litertlm bundles execute on CPU/GPU until compiled for APU 780."
        )
    )
}
