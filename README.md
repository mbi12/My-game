# NOVA · SEED ZERO

NOVA is a native, offline-first Android assistant. Its Android UI is Kotlin + Jetpack Compose/Material 3; inference is performed in-process with a pinned llama.cpp CPU engine over a GGUF model that the user imports. It does not call a cloud AI API, bundle a model, or request Android's Internet permission.

| Setting | Value |
| --- | --- |
| Android application ID | `com.seedzero.ai` |
| Version | `4.0.0` · version code `400` |
| Minimum Android | API 28 / Android 9 |
| Native ABI | `arm64-v8a` |
| Model | Import a compatible Qwen2.5 GGUF after installation; no model is downloaded or committed |
| Local engine source | llama.cpp pinned by `scripts/prepare-android-ai-engine.sh` |

This is a separate Android identity from the predecessor `com.seedzero.app`. Android will install NOVA as a separate app; it cannot update that predecessor in place. Export the old SEED ZERO JSON backup and use NOVA's legacy import if you want to bring across supported text memories and documents. The previous neural weights are not compatible with this engine and are deliberately not loaded.

## Phone-only GitHub build

The repository includes [`.github/workflows/build.yml`](.github/workflows/build.yml). Its workflow builds and tests the native Android project, verifies the APK identity and ARM64 library, and uploads a source-only ZIP plus APK artifacts. No computer, Termux, root, GMS, or model download is required to use that workflow. The first successful NOVA CI build is [run 50458562630](https://github.com/mbi12/My-game/actions/runs/50458562630) for commit `bb342d5`; it passed the JVM tests, debug/release compilation, manifest/ABI checks and source ZIP step. This is not a physical-device inference test.

Follow the detailed [phone-only build, install, test and update guide](docs/NOVA-BUILD.md). In short:

1. Open this repository in GitHub on the phone and go to **Actions → Build NOVA Android → Run workflow** on the current branch.
2. Download the `nova-android-…` artifact from a successful run.
3. Extract it in Android Files and install `nova-debug.apk` for first-run testing. The release APK is installable only if the repository's stable Android signing secrets are configured.
4. Import your own `.gguf` model in NOVA. It is copied into private app storage and never included in the GitHub artifact.

## Phase 1 in this source

- Native Compose chat with local SQLite conversations, message search and explicit cancellation.
- GGUF SAF import, header/version checks, cancellation, free-space checks, load-time compatibility/RAM checks, previous-model rollback, and explicit unload/delete controls.
- Streaming JNI inference with bounded CPU/context/output settings and llama.cpp prompt formatting.
- Confirmed local memories, document text import/retrieval, and an atomic importer for the predecessor SEED ZERO v1 JSON format.
- Current Android battery, RAM, thermal and storage readings; deterministic device-action previews that require confirmation before running; Android permission and settings handoff; user-created confirmed routines.
- Optional Android on-device speech recognition on API 31+ and an installed, explicitly local TTS voice. NOVA does not fall back to online recognition or synthesis.
- JVM tests for bounded inference settings and the strict device-command parser.

PDF/image OCR, automatic/self-training of model weights, accessibility-service operation, notification reading/replies, and the floating overlay are not implemented in this Phase 1 APK. Speech recognition availability depends on the Android device's installed offline recognizer. Model speed, RAM use, heat, battery draw, Huawei-specific behavior, and system-action outcomes still need testing on a physical phone; no performance results are fabricated.

## Privacy and action safety

- The APK manifest contains no `android.permission.INTERNET`; app databases and imported model/document files stay in private local storage. Android app backup is disabled. No ads, analytics, accounts, or telemetry are included.
- Camera permission is requested only when the user confirms a flashlight action; microphone permission is requested only for voice input. Brightness and Do Not Disturb remain subject to Android's separate settings/access screens; after returning from special-access settings, NOVA asks you to confirm the action again.
- Wi-Fi/Bluetooth and alarms/timers are handed to Android system UI rather than bypassing platform protections. Actions are parsed by a narrow deterministic command parser, previewed, and not run until the user confirms. Routines show their saved steps before execution.
- Cancel model/document imports without replacing existing data; stop generation in chat. NOVA runs no inference while idle. Generation stops when the app backgrounds; Android may request a model unload when the app is hidden or memory is low, and closing the activity requests an asynchronous unload.

See [docs/NOVA-BUILD.md](docs/NOVA-BUILD.md) for build/install/update details and [docs/v3-android-build-review.md](docs/v3-android-build-review.md) for historical predecessor-app notes. Those historical build results are not results for NOVA.
