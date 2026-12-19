# NOVA on a phone: build, install, test and update

The native Android source is in `android/`. The GitHub Actions workflow builds the Kotlin/Compose UI and the ARM64 llama.cpp JNI library together. It does not run the old Capacitor web build and it does not include a GGUF model.

## 1. Start an APK build from GitHub mobile

1. Open the `mbi12/My-game` repository in a browser on the phone. Sign in to GitHub normally; never put a password, key or recovery code in a chat, source file or issue.
2. Confirm the current source branch is `arena/2cb8ef5e-my-game` (or choose the branch containing NOVA's source changes).
3. Open **Actions**. Select **Build NOVA Android**. Tap **Run workflow**, select that branch and tap the green **Run workflow** button.
4. Open the new run. Wait for the whole **Test and build NOVA 4.1.0 (ARM64)** job to finish. A green run means the JVM tests passed, Android instrumented-test sources compiled, Gradle built the debug and release variants, and CI checked the actual llama.cpp/ggml compile commands separately for the debug and release variants, including optimized Release and ARMv8-A flags. Instrumented tests are not executed in CI, and a green run is not a physical-phone inference test.
5. Under the successful run's **Artifacts**, download `nova-android-<run number>`. GitHub returns a ZIP. Use the phone's Files/Downloads app to extract it.

The artifact should contain:

- `nova-debug.apk` — signed by the Android Gradle debug build and intended for first installation and testing.
- `nova-release.apk` — present and signed only if all four stable release-signing secrets were already configured for the repository.
- Otherwise, `nova-release-unsigned.apk` — useful to verify compilation, but Android will not install this unsigned APK directly.
- `nova-source.zip` — the NOVA Android source, Gradle wrapper, tests, README/build/validation instructions, and pinned llama.cpp preparation script. It excludes GGUF files, downloaded llama.cpp source, signing material, generated Capacitor config, local Gradle configuration and build output.
- `BUILD-INFO.txt` and `SHA256SUMS.txt`.

The build verifies both debug and release APK application IDs, versions, ARM64 native libraries, and absence of the Internet permission before uploading. If the job fails, open the failed job and expand **Run JVM tests, compile Android tests, and build APKs**; the tail and compiler diagnostics are printed there. Fix the source on the same branch, then run the workflow again.

## 2. Install NOVA on Huawei P40 / Android

1. Extract the artifact ZIP. Tap `nova-debug.apk` for a first install. If Android blocks the installation, open the system prompt to allow installs for the browser or Files app you used, install the APK, then turn that allowance off again. EMUI menu names vary by version.
2. NOVA installs as **NOVA** with application ID `com.seedzero.ai`, version `4.1.0` (code `401`), minimum Android API 28 and optimized ARM64 native code. It installs separately from the predecessor `com.seedzero.app`; do not uninstall the predecessor expecting NOVA to update it.
3. Open **Models → Choose GGUF model** and select a model you already obtained. A supported Qwen2.5 instruction GGUF can be named `qwen2.5-1.5b-instruct-q3_k_m.gguf`; a smaller compatible Qwen2.5 0.5B quantized GGUF may be easier on RAM. These are examples, not bundled or downloaded files. Follow the model's license and use a compatible GGUF architecture/template.
4. NOVA copies the chosen file into its private storage, checks the GGUF header/version and storage space, then asks llama.cpp to load/validate it. Tap **Load** to validate before chatting. If the conservative available-RAM check fails, close apps, reduce the profile/context, or choose a smaller model. A failed replacement attempts to restore the last model that loaded successfully.
5. Send a prompt. NOVA reports model load, prompt-build/tokenization/prefill, context creation, first-token latency, generation-only tok/s, total request duration, KV-prefix reuse, available RAM/app PSS and battery/thermal readings when Android provides them. Warm model load can be 0ms. These are per-device observations, not speed guarantees.

No Google Mobile Services, root access, Termux, separate backend, Internet connection or model download is required by the app. The selected model is not included in GitHub Actions artifacts.

## 3. Safe first-run checks on the actual phone

Use a model that you are authorized to use. Try these in order:

1. With airplane mode enabled and the model unloaded, ask `Wat is your name` and `Who created you?`. NOVA should answer identity locally, never name Anthropic as the app creator, and clearly distinguish the NOVA app from the imported model. Then load the model and ask a short question; without an imported/loaded compatible model, NOVA explicitly reports that it cannot generate a model reply.
2. Open **Device** and compare battery, available RAM, free storage and thermal readings with Android's own status pages. They are current framework readings and can be unavailable on some devices.
3. Send `Turn on flashlight` (also try `Turn on torch` and `Turn on flash`). Inspect the preview, tap **Confirm and run**, then allow the camera permission if Android asks. NOVA calls Android `CameraManager.setTorchMode`; the reply reports success only when Android's torch callback confirms the requested state. Cancel a request once to verify the torch does not change. NOVA requests camera permission only for torch control.
4. Try `Set media volume to 40%`, `Open calculator`, `Set an alarm for 7:30 AM`, or `Set a timer for 5 minutes`. Each request first shows a review step; alarm/timer creation is handed to Android Clock for your confirmation. Brightness and Do Not Disturb may open Android special-access settings; when you return, NOVA asks you to review and confirm again before applying the change.
5. Try `Remember that ...` and confirm the local-memory dialog. Check **Memory**. Import a small `.txt` file under **Documents**, enable **Use saved memories and documents**, then ask a question using text from it.
6. Tap **Stop** during routing or streaming, then background NOVA; confirm the request stops. Ask the same short question twice in one conversation and compare the reported reused KV-prefix tokens; start a new conversation to check cache-scope reset. In **Models → On-device benchmark**, run the fixed-prompt benchmark; it measures two completed trials each at 2, 3 and 4 threads and may exclude incomplete/unstable profiles. Check **Models → Performance profile** for Ultra Fast/Balanced/High Quality/Custom settings, manual thread/context/output/history/batch/temperature/timeout controls, and **Unload from RAM**. The default idle unload is five minutes; Android may request an earlier memory-pressure unload.
7. Test voice only if Settings enables it and Android reports an installed on-device recognizer/local speech voice. NOVA deliberately does not fall back to network speech. Older Android releases may not provide on-device recognition.

No Huawei P40 run, inference speed, thermal result, memory result, permission behavior or alarm result is claimed here until physically tested. Android/EMUI may show manufacturer-specific confirmations.

## 4. Updating NOVA without losing its local data

The Android package ID and signing certificate both matter for an in-place update:

- **Application ID:** keep `com.seedzero.ai` unchanged.
- **Version code:** increase `versionCode` above the installed value (`401` for this source) before building an update. `versionName` can be changed for display.
- **Signing:** use the exact same release keystore/key for every release APK installed over the previous release.

The workflow uses the existing repository secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD` if all four are configured. The keystore must be the same stable PKCS#12 key used for the installed NOVA release. Do not replace it, commit it, or send its contents in chat. If the secrets are absent, the workflow still builds `nova-debug.apk` and `nova-release-unsigned.apk`, but it cannot produce an installable stable release APK.

For a signed update, edit `android/app/build.gradle` on the same branch to raise `versionCode`, run **Build NOVA Android**, download the newly signed `nova-release.apk`, and tap it while the installed NOVA remains on the phone. Android should offer **Update** and retain NOVA's private database and model files. Verify the app ID/version in `BUILD-INFO.txt` and confirm Android's installer identifies an update, not a second package.

A workflow-run debug key is not a supported stable release key. A later debug APK may be rejected as a signature mismatch. A differently signed/unsigned APK cannot update the installed app. Uninstalling and reinstalling can erase local conversations, memories, documents and the model file. The predecessor `com.seedzero.app` is also a different ID and does not update in place.

## 5. What the current APK does not provide

The Phase 1 source includes text chat/history, a JNI local model engine, GGUF import and management, local memories, plain-text documents, legacy SEED ZERO v1 JSON import, system readings, confirmation-gated device commands/routines, and optional on-device voice. PDF/image OCR, loading the old neural weights, self-training model weights, accessibility-service actions, notification reading/replies, and a floating assistant overlay are not in this APK. Do not grant accessibility or special settings access unless Android asks for it for a specific action you confirmed.

## 6. Maintainer build reference

The GitHub workflow installs JDK 21, Android API 36/build-tools 36, NDK `27.2.12479018`, and CMake `3.22.1`, then runs:

```sh
bash scripts/prepare-android-ai-engine.sh
cd android
./gradlew --no-daemon --max-workers=2 testDebugUnitTest compileDebugAndroidTestJavaWithJavac assembleDebug assembleRelease
```

The preparation script downloads only the pinned source revisions from GitHub; the app itself has no Internet permission. Builds are ARM64-only for the requested phone target. After CMake configuration, the workflow reads `android/app/.cxx/**/compile_commands.json` and checks every matched llama.cpp and ggml compiler command in both debug and release APK variants for an effective final `-O3`, `-DNDEBUG`, and ggml's `-march=armv8-a` baseline. The baseline does not assume optional dotprod/i8mm, Vulkan or NPU support. Do not commit generated `android/app/src/main/cpp/llama.cpp`, APKs, signing keys, or GGUF files.
