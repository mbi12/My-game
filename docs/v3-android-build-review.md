# Seed Zero V3 Android build review

This note records what was validated before the first V3 CI build. It does not claim that V3 compiled or ran.

## Validated locally

- `npm run android:sync` succeeds. It copies the web app, prepares the pinned llama.cpp source, and completes Capacitor sync.
- The llama.cpp parent source is pinned to llama-cpp-python v0.3.9 (`b1d23df0bbd327b774083b5cf88e67ca0dd52b92`); its `llama.cpp` submodule is checked against `8733e0cf6eefc7c7752297cc22d0836706f4222c`.
- `npm test` passes for notes import/retrieval, Q&A preservation, backup/restore, and local AI fallback/history.
- `node --check sw.js`, `bash -n` for both Android helper scripts, and `git diff --check` pass.
- The Android Java files parse successfully with a Java syntax parser. The JNI C++ translation unit passes a host `g++ -fsyntax-only` check against the pinned llama.cpp headers and a minimal JNI declaration stub; this does not check Android ABI/linking.
- The working tree preserves application ID `com.seedzero.app`, uses Android version code 300/name 3.0.0, retains the existing Android app-backup setting, and explicitly excludes the potentially multi-gigabyte GGUF model and interrupted-import temporary file from cloud/device-transfer backups.

## Not validated

This runner has no Java installation or Android SDK configured. No Gradle task, Java compilation, CMake/NDK compilation, signed APK installation, emulator/device test, GGUF import, or inference test has run on V3. JavaScript tests and successful Capacitor sync do not prove native compilation or runtime correctness. Treat a CI build as the first native compiler check, not as device/runtime validation.

## First-build review checklist

The Android CI workflow now downloads the published v1.0.1 APK and blocks artifact upload unless `applicationId`, signing-certificate SHA-256, and increasing version code all match. Hyphenated version tags are published as GitHub pre-releases and never marked latest, so the app update checker remains on stable v1.0.1. To repeat the identity check manually, run `scripts/verify-android-release-identity.sh <candidate.apk> <v1.0.1.apk>` (Android SDK `apkanalyzer` and `apksigner` must be on `PATH`). After a successful native build, also verify the resulting artifact before publishing:

1. Install over an existing v1.0.1 installation containing learned examples and notes; confirm the existing `seed_zero_hybrid_v1` data remains readable.
2. Import a small, known-compatible GGUF model, generate a response, stop generation, unload, remove it, and confirm model-state cleanup.
3. Test on a physical 64-bit ARM Android device; this build currently targets `arm64-v8a` and CPU inference. Exercise low-memory and malformed/unsupported-model errors.
4. Confirm brain export/restore behavior independently of the separately stored GGUF model and Local AI chat history.

Do not publish V3 as a compatible update unless signing identity and application ID have been confirmed against the released APK. If CI or device testing fails, fix the specific issue and rerun the checks.
