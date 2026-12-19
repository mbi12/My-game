#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUTPUT="${1:-$ROOT/dist/nova-android/nova-source.zip}"
if [[ "$OUTPUT" != /* ]]; then OUTPUT="$ROOT/$OUTPUT"; fi
mkdir -p "$(dirname "$OUTPUT")"

# Build from the working tree, not Git HEAD: this also includes new source files and
# uncommitted changes when a user asks for an immediate source download. Keep the
# allowlist explicit so models, downloaded llama.cpp, signing files and build outputs
# can never leak into the archive.
STAGE="$(mktemp -d)"
trap 'rm -rf "$STAGE"' EXIT
mkdir -p "$STAGE/nova-source"
FILES=(
  .github/workflows/build.yml
  README.md
  docs/NOVA-BUILD.md
  docs/NOVA-V4.1-VALIDATION.md
  docs/NOVA-V4.2-VALIDATION.md
  scripts/prepare-android-ai-engine.sh
  scripts/create-nova-source-archive.sh
  android/app/build.gradle
  android/app/proguard-rules.pro
  android/app/src/main/AndroidManifest.xml
  android/app/src/main/cpp/CMakeLists.txt
  android/app/src/main/cpp/native_engine.cpp
  android/app/src/main/java/com/seedzero/ai
  android/app/src/main/res
  android/app/src/test
  android/app/src/androidTest
  android/build.gradle
  android/gradle.properties
  android/gradle/wrapper
  android/gradlew
  android/gradlew.bat
  android/settings.gradle
  android/variables.gradle
)
for path in "${FILES[@]}"; do
  [[ -e "$ROOT/$path" ]] || { echo "Required source file is missing: $path" >&2; exit 1; }
done
(
  cd "$ROOT"
  cp -a --parents "${FILES[@]}" "$STAGE/nova-source/"
)
# Capacitor's ignored res/xml/config.xml is generated during its build and is not
# needed by this native Kotlin application; never include that local artifact.
rm -f "$STAGE/nova-source/android/app/src/main/res/xml/config.xml"
rm -f "$OUTPUT"
(
  cd "$STAGE"
  zip -qr "$OUTPUT" nova-source
)
unzip -Z1 "$OUTPUT" > "$STAGE/file-list.txt"
grep -q '^nova-source/android/app/src/main/cpp/native_engine.cpp$' "$STAGE/file-list.txt"
grep -q '^nova-source/android/app/src/test/' "$STAGE/file-list.txt"
python3 - "$STAGE/file-list.txt" <<'PY'
from pathlib import PurePosixPath
import sys

paths = [line.strip() for line in open(sys.argv[1], encoding="utf-8") if line.strip()]
for path in paths:
    parts = PurePosixPath(path).parts
    lower = path.lower()
    if (
        "llama.cpp" in parts
        or lower.endswith((".gguf", ".p12", ".jks", ".keystore", ".pem"))
        or PurePosixPath(path).name in {"signing.env", "local.properties"}
        or path == "nova-source/android/app/src/main/res/xml/config.xml"
        or any(part in {"build", ".cxx"} for part in parts)
    ):
        raise SystemExit(f"Forbidden generated or sensitive source-archive entry: {path}")
PY

echo "Created NOVA source archive from the working tree: $OUTPUT"
sha256sum "$OUTPUT"
