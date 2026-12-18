# SEED ZERO

A local-first hybrid learning app that learns input/response associations from examples and can search your own notes offline. It combines exact recall with on-device sentence-vector retrieval, a small neural network, feedback, practice, imported text/Markdown notes, and JSON backups. Learning data stays on-device; there is no hosted AI model.

## Web version

Open `index.html` in a modern browser. To use its install prompt and offline cache locally, serve it on localhost:

```sh
python3 -m http.server 4173
```

Then open `http://localhost:4173`. A published web install requires HTTPS.

## Android app

This repository now includes a native Android wrapper. Build a local debug APK with Node 22+, Java 21, and Android SDK 36 installed:

```sh
npm ci
npm run android:debug
```

The APK is written to `android/app/build/outputs/apk/debug/app-debug.apk`. You can also open the Android project in Android Studio with `npm run android:open`.

### Download and update the APK

A signed APK is built by `.github/workflows/android-apk.yml`. Releases are published to this public repository's GitHub Releases; the app checks the latest release from **Memory management → Check for app updates**. When one is available, choose **Download & install**. Android will ask you to allow installs from Seed Zero (the first time) and confirm each APK update; Android does not permit a sideloaded app to silently replace itself.

For release builds, generate a private signing key with `npm run android:signing:generate`. This creates an ignored keystore and `android/signing.env`; back up both securely. Source the env file before a local release build: `source android/signing.env && npm run android:release`. To configure the four GitHub Actions secrets (`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`), run `npm run android:signing:publish` with a GitHub CLI login that has Actions-secrets write access. Reuse the same key for every release, or Android will refuse to update an existing installation. The workflow uploads an APK artifact for manual runs and publishes APK/update metadata for `v*` tags. Increase `versionCode` and update `versionName` in `android/app/build.gradle` for each release.

The native updater verifies the APK checksum and package/version before handing it to Android's installer. The Android app keeps its brain in on-device WebView storage. Installing a newer APK **over the existing app** preserves that app data: the package ID remains `com.seedzero.app`, and every update must use the same private signing key and a higher `versionCode`. Do not uninstall Seed Zero, clear its storage, or install a build signed with a different key if you want to keep the brain. The first move from a browser/PWA to Android is a separate app storage area, so export a brain JSON backup in the old app and import it once in Android. Back up before changing devices or clearing app storage.

## Batch teaching

Open **Train multiple examples at once** in Teaching mode and paste one pair per line, separated by `=>` or a tab:

```text
hello => Hi there!
what is your name? => I am Seed Zero.
```

Blank lines and lines starting with `#` are ignored. Each batch accepts up to 1,000 valid pairs. Seed Zero is not pretrained, so its answers still need to come from examples you provide.

## Import notes for offline search

To add existing information without writing Q&A pairs, open **Memory management → Import notes for offline search**. Paste text or choose a `.txt`, `.md`, or `.markdown` file. Seed Zero splits the text into short passages and searches them on-device; a matching passage is shown with its document title. This is local retrieval, not generated answers, and it does not upload your notes. Each note can contain up to 250,000 characters, with up to 1,000,000 total indexed characters. Imported notes are included in **Export brain** backups and remain on-device across signed in-place app updates.
