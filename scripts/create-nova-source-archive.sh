#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUTPUT="${1:-$ROOT/dist/nova-android/nova-source.zip}"
mkdir -p "$(dirname "$OUTPUT")"

# Archive only the standalone NOVA Android project and its reproducible native-source setup.
# This deliberately excludes downloaded llama.cpp, GGUF files, signing material, build output,
# the old Capacitor web app and node_modules.
git -C "$ROOT" archive --format=zip --prefix=nova-source/ HEAD \
  README.md \
  docs/NOVA-BUILD.md \
  scripts/prepare-android-ai-engine.sh \
  android/app/build.gradle \
  android/app/proguard-rules.pro \
  android/app/src/main/AndroidManifest.xml \
  android/app/src/main/cpp/CMakeLists.txt \
  android/app/src/main/cpp/native_engine.cpp \
  android/app/src/main/java/com/seedzero/ai \
  android/app/src/main/res \
  android/app/src/test \
  android/app/src/androidTest \
  android/build.gradle \
  android/gradle.properties \
  android/gradle/wrapper \
  android/gradlew \
  android/gradlew.bat \
  android/settings.gradle \
  android/variables.gradle > "$OUTPUT"

echo "Created NOVA source archive: $OUTPUT"
sha256sum "$OUTPUT"
