# NOVA · SEED ZERO

NOVA is a native, offline-first Android assistant. Its Android UI is Kotlin + Jetpack Compose/Material 3; inference is performed in-process with a pinned llama.cpp CPU engine over a GGUF model that the user imports. It does not call a cloud AI API, bundle a model, or request Android's Internet permission.

| Setting | Value |
| --- | --- |
| Android application ID | `com.seedzero.ai` |
| Version | `4.1.0` · version code `401` |
| Minimum Android | API 28 / Android 9 |
| Native ABI | `arm64-v8a` |
| Model | Import a compatible Qwen2.5 GGUF after installation; no model is downloaded or committed |
| Local engine source | llama.cpp pinned by `scripts/prepare-android-ai-engine.sh` |

This is a separate Android identity from the predecessor `com.seedzero.app`. Android will install NOVA as a separate app; it cannot update that predecessor in place. Export the old SEED ZERO JSON backup and use NOVA's legacy import if you want to bring across supported text memories and documents. The previous neural weights are not compatible with this engine and are deliberately not loaded.

## Phone-only GitHub build

The repository includes [`.github/workflows/build.yml`](.github/workflows/build.yml). Its workflow builds/tests the native Android project, checks actual llama.cpp/ggml compiler flags, verifies the APK identity and ARM64 library, and uploads a source-only ZIP plus APK artifacts. No computer, Termux, root, GMS, or model download is required to use that workflow. The last recorded green Android CI run is [run 50463761208](https://github.com/mbi12/My-game/actions/runs/50463761208) for the earlier V4.0 baseline; it is not validation of these V4.1 changes. Run the workflow on this source before treating V4.1 as build-validated.

Follow the detailed [phone-only build, install, test and update guide](docs/NOVA-BUILD.md). In short:

1. Open this repository in GitHub on the phone and go to **Actions → Build NOVA Android → Run workflow** on the current branch.
2. Download the `nova-android-…` artifact from a successful run.
3. Extract it in Android Files and install `nova-debug.apk` for first-run testing. The release APK is installable only if the repository's stable Android signing secrets are configured.
4. Import your own `.gguf` model in NOVA. It is copied into private app storage and never included in the GitHub artifact.

## Phase 1 in this source

- Native Compose chat with local SQLite conversations, message search and explicit cancellation.
- GGUF SAF import, header/version checks, cancellation, free-space checks, load-time compatibility/RAM checks, previous-model rollback, and explicit unload/delete controls.
- Streaming JNI inference with persistent model/context, exact KV-prefix reuse, token-bounded prompts, and configurable CPU/context/output limits.
- Separate model-load, prompt-build/tokenization/prefill, context initialization, first-token, generation-only and total-response timings; cache reuse, available RAM, app PSS and battery/thermal readings when available.
- Offline-first deterministic routing for confirmations, emergency stop, device commands, routines, NOVA identity, personal memory, taught responses, small talk and local facts before model fallback.
- Confirmed local memories, relevant document retrieval, an atomic importer for the predecessor SEED ZERO v1 JSON format, and preserved SQLite data with an additive schema migration.
- Real Android flashlight control through `CameraManager.setTorchMode`, confirmation/permission protections, and reported torch state; other device actions retain Android's permission/system-UI rules.
- Ultra Fast, Balanced, High Quality and Custom profiles, manual performance controls, five-minute default model idle unload, manual/memory-pressure unload, and a fixed-prompt thread benchmark.
- Optional Android on-device speech recognition on API 31+ and an installed, explicitly local TTS voice. NOVA does not fall back to online recognition or synthesis.
- JVM tests for bounded profiles, normalization, local identity/small talk and conservative device parsing.

PDF/image OCR, automatic/self-training of model weights, accessibility-service operation, notification reading/replies, and the floating overlay are not implemented in this Phase 1 APK. Speech recognition availability depends on the Android device's installed offline recognizer. V4.1 has not yet been compiled or tested on a phone in this workspace. Model speed, RAM use, heat, battery draw, Huawei-specific behavior, and Android action outcomes remain unvalidated; the reported P40 V4.0 figures are user-provided baseline only, not V4.1 results.

## Privacy and action safety

- The APK manifest contains no `android.permission.INTERNET`; app databases and imported model/document files stay in private local storage. Android app backup is disabled. No ads, analytics, accounts, or telemetry are included.
- Camera permission is requested only when the user confirms a flashlight action; microphone permission is requested only for voice input. Brightness and Do Not Disturb remain subject to Android's separate settings/access screens; after returning from special-access settings, NOVA asks you to confirm the action again.
- Wi-Fi/Bluetooth and alarms/timers are handed to Android system UI rather than bypassing platform protections. Actions are parsed by a narrow deterministic command parser, previewed, and not run until the user confirms. Routines show their saved steps before execution.
- Cancel model/document imports without replacing existing data; stop routing, generation or the fixed-prompt benchmark. NOVA generates only for a request; the loaded model stays warm between messages and by default unloads after 300 seconds of inactivity. Generation stops when the app backgrounds; Android memory pressure can trigger an earlier unload, and closing the activity requests asynchronous cleanup.

See [docs/NOVA-BUILD.md](docs/NOVA-BUILD.md) for phone-only build/install/update details and [docs/NOVA-V4.1-VALIDATION.md](docs/NOVA-V4.1-VALIDATION.md) for the audit findings, exact validation status, compilation steps, performance-test protocol and remaining limitations. [docs/v3-android-build-review.md](docs/v3-android-build-review.md) contains historical predecessor-app notes only.
