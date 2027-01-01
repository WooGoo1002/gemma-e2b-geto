# Agnite RT

An on-device Android LLM runtime and character roleplay client built with **Kotlin**, **Jetpack Compose**, **LiteRT-LM**, **MediaTek NPU probing**, and **Sherpa-ONNX** neural TTS. All model inference, voice synthesis, and character data stay locally on the device.

## Features

- **Local LLM Chat & Multimodal Attachments** — Runs `.litertlm` models directly on-device with streaming generation, context-window tuning, sampler controls (temperature, Top-P, Top-K, repetition penalty), thinking toggle, and optional zero-key RSS web search.
- **Character Shelf (Tavern / ChatterUI V1, V2, V3)** — Import single `.png`/`.json` character cards or browse an entire folder with streaming PNG metadata scanning, cached token counts, and color-coded context-budget indicators (`Fits well`, `Near cap`, `Tight / Over`). Export cards as V2 JSON/PNG and chat history in standard JSONL/JSON or plain text.
- **Roleplay Boost** — Per-card and global roleplay guidance presets with configurable style profiles, high initiative, mature/NSFW mode, dynamic pacing, scene grounding, anti-slop repetition control, and creative sampler unlocks.
- **Real-Time Voice Call Mode** — Spoken-first call prompt tuning, pre-call session warmup screen, Android `SpeechRecognizer` input, and selectable system or on-device neural TTS (Sherpa-ONNX with KittenTTS Nano v0.8 / Kokoro packs) with barge-in support.
- **Transcribe Studio** — Live speech capture with deterministic filler cleanup and optional local model punctuation polish.
- **Engine Arena, Roofline & NPU Diagnostics** — Benchmark backends, monitor bandwidth/tokens-per-second telemetry, and probe/stage MediaTek NPU section artifacts.
- **Local API Server** — Expose the loaded on-device model over OpenAI-compatible (`/v1/chat/completions`, `/v1/completions`), `/completion`, and Ollama-style (`/api/generate`) endpoints on your local network.

## Hardware Target

Default tuning and NPU probing are calibrated for **Poco X6 Pro 5G (MediaTek Dimensity 8300-Ultra / MT6897)** running **Android arm64-v8a**.

To port or tune for another device:
- Update NPU section matching and chip notes in `app/src/main/java/com/example/engine/MediaTekNpuProbe.kt` and `NpuSectionRunner.kt`.
- Adjust default sampler/backend heuristics in `app/src/main/java/com/example/engine/HybridOptimizer.kt`.
- Keep `packaging.jniLibs.useLegacyPackaging = true` in `app/build.gradle.kts` so vendor dispatch/compiler `.so` libraries can be loaded via `dlopen()`.

## Requirements & Build Setup

- **Android Studio / Gradle** with **JDK 11+**
- **Android SDK 37** (`compileSdk = 37`, `targetSdk = 37`, `minSdk = 24`)
- **Sherpa-ONNX static AAR** (not committed to Git due to file size):

Download and place the AAR into `app/libs/` before building:

```bash
mkdir -p app/libs
curl -L -o app/libs/sherpa-onnx-static-link-onnxruntime-1.13.2.aar \
  https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.2/sherpa-onnx-static-link-onnxruntime-1.13.2.aar
```

### ABI / Size Optimization

`app/build.gradle.kts` packages **`arm64-v8a` only** (`armeabi-v7a`, `x86`, and `x86_64` are excluded) to remove ~27.5 MB of emulator and 32-bit native libraries with zero feature loss on 64-bit phones. Release builds also enable R8 minification (`isMinifyEnabled = true`), resource shrinking (`isShrinkResources = true`), and PNG crunching with keep rules in `app/proguard-rules.pro`.

> **Emulator note:** To run on an `x86_64` Android emulator, temporarily remove `"lib/x86_64/**"` from `packaging.jniLibs.excludes` in `app/build.gradle.kts`.

## Build & Test

Run all local JVM / Robolectric unit tests:

```bash
./gradlew :app:testDebugUnitTest
```

Build the debug APK:

```bash
./gradlew :app:assembleDebug
```

Output APK location:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Build the shrunk release APK (requires signing environment variables `KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`):

```bash
./gradlew :app:assembleRelease
```

## Project Structure

```text
app/src/main/java/com/example/
├── EdgeTuneApp.kt              # Application entry point
├── MainActivity.kt             # Top-level UI host, navigation, SAF pickers & dialogs
├── data/local/                 # Room database (v8), entities & DAOs
├── engine/                     # LiteRT-LM runner, NPU probe/runner, Sherpa-ONNX TTS, VoiceCallController, HybridOptimizer
├── model/                      # CharacterCardCodec, RoleplayBoost, VoiceCatalog, CallTurnBudget, ChatHistoryExporter
├── server/                     # LocalApiServerManager (OpenAI / Ollama / llama.cpp-style endpoints)
├── ui/
│   ├── components/             # Shared dialogs (import, folder browser, roleplay boost, voice) & UI components
│   ├── screens/                # Chat, Characters, CallMode, Transcribe, Arena, Roofline, Settings, Server
│   ├── theme/                  # Material 3 colors, typography & shapes
│   └── viewmodel/              # EdgeTuneViewModel state & orchestration
└── util/                       # CharacterFolderScanner (streaming PNG + cache), WebSearch, StorageCleanup
```

## Privacy

- Inference, character cards, avatars, chat history, and neural TTS run locally on-device with no cloud backend or API keys required.
- Network access is only used when you explicitly trigger optional features (downloading neural TTS voice packs, enabling web search, or running the local LAN API server).
