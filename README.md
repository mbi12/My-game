# SEED ZERO

A local-first learning app that learns input/response associations, searches your notes offline, and can optionally use an imported GGUF language model for generated replies on Android. Its Android-only **Controls** tab also reads basic battery/storage status and offers explicit, allowlisted phone shortcuts. Taught examples and matching note passages take priority; the local model is an inference fallback, not a model Seed Zero trains or a hosted AI service. The learned brain, imported notes, model file, and local AI chat history all stay on-device.

## Web version

Open `index.html` in a modern browser. To use its install prompt and offline cache locally, serve it on localhost:

```sh
python3 -m http.server 4173
```

Then open `http://localhost:4173`. A published web install requires HTTPS.

## Android app

This repository includes a native Android wrapper. Build a local debug APK with Node 22+, Java 21, Android SDK 36, NDK 27.2.12479018, and CMake 3.22.1 installed. The first Android sync downloads the pinned llama.cpp source from GitHub:

```sh
npm ci
npm run android:debug
```

The APK is written to `android/app/build/outputs/apk/debug/app-debug.apk`. You can also open the Android project in Android Studio with `npm run android:open`.

### On-device model chat

On a 64-bit ARM Android device, open **Settings → Local AI model → Import GGUF model** and choose a compatible instruction/chat model. The base app remains available on other supported Android devices, but native inference currently targets `arm64-v8a`. Seed Zero copies the model into private app storage, validates it, and uses llama.cpp on the CPU. No model weights are bundled or fetched by the app; you choose the `.gguf` file yourself. Imports are capped at 4 GB. Use a small quantized model; large files can exceed available storage or RAM. This is local inference with a pretrained model, not fine-tuning. When an imported model is available, it generates a reply only when no taught answer or sufficiently strong note passage matches. The performance menu trades battery use for reply length and speed.

### Android device controls

The **Controls** tab is available only in the installed Android app. It shows battery percentage/temperature, available space on Android's data partition, and media-stream volume; it can toggle the torch, set media volume, set screen brightness, open the camera/settings/calculator app when present, and open the Clock alarm screen for you to review. Camera permission is requested only when turning on the torch. Brightness changes use Android's separate system-write access screen; no value is written before the user returns and confirms that access.

Phone actions parsed from chat are never executed by a model or by text alone: Seed Zero displays a separate **Run action** confirmation first. The chat allowlist is limited to the named shortcuts and basic status queries. System-wide playback controls are intentionally not included because Android restricts controlling another app's media session; use the music app, notification shade, or lock screen instead. Browser/PWA builds keep the learning features but do not access Android controls. Physical-device testing is still required for permissions and OEM-specific intents.

The V3 update keeps the existing `com.seedzero.app` package and original release signing key. The learned brain remains under `seed_zero_hybrid_v1`; the imported GGUF file is stored separately in app-private storage and survives signed in-place APK updates. Existing Android app-backup behavior is retained, with backup rules excluding the potentially multi-gigabyte model and any interrupted-import temporary file. **Export brain** backs up learned examples and imported notes, but not the GGUF model or Local AI chat history. Removing the model deletes only that model file; uninstalling the app or clearing app data removes all local data.

### Download and update the APK

A signed APK is built by `.github/workflows/android-apk.yml`. Releases are published to this public repository's GitHub Releases; the app checks the latest stable release from **Settings → Check for app updates**. When one is available, choose **Download & install**. Android will ask you to allow installs from Seed Zero (the first time) and confirm each APK update; Android does not permit a sideloaded app to silently replace itself.

For release builds, generate a private signing key with `npm run android:signing:generate`. This creates an ignored keystore and `android/signing.env`; back up both securely. Source the env file before a local release build: `source android/signing.env && npm run android:release`. To configure the four GitHub Actions secrets (`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`), run `npm run android:signing:publish` with a GitHub CLI login that has Actions-secrets write access. Reuse the same key for every release, or Android will refuse to update an existing installation. The workflow uploads an APK artifact for manual runs and publishes APK/update metadata for `v*` tags. Increase `versionCode` and update `versionName` in `android/app/build.gradle` for each release.

The native updater verifies the APK checksum and package/version before handing it to Android's installer. The Android app keeps its brain in on-device WebView storage. Installing a newer APK **over the existing app** preserves that app data: the package ID remains `com.seedzero.app`, and every update must use the same private signing key and a higher `versionCode`. Do not uninstall Seed Zero, clear its storage, or install a build signed with a different key if you want to keep the brain. The first move from a browser/PWA to Android is a separate app storage area, so export a brain JSON backup in the old app and import it once in Android. Back up before changing devices or clearing app storage.

## Batch teaching

Open **Memory → Teach a response → Import a batch of lessons** and paste one pair per line, separated by `=>` or a tab:

```text
hello => Hi there!
what is your name? => I am Seed Zero.
```

Blank lines and lines starting with `#` are ignored. Each batch accepts up to 1,000 valid pairs. The learned association brain is not pretrained; its stored responses come from examples you provide. On Android, an optional imported GGUF model can generate separate local fallback replies.

## Import notes for offline search

To add existing information without writing Q&A pairs, open **Memory → Offline notes → Manage notes library**. Paste text or choose a `.txt`, `.md`, or `.markdown` file. Seed Zero splits the text into short passages and searches them on-device; a matching passage is shown with its document title. This is local retrieval, not generated answers, and it does not upload your notes. Each note can contain up to 250,000 characters, with up to 1,000,000 total indexed characters. Imported notes are included in **Export brain** backups and remain on-device across signed in-place app updates.
