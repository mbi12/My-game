# NOVA 4.1 performance and offline-routing validation

## Scope and known baseline

This is an incremental update to the existing Kotlin/Compose NOVA app (`com.seedzero.ai`), not a UI or project rewrite. It keeps the existing navigation, chat/history, SQLite memories/documents/routines, model importer, local ARM64 llama.cpp engine, permissions, and signing configuration.

The reported Huawei P40 baseline is user-supplied, not independently reproduced: Kirin 990 5G; Qwen2.5-1.5B-Instruct-Q3_K_M; 13 generated tokens; 0.2 tok/s including prompt processing; 58.09 seconds total. The reported torch request was answered by the model, and “Wat is your name” falsely named Anthropic. No post-change P40 measurement is available yet.

The source audit found that native generation made and freed a llama context on each request, did not retain a KV prefix, and exposed generation timing without separate prompt/prefill and first-token measurements. The previous route also depended on model inference for identity and did not guarantee that every recognized torch alias was handled by a local Android API. Existing CMake selected an ARMv8-A CPU baseline, but the actual compiler commands had not been verified in the build pipeline.

## NOVA 4.1 changes

- **Native inference:** keep the loaded model and a compatible llama context alive between requests; reuse the exact tokenized conversation prefix; truncate KV state at the first changed token; clear cache on scope/config changes, context overflow, model unload, or explicit conversation-cache reset. Unload the model from RAM after the default 300-second idle interval, with manual unload and Android memory-pressure handling. A smaller user-selected GGUF remains optional; NOVA does not download or replace models automatically.
- **Measured timings:** show model load, host prompt construction, exact model prompt token count, template formatting, tokenization, uncached prompt processing, context creation, first-token latency, generation-only tokens/second, total request time, and reused KV-prefix tokens separately. Show available RAM, app PSS, battery temperature when Android reports it, and thermal status. Missing sensors remain unavailable, not fabricated.
- **Bounded prompts and retrieval:** use the selected profile's recent-turn limit; retrieve up to two relevant memories and one relevant document passage rather than injecting every saved item. Persist the retrieval context with the user turn so later prompts reproduce the same context and can reuse a stable prefix. Editing or deleting a message/conversation, clearing history, changing saved memories/documents, or turning saved context off clears persisted prompt contexts; cached KV is still verified against exact prompt tokens before reuse. If the context revision changes while a prompt is being prepared, that request is rebuilt without saved context rather than using stale retrieval. Context fit uses the imported model tokenizer and trims older history before clipping the latest input.
- **Offline router and identity:** route confirmations, emergency stops, device actions, routines, identity, personal memory, taught responses, lightweight conversation and local facts before model fallback. Correct common informal spellings such as “Wat”; answer NOVA identity locally and distinguish the app from the imported model's metadata/publisher.
- **Android actions:** recognized torch/flash/flashlight commands go to `CameraManager.setTorchMode`, after explicit confirmation and camera permission. NOVA reports success only after Android's torch callback confirms the requested state. Negative and hypothetical forms are rejected by the deterministic parser. Other device commands retain the existing confirmation/permission flow.
- **Responsiveness and controls:** use a single in-flight message guard, expose stop while routing, generating or benchmarking, batch streaming callbacks, and avoid rebuilding all chat messages for each native token. Add Ultra Fast, Balanced, High Quality and Custom profiles and manual thread/context/output/history/batch/temperature/timeout/fast-response controls. A fixed local benchmark takes two trials each at 2, 3 and 4 threads; only completed repeated trials are eligible for a recommendation.
- **Build optimization:** keep native C/C++ Release optimization (`-O3 -DNDEBUG`) even in the debug APK, export CMake compile commands, use a safe `armv8-a` baseline, and disable unsupported GPU backends. The CI workflow checks actual llama.cpp and ggml compile commands separately for the debug-signed and release APK variants, requiring optimized Release/ARMv8-A flags; it does not assume Kirin-specific optional ISA support.

## Modified source files

- `.github/workflows/build.yml` — 4.1 build/test job, per-variant compile-command flag verification, and debug/release artifact identity/version/ABI checks.
- `android/app/build.gradle` — version 4.1.0 / code 401 and CMake compile-command export.
- `package.json`, `package-lock.json` — synchronized root package version 4.1.0.
- `android/app/src/main/cpp/CMakeLists.txt`, `native_engine.cpp` — optimized ARM64 baseline, persistent context/KV prefix, tokenizer/template handling and native timing metrics.
- `android/app/src/main/java/com/seedzero/ai/MainActivity.kt`, `MainViewModel.kt` — background/memory handling, routing and concurrency, benchmark, prompt fitting/metrics and idle unload.
- `android/app/src/main/java/com/seedzero/ai/ai/LlamaEngine.kt`, `ModelManager.kt`, `PromptBuilder.kt` — JNI metrics/cache controls, model metadata and rollback, bounded/replayable prompt construction.
- `android/app/src/main/java/com/seedzero/ai/commands/ActionRouter.kt`, `DeviceController.kt`, new `AssistantIdentity.kt`, `MessageRouter.kt`, `TextNormalizer.kt` — deterministic offline routing, identity, normalization and Android torch outcome reporting.
- `android/app/src/main/java/com/seedzero/ai/data/AssistantPreferences.kt`, `AssistantStore.kt` — profiles/controls, additive SQLite prompt-context migration, relevant retrieval and invalidation.
- `android/app/src/main/java/com/seedzero/ai/ui/NovaUi.kt` — existing dark/green Compose UI with profile/benchmark/manual controls, no navigation redesign.
- `android/app/src/test/java/com/seedzero/ai/ai/GenerationConfigTest.kt`, `android/app/src/test/java/com/seedzero/ai/commands/DeviceCommandParserTest.kt`, new `OfflineRouterTest.kt` — profile bounds, device normalization/negative/hypothetical behavior and local identity/small talk.
- `README.md`, `docs/NOVA-BUILD.md`, `scripts/create-nova-source-archive.sh`, `.gitignore` — updated instructions, working-tree source ZIP generation, and an ignored artifact path outside `dist/`.

## Build and test instructions

The reproducible CI environment uses JDK 21, Android API 36/build-tools 36, NDK `27.2.12479018`, and CMake `3.22.1`.

```sh
bash scripts/prepare-android-ai-engine.sh
cd android
./gradlew --no-daemon --stacktrace --warning-mode all --max-workers=2 \
  testDebugUnitTest compileDebugAndroidTestJavaWithJavac assembleDebug assembleRelease
```

If no release signing key is configured, Gradle still produces an installable debug APK and an unsigned release APK. Do not uninstall an existing app to bypass a signing mismatch if its local data/model matters. A debug APK built by a different run may not update an existing debug install because debug keys can differ; stable release updates require the same configured release key.

After configuration, inspect `android/app/.cxx/**/compile_commands.json`. The workflow checks every matched llama.cpp and ggml compiler command in both debug and release APK variants for an effective final `-O3` and `-DNDEBUG`, plus ggml's `-march=armv8-a` baseline in each. The armv8-a baseline includes the required ARM64/NEON baseline; it deliberately does not assume dotprod, i8mm, Vulkan, NPU, or another optional feature.

Create a source-only ZIP from the **working tree** (including uncommitted V4.1 changes) with:

```sh
bash scripts/create-nova-source-archive.sh dist/nova-android/nova-source.zip
```

The allowlist excludes GGUF files, downloaded llama.cpp source, signing material, the ignored generated Capacitor config, local Gradle configuration and build output. The script checks the archive entries before returning its SHA-256.

## Physical-device performance test

CI/JVM tests cannot validate model inference, native correctness on a phone, torch hardware or thermal behavior. On the Huawei P40 (or the target ARM64 phone), with airplane mode enabled:

1. Install the signed artifact appropriate to the existing app signature, import the same Qwen2.5-1.5B-Instruct-Q3_K_M GGUF, and record model load time. Check free RAM before/after load. Do not replace a known-good model as part of a performance test.
2. Start from a cool, plugged-in phone with other apps closed. Open **Models → On-device benchmark → Benchmark CPU threads**. Record each completed 2/3/4-thread prompt-processing rate, generation-only rate and context-initialization time. The recommendation uses only actual completed two-trial measurements; it is not a promised speedup.
3. In one conversation, send the same short question twice and inspect the chat's timing line. It should report prompt token count, prefill time, first-token latency, generation-only tok/s, total request time, reused-prefix token count, available RAM, app PSS, battery temperature (if available) and thermal status. Start a new conversation and verify the reused prefix is reset. Repeat after changing history/profile, editing saved data, and unloading/reloading the model.
4. Test `Wat is your name` and `Who created you?` with the model unloaded. Confirm the response identifies NOVA/SEED ZERO, never attributes the app to Anthropic, and does not claim an unconfigured owner. Optionally enter the owner name in Settings and verify it is used locally.
5. Test `Turn on torch`, `Turn on flash`, and `Turn on flashlight`. Review and confirm, grant camera permission if requested, and verify the actual physical torch plus Android's result message. Cancel once and verify no state change. Test “do not turn on the torch”, “what if I turn on the torch?”, “can I turn on the torch?” and a vague “turn flashlight” to confirm none execute without explicit positive intent.
6. Verify memory/document retrieval and confirmation, then use **Unload from RAM**. Reload and confirm conversation/memory data is retained. Leave the app idle for five minutes to test the default unload timeout; test Android memory pressure separately only if safe to do so.
7. Repeat the same prompt under the same model, context, profile and thermal conditions after the phone cools. Record all values and note the device, Android/EMUI version, model quantization, battery/thermal state and ambient conditions. Compare against the user-reported V4.0 baseline, but do not label any run comparable if the setup differs.

Record these columns for each run: model-load ms; prompt-build ms; prompt tokens; template-format ms; tokenization ms; context-creation ms; prompt-processing ms and new tok/s; TTFT ms; generated token count; generation ms and tok/s; total request ms; reused prefix tokens; free RAM; app PSS; battery temperature; Android thermal status. Current V4.1 phone values remain **not measured** until this exact test is performed on-device.

## Limitations and validation status

- Validation performed in this workspace: `npm test` (the existing offline-notes/web utility suite); `git diff --check`; Bash syntax checks for both source/archive scripts; Tree-sitter syntax parsing of the current Kotlin sources and `native_engine.cpp` (JNI export macros accounted for); workflow-verifier Python syntax plus a synthetic debug/release compile-command fixture; current source-ZIP generation and integrity/exclusion checks; and inspection of the pinned llama.cpp header/API declarations. These are source/static checks only; `npm test` is not an Android test.
- No V4.1 Gradle/JVM test run, Android-test compilation, CI run, APK install, semantic C++/Kotlin compile, native inference run, benchmark, torch operation, or Huawei P40 measurement has been performed. The environment has no Java/JDK, Android SDK/NDK, CMake or Ninja, so local Gradle/native compilation is unavailable. Do not treat the prior V4.0 CI run or the user-reported baseline as V4.1 validation.
- The exact end-to-end results remain hardware/model-dependent. ARMv8-A/NEON is the safe compile baseline; optional CPU instruction dispatch may vary by the pinned ggml version and device. No NPU/Vulkan acceleration is enabled.
- The benchmark is short and can be affected by thermal throttling, other apps, battery saver and model load. It measures prompt processing and short generation, not long-run sustained throughput or power draw.
- Battery temperature is exposed only when Android reports the battery sensor. App PSS is a process snapshot, not peak native allocation. Thermal status is an Android category, not a precise CPU temperature.
- `CameraManager`/EMUI may report torch unavailable if another camera client owns it; permission grants and OEM behavior must be tested on device. Android still controls protected settings, app launching, alarms and timers.
- Tokenization/template compatibility, KV-cache behavior, migration from an existing database, cancellation races, streaming, and all newly added Kotlin/JNI/native APIs remain pending the CI build and phone checks above.
