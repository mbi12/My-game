# NOVA · SEED ZERO

NOVA is a native, offline-first Android assistant. Its Android UI is Kotlin + Jetpack Compose/Material 3; inference is performed in-process with a pinned llama.cpp CPU engine over a GGUF model that the user imports. The app does not call a cloud AI API, bundle a speech or language model, or request Android's Internet permission.

| Setting | Value |
| --- | --- |
| Android application ID | `com.seedzero.ai` |
| Version | `5.0.0-alpha01` · version code `501` |
| Minimum Android | API 28 / Android 9 |
| Native ABI | `arm64-v8a` |
| Language model | Import a compatible Qwen2.5 GGUF after installation; no model is downloaded or committed |
| Optional speech model | Import your own compatible Vosk ZIP in Settings; no speech model is bundled or downloaded |
| Local engine source | llama.cpp pinned by `scripts/prepare-android-ai-engine.sh` |

This is a separate Android identity from the predecessor `com.seedzero.app`. Android installs NOVA as a separate app; it cannot update that predecessor in place. Export the old SEED ZERO JSON backup and use NOVA's legacy import if you want to bring across supported text memories and documents. The previous neural weights are not compatible with this engine and are deliberately not loaded.

## Phone-only GitHub build

The repository includes [`.github/workflows/build.yml`](.github/workflows/build.yml). Its workflow builds/tests the native Android project, checks actual llama.cpp/ggml compiler flags, verifies APK identity and ARM64 libraries, and uploads a source-only ZIP plus APK artifacts. No computer, Termux, root, GMS, or model download is required to use that workflow. The latest recorded green Android CI run is [run 50476465287](https://github.com/mbi12/My-game/actions/runs/50476465287) for the earlier V4.1 source; it is **not** validation of V4.2. No V4.2 workflow run or APK has been produced in this workspace.

Follow the [phone-only build, install, test and update guide](docs/NOVA-BUILD.md). In short:

1. Open this repository in GitHub on the phone and go to **Actions → Build NOVA Android → Run workflow** on `arena/2cb8ef5e-my-game`.
2. Download the `NOVA-V4.2-Debug-APK` artifact from a successful run; `NOVA-V4.2-Release-APK` is available only when stable release signing is configured and verified.
3. Extract it in Android Files and install `nova-debug.apk` for first-run testing. The release APK is installable only if the repository's stable Android signing secrets are configured.
4. Import your own `.gguf` language model in NOVA. Optionally, import a compatible Vosk ZIP from Settings. Models are copied into private app storage and never included in the GitHub artifact.

## Phase 1 in this source

- Native Compose chat with local SQLite conversations, message search and explicit cancellation.
- GGUF SAF import, header/version checks, cancellation, free-space checks, load-time compatibility/RAM checks, previous-model rollback, and explicit unload/delete controls.
- Streaming JNI inference with persistent model/context, exact KV-prefix reuse, token-bounded prompts, and configurable CPU/context/output limits.
- Separate model-load, prompt-build/tokenization/prefill, context initialization, first-token, generation-only and total-response timings; cache reuse, available RAM, app PSS and battery/thermal readings when available.
- Offline-first deterministic routing for confirmations, emergency stop, device commands, routines, NOVA identity, personal memory, taught responses, small talk and local facts before model fallback.
- Manual, Smart and Trusted Routines execution policies. Smart actions use an explicit low-risk allowlist; sensitive actions and saved routines require confirmation or exact routine authorization, and Android permission prompts remain mandatory.
- Confirmed local memories, relevant document retrieval, an atomic importer for the predecessor SEED ZERO v1 JSON format, and preserved SQLite data with an additive schema migration.
- SAF-authorized file search and operations (create folder, copy/move, rename, delete, ZIP create/extract), plus bounded local text-content search, SHA-256 duplicate grouping, source/batch preflight and visible copy/move progress. Content search is limited to 256 KiB/file and 16 MiB/search; duplicate hashing to 50 MiB/file, 512 MiB/search and 200 returned files; copy/move to 512 MiB/file and 1,500 MiB/batch. No generic destination free-space estimate, file-operation history or undo is provided. These latest additions are source-only and not Android-build/device-verified.
- Real Android flashlight control through `CameraManager.setTorchMode`, confirmation/permission protections, and reported torch state; other device actions retain Android's permission/system-UI rules.
- Ultra Fast, Balanced, High Quality and Custom profiles, manual performance controls, five-minute default model idle unload, manual/memory-pressure unload, and a fixed-prompt thread benchmark.
- Optional speech input using either a user-imported Vosk model or Android's on-device recognizer. Automatic mode prefers Vosk and uses Android on-device recognition only when available; explicitly selected engines never fall back to each other or to network speech. Microphone input is off until enabled and started by the user. Optional TTS selects an installed offline voice.
- JVM tests cover app-name resolution, conservative command parsing, execution-policy allowlists, file-safety boundaries, Vosk archive layout/path validation and existing offline routing/math behavior. They have **not** been run for V4.2 in this workspace.

PDF/image OCR, automatic/self-training of model weights, notification reading/replies, and the floating overlay are not implemented. An optional consent-based accessibility bridge is present in source but experimental and unverified; exact-label taps fail closed when the target app cannot be verified. V4.2 has not been compiled or tested on a phone in this workspace. Gradle/JVM tests, Android test-source compilation, APK packaging, CI, native inference, benchmarks, microphone behavior, model memory use, thermal behavior, Huawei-specific behavior and Android action outcomes remain unverified. The earlier green V4.1 run and user-provided P40 V4.0 figures are not V4.2 results.

## Privacy and action safety

- The APK manifest contains no `android.permission.INTERNET`; app databases and imported language, speech and document files stay in private local storage. Android app backup is disabled. No ads, analytics, accounts, or telemetry are included.
- Camera permission is requested only when the user confirms a flashlight action. Microphone permission is requested only when Voice features are enabled and the user starts voice input; recognition audio is not saved by NOVA. Brightness and Do Not Disturb remain subject to Android's separate settings/access screens; after returning from special-access settings, NOVA asks you to confirm the action again.
- Vosk uses the user-imported local model. Android speech input uses the on-device recognizer API only. NOVA has no network speech fallback, and TTS is offered only for a voice that does not require a network connection.
- File access starts only after the user grants a Storage Access Framework folder. Operations stay inside authorized trees, use bounded ZIP extraction and preserve existing destination items rather than intentionally overwriting them.
- Wi-Fi/Bluetooth and alarms/timers are handed to Android system UI rather than bypassing platform protections. Actions are parsed deterministically and shown for review according to the selected policy. NOVA cannot bypass Android permission prompts or screen locks.
- Cancel model/document/Vosk/file imports without intentionally replacing existing data; stop routing, generation or the fixed-prompt benchmark. NOVA generates only for a request; the loaded language model stays warm between messages and by default unloads after 300 seconds of inactivity. Generation stops when the app backgrounds; Android memory pressure can trigger an earlier unload.

See [docs/NOVA-BUILD.md](docs/NOVA-BUILD.md) for phone-only build/install/update details and [docs/NOVA-V4.2-VALIDATION.md](docs/NOVA-V4.2-VALIDATION.md) for the current scope, validation status and manual test plan. [docs/NOVA-V4.1-VALIDATION.md](docs/NOVA-V4.1-VALIDATION.md) and [docs/v3-android-build-review.md](docs/v3-android-build-review.md) are historical release notes only.
