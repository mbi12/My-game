# NOVA on a phone: build, install, test and update

The native Android source is in `android/`. The GitHub Actions workflow builds the Kotlin/Compose UI and the ARM64 llama.cpp JNI library together. It does not run the old Capacitor web build and it does not include a GGUF model.

## 1. Start an APK build from GitHub mobile

1. Open the `mbi12/My-game` repository in a browser on the phone. Sign in to GitHub normally; never put a password, key or recovery code in a chat, source file or issue.
2. Confirm the current source branch is `arena/2cb8ef5e-my-game`; run the workflow on that branch.
3. Open **Actions**. Select **Build NOVA Android**. Tap **Run workflow**, select that branch and tap the green **Run workflow** button.
4. Open the new run. Wait for the whole **Test and build NOVA 4.2.0 (ARM64)** job to finish. A green run means the JVM tests passed, Android instrumented-test sources compiled, Gradle built the debug and release variants, and CI checked the actual llama.cpp/ggml compile commands separately for the debug and release variants, including optimized Release and ARMv8-A flags. Instrumented tests are not executed in CI, and a green run is not a physical-phone inference test. The previous green run `50476465287` covers V4.1 only, not this V4.2 source.
5. Under the successful run's **Artifacts**, download **NOVA-V4.2-Debug-APK** and extract it. **NOVA-V4.2-Release-APK** appears only if all four signing secrets are configured and APK signature verification succeeds. **NOVA-V4.2-Test-Reports** contains available test reports and Gradle logs, including after failures. An unsigned release is built for verification but is not published as an installable APK.

Before running a workflow, ensure these changes have actually been committed and pushed to that branch. A downloaded project ZIP does not update GitHub automatically. The workflow can only build the commit that GitHub has received. If a build fails, open the failed job and its failed step, download **NOVA-V4.2-Test-Reports** where available, and share the first compiler error and surrounding lines (redact private information). Earlier setup failures can be inspected directly in the Actions job log.

## 2. Install NOVA on Huawei P40 / Android

1. Extract the artifact ZIP. Tap `nova-debug.apk` for a first install. If Android blocks the installation, open the system prompt to allow installs for the browser or Files app you used, install the APK, then turn that allowance off again. EMUI menu names vary by version.
2. NOVA installs as **NOVA** with application ID `com.seedzero.ai`, version `4.2.0` (code `402`), minimum Android API 28 and optimized ARM64 native code. It installs separately from the predecessor `com.seedzero.app`; do not uninstall the predecessor expecting NOVA to update it.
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
7. Open **Files** from the navigation menu and authorize one test folder. Search for a few names/types and enable **Search inside small … file contents** to try a harmless literal phrase in local TXT/MD/CSV/JSON/LOG files; this reads at most 256 KiB per file and 16 MiB total. Use **Find potential duplicates** with two identical test files, create a folder, copy/move a file, rename/delete a disposable file, create a ZIP from two files with the same name, then extract it. Duplicate hashing is limited to 50 MiB per file and 512 MiB total across at most 200 returned files; it only reports groups and never deletes them. Copy/move runs a source/known-size preflight before writing, then enforces 512 MiB per file and 1,500 MiB per selected batch with visible per-file byte progress. Verify oversized or growing sources are rejected and partial destinations are removed where the document provider allows it. SAF cannot provide a reliable generic free-space estimate for arbitrary destinations, so check available storage separately before large transfers. Confirm duplicate archive entries receive distinct names, existing files are not overwritten, an unsafe `../` ZIP path is rejected, and cancellation during copy or extraction cleans up where possible. Confirm NOVA cannot access a folder that you did not authorize.
8. Review the selected execution policy before testing device actions. Manual mode should ask before each action; Smart mode may run only its low-risk allowlist; sensitive actions, alarms/timers and untrusted routines must still require confirmation. In particular, returning from Android special-access settings must show a fresh confirmation before applying the action.
9. Voice features are off by default. Enable them in **Settings → Offline speech recognizer**. Import a compatible Vosk model ZIP from a local source and test both tap-to-toggle and press-and-hold microphone input; stop and review the transcript before sending it. Try a corrupt/unsafe ZIP and cancel a large import; the existing model should remain available. Select Vosk explicitly and confirm it reports errors instead of using Android or network recognition. Select Android explicitly and confirm it uses only the on-device API when available. Automatic mode prefers Vosk, then Android on-device recognition if installed. Microphone permission is requested only after enabling voice and starting input; audio is not saved by NOVA. TTS is available only when an installed offline voice exists. Older Android releases may not provide the Android on-device recognizer.

No Huawei P40 run, inference speed, thermal result, memory result, permission behavior or alarm result is claimed here until physically tested. Android/EMUI may show manufacturer-specific confirmations.

## 4. Updating NOVA without losing its local data

The Android package ID and signing certificate both matter for an in-place update:

- **Application ID:** keep `com.seedzero.ai` unchanged.
- **Version code:** increase `versionCode` above the installed value (`402` for this source) before building an update. `versionName` can be changed for display.
- **Signing:** use the exact same release keystore/key for every release APK installed over the previous release.

The workflow uses the repository secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD` if all four are configured. The keystore must be the same stable PKCS#12 key used for the installed NOVA release. Do not replace it, commit it, or send its contents in chat. If the secrets are absent, the workflow builds a debug APK and an unsigned release for checking, but it does not upload an installable release APK. This environment could not inspect repository secret metadata, and cannot establish whether the original signing key is present or matches the installed app.

For this V4.2 update, versionCode 402 is above the V4.1 source value 401. After verifying the installed version and signing certificate, run **Build NOVA Android**, download the newly signed `nova-release.apk`, and tap it while the installed NOVA remains on the phone. Android should offer **Update** and retain NOVA's private database and model files. Verify the app ID/version in `BUILD-INFO.txt` and confirm Android's installer identifies an update, not a second package.

A workflow-run debug key is not a supported stable release key. A later debug APK may be rejected as a signature mismatch. A differently signed/unsigned APK cannot update the installed app. Uninstalling and reinstalling can erase local conversations, memories, documents and the model file. The predecessor `com.seedzero.app` is also a different ID and does not update in place.

## 5. What the current APK does not provide

The Phase 1 source includes text chat/history, a JNI local model engine, GGUF import and management, local memories, plain-text documents, legacy SEED ZERO v1 JSON import, system readings, policy-gated device commands/routines, SAF-authorized file operations and optional local speech. Vosk model files are selected by the user and copied into private storage; they are not bundled. PDF/image OCR, loading the old neural weights, self-training model weights, notification reading/replies, and a floating assistant overlay are not implemented. The opt-in accessibility bridge is experimental and unverified; see the V4.2 validation document for restrictions and consent details.

## 6. Maintainer build reference

The GitHub workflow installs JDK 21, Android API 36/build-tools 36, NDK `27.2.12479018`, and CMake `3.22.1`, then runs:

```sh
bash scripts/prepare-android-ai-engine.sh
cd android
./gradlew --no-daemon --max-workers=2 testDebugUnitTest compileDebugAndroidTestJavaWithJavac assembleDebug assembleRelease
```

The preparation script downloads only the pinned source revisions from GitHub; the app itself has no Internet permission. Builds are ARM64-only for the requested phone target. After CMake configuration, the workflow reads `android/app/.cxx/**/compile_commands.json` and checks every matched llama.cpp and ggml compiler command in both debug and release APK variants for an effective final `-O3`, `-DNDEBUG`, and ggml's `-march=armv8-a` baseline. The baseline does not assume optional dotprod/i8mm, Vulkan or NPU support. Do not commit generated `android/app/src/main/cpp/llama.cpp`, APKs, signing keys, or GGUF files.

## 7. Offline English speech on Huawei P40

1. Download Alpha Cephei’s **vosk-model-small-en-us-0.15** ZIP from the [official model URL](https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip) on your phone. It is a US-English model; review its license. The model is not included in the app.
2. Do **not** extract the ZIP. In NOVA Settings, enable **Voice features**, choose **Vosk**, tap **Import Vosk model ZIP**, and select the downloaded ZIP in Android’s file picker. NOVA extracts and validates it internally. Do not select an extracted folder.
3. Tap or hold the microphone in chat; grant microphone permission when Android asks. Speak a short phrase, stop listening, review the transcript and send it manually. This uses Vosk locally after import and does not require Google Mobile Services. Device behavior remains untested.
4. For spoken output, configure an installed offline-capable Android TTS engine and voice in the phone’s system language/text-to-speech settings (EMUI names vary). NOVA selects an available voice that reports no network requirement; NOVA does not currently provide a voice picker. Verify the chosen engine and language work offline on the phone.

## 8. Protect installed data before trying an update

Never uninstall the existing app merely to work around a signature mismatch. Export any supported memories/documents using the existing app’s backup controls and verify the backup outside the app first; do not assume conversations, imported models, or every setting are included. Keep copies of original model files. Confirm the installed package/version and compare the installed app signing certificate with the new APK certificate using trusted Android/SDK tooling before attempting an update. If they do not match or cannot be verified, keep the installed app and its data until a verified recovery/migration plan is available. A separately signed APK with the same package cannot coexist or update it.
