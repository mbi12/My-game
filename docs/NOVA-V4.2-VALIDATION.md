# NOVA 4.2.0 implementation and validation status

## Release identity and scope

- Application ID: `com.seedzero.ai`
- Display version / version code: `4.2.0` / `402`
- Minimum Android: API 28; native ABI: `arm64-v8a`
- Work branch: `arena/2cb8ef5e-my-game`

This is the current V4.2 source record. `docs/NOVA-V4.1-VALIDATION.md` remains an explicitly historical report. The earlier green V4.1 CI run `50476465287` does not validate this source.

V4.2 source changes in this branch include conservative offline routing and math/app lookup improvements; Smart/Trusted Routines policy rules; SAF-authorized bounded and cancellable copy/move/ZIP file operations; refreshed app identity; and optional local voice input. Speech input supports a user-selected Vosk ZIP imported to private app storage, plus Android's on-device recognizer. Automatic mode prefers Vosk, then Android on-device recognition if installed. Explicit engine selection does not fall back to another engine or network recognition. Voice starts disabled, requires a user start gesture and runtime microphone permission, and does not auto-send recognized text. TTS is limited to an installed voice that reports no network requirement.

No Vosk acoustic model is bundled or downloaded. The importer checks archive paths, entry/file/total size limits, available storage and a structural Vosk layout; native compatibility is tested only when recognition starts. Runtime startup also checks available memory. Those structural and runtime checks are not a substitute for physical-device validation.

## Validation performed in this workspace

| Check | Result |
| --- | --- |
| Branch / local source review | Current branch confirmed as `arena/2cb8ef5e-my-game`; reviewed SAF file operations, bounded content search and duplicate hashing, source-size preflight, copy/move progress, Vosk import/recognition coordination, math bounds, message-operation guards and execution-policy decisions. Source review is not a Kotlin build. |
| `git diff --check` and changed-file whitespace scan | Passed after the latest source edits. A separate whole-repository scan found pre-existing whitespace/newline anomalies in untouched Android template/resource files; those were left unchanged. |
| `bash -n scripts/create-nova-source-archive.sh` | Passed. |
| `npm test` | Passed: local notes, Q&A preservation, backup/restore, local AI fallback, and Android-intent checks. This is not an Android/Kotlin test. |
| Source archive | A temporary archive was generated from the current working tree and passed `unzip -t`; it was removed after validation. This validates ZIP integrity only, not Kotlin compilation or APK behavior. |
| Java / Android SDK availability | No Java or Android SDK is configured (`JAVA_HOME`, `ANDROID_HOME` and `ANDROID_SDK_ROOT` are unset; no `java` is on PATH). `android/gradlew` exists but cannot start without Java. |
| Gradle unit tests / Android test compilation | Not run for V4.2; the Gradle test command stopped before configuration because Java is unavailable. |
| Debug/release APK packaging, native compiler checks, CI | Not run for V4.2. |
| Device install, Vosk model load, microphone, Android action and file-provider testing | Not run. |

Do not describe V4.2 as built, tested, CI-verified or device-verified until these checks have actually run. The previous V4.1 artifact hash is not a V4.2 result.

## Scope assessment against the supplied V4.2 request

This branch implements a substantial subset, **not the entire requested V4.2 specification**. In particular:

- **Accessibility is experimental and unverified:** an optional service, in-app disclosure/consent and Android settings handoff are present in source. Confirmed requests can attempt bounded visible text extraction; editable and password nodes are skipped and screen text is excluded from action history. This cannot guarantee exclusion of all sensitive content. Android must separately enable the service, and revoking in-app consent does not disable it in Android. Exact-label tap scaffolding fails closed unless a target package can be verified; in the current NOVA foreground flow it may not be usable. No device verification or automation notification has been performed.
- **There is no general `TaskPlanner` / `TaskExecutor`:** deterministic sequences of up to four supported actions and saved routines exist. Explicit `Plan:` requests require review even in Smart mode; there is no structured model planner, transaction ID, idempotency layer, active-task list, pause/resume, bounded retry/recovery engine, or task cancellation notification.
- **Browser interaction is limited:** browser launch, explicit HTTP(S) URLs, web search and YouTube search use Android handoff. An optional reviewed open-then-read sequence can attempt to extract visible accessibility text from an external window, but the target is not verified as a specific browser and the feature has not been device-tested. Page summarization, tabs, scrolling, form entry and shortcuts are not implemented.
- **Voice is single-session, user-started input:** Vosk and Android on-device recognition are available with partial transcripts, tap/hold and cancellation. There is no configurable auto-submit, continuous conversation, wake word, background microphone service, user voice/pitch/rate selection, automatic spoken response, or explicit audio-focus/Bluetooth-routing management. The app cancels listening when backgrounded; actual hardware behavior remains unverified.
- **File management remains partial:** the current dirty source adds bounded local content search (TXT/MD/CSV/JSON/LOG), a user-visible SHA-256 duplicate finder, source/known-size batch preflight, and per-file copy/move progress. Content search is capped at 256 KiB per file and 16 MiB total; hashing at 50 MiB per file, 512 MiB total and 200 returned items; copy/move at 512 MiB per file and 1,500 MiB per batch. These latest changes have not been built or device-tested. An Android Downloads handoff is present, but it does not authorize NOVA to manage Downloads; Android may restrict granting the Downloads root via SAF. File operation history and undo are still missing. Destination free-space estimation is not available generically for arbitrary SAF providers; NOVA reports this limitation rather than presenting a guess as verified space.
- **Registry and result verification are bounded by Android:** installed-app results refresh when the Device screen opens or the user taps Refresh; no package-change receiver is implemented. Launch responses distinguish Android accepting a request from a verified foreground launch. Torch state is checked; other controls and Huawei/GBox behavior still need device verification.
- **No installable V4.2 APK or physical-device result exists here.** The source preserves `com.seedzero.ai` and increments the version code from 401 to 402, but in-place update/signature continuity and runtime migration still require a build signed with the same release key and an install over V4.1.

Do not describe these missing or unverified capabilities as implemented. The tested source-only archive is not an APK, and the listed Kotlin unit tests have not run in this environment.

## Required build checks

On a machine or CI runner with JDK 21, Android SDK 36, NDK `27.2.12479018` and CMake `3.22.1`:

```sh
bash scripts/prepare-android-ai-engine.sh
cd android
./gradlew --no-daemon --max-workers=2 \
  testDebugUnitTest \
  compileDebugAndroidTestJavaWithJavac \
  assembleDebug assembleRelease
```

Also run the repository's **Build NOVA Android** workflow on `arena/2cb8ef5e-my-game`. It verifies APK identity/version/ABI, absence of `android.permission.INTERNET`, and effective llama.cpp/ggml compiler flags. Instrumented-test sources compile in CI but are not executed there. A successful build does not replace testing on a physical Android device.

## Manual validation plan

1. **Offline speech model import:** In Settings, import a compatible Vosk model ZIP from local storage. Confirm the displayed model name/size, replacement behavior, and private storage. Try an invalid-layout archive, traversal paths, duplicate/conflicting entries, a corrupt ZIP, a cancellation during extraction, and low free storage. Attempt replacement/removal while Vosk is loading or recognizing; model management should stay blocked until the recognizer releases the model. Existing model data should remain usable after rejected/cancelled replacement. Check that the structural importer does not claim native compatibility before the model is loaded.
2. **Recognizer routing:** With Voice features enabled, test Vosk explicitly, Android explicitly, and Automatic. With Vosk selected and no model, confirm a clear import prompt rather than Android/network fallback. With Android selected and unavailable, confirm an unavailable message rather than Vosk/network fallback. Verify Android speech input is offered only on API 31+ when the on-device recognizer reports availability.
3. **Microphone and transcript controls:** Deny and grant `RECORD_AUDIO`; verify the permission is requested only after Voice features are enabled and input is started. Test tap-to-toggle and press-and-hold, stop during model loading, and stop/background/navigate away while recognizing. Confirm Vosk teardown does not stall the UI and model management stays blocked until native resources are released. Confirm partial text is not auto-submitted and can be reviewed/edited before sending. Verify cancellation clears the active transcript and does not save audio. Check TTS only with a local installed voice.
4. **File safety:** Authorize one SAF tree and test filename/type search, bounded content search with harmless text fixtures, folder creation, copy/move, rename, deletion, ZIP creation with repeated source names, and ZIP extraction with duplicate/unsafe paths. Content search should match case-insensitively only in TXT/MD/CSV/JSON/LOG, read no more than 256 KiB per file and 16 MiB total, keep content on-device and show cancellation/progress. Before copy/move, verify the batch preflight rejects an unauthorized/unreadable source, unsafe name, known oversized file or known total over 1,500 MiB before writing any destination file. Unknown source lengths remain subject to streaming caps; confirm the UI explicitly says SAF does not provide a reliable generic destination free-space estimate. Copy/move is limited to 512 MiB per file; verify the on-screen per-file progress, growing-source rejection and partial-output cleanup. If source deletion cannot be confirmed during a move, verify NOVA preserves the completed destination copy and asks the user to check both locations. Use two same-content files with different names to test the duplicate finder; verify a hash mismatch is not grouped, files over 50 MiB are skipped, total hashing stays under 512 MiB and cancellation responds. The finder must never delete files. Confirm operations remain inside authorized trees, do not overwrite existing destination items, and cancellation cleans partial files where the document provider permits it. Verify completed irreversible deletions are clearly reported.
5. **Execution policy:** In Manual mode, confirm every device action. In Smart mode, test allowlisted and excluded actions, including extreme volume deltas, alarm/timer, Do Not Disturb and invalid URLs. In Trusted Routines mode, test exact-step authorization, daily attempt limits, and changed steps. Confirm return from Android settings always requires a fresh explicit confirmation.
6. **Release identity and privacy:** Verify installed APK reports `com.seedzero.ai`, version `4.2.0` / code `402`, ARM64 native library, and no Internet permission. Confirm the app works with airplane mode on; do not treat Android's separate Settings UI or the user's file picker as app network access.
7. **Experimental screen access:** With harmless test content, verify consent defaults off, the disclosure precedes opt-in, and Android service enablement is separate. Attempt a reviewed open-then-read plan; check node/character limits, editable/password exclusion, no page body in routine/action history, and behavior when the foreground app changes. Verify ambiguous or unverified taps fail closed, revocation blocks further requests, and Android service disablement is separate. Test explicit `Plan:` commands in all execution modes to verify they never auto-run. Do not use sensitive content or treat a failure to expose a password field as proof that all private content is filtered.
8. **Downloads handoff:** Open Android Downloads from Files, including on a device with no matching handler. Confirm this does not authorize a storage tree and that SAF provider restrictions are respected.

Record Android version/device, model archive identity and size, free RAM/storage, exact steps, observed results and logs before claiming physical validation. Use only models and files the tester is authorized to use.
