#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TARGET="$ROOT/android/app/src/main/cpp/llama.cpp"
VERSION="v0.3.9"
EXPECTED_COMMIT="b1d23df0bbd327b774083b5cf88e67ca0dd52b92"
EXPECTED_LLAMA_COMMIT="8733e0cf6eefc7c7752297cc22d0836706f4222c"
MARKER="$TARGET/.seed-zero-source-commit"
SOURCE_MARKER="$EXPECTED_COMMIT:$EXPECTED_LLAMA_COMMIT"

if [[ -f "$MARKER" && "$(cat "$MARKER")" == "$SOURCE_MARKER" && -f "$TARGET/CMakeLists.txt" ]]; then
  echo "Pinned llama.cpp source is already prepared ($VERSION)."
  exit 0
fi

WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT
SOURCE="$WORK_DIR/llama-cpp-python"

git clone --depth 1 --branch "$VERSION" \
  https://github.com/abetlen/llama-cpp-python.git "$SOURCE"
ACTUAL_COMMIT="$(git -C "$SOURCE" rev-parse HEAD)"
if [[ "$ACTUAL_COMMIT" != "$EXPECTED_COMMIT" ]]; then
  echo "Unexpected source revision: $ACTUAL_COMMIT" >&2
  exit 1
fi

git -C "$SOURCE" submodule update --init --depth 1 vendor/llama.cpp
ACTUAL_LLAMA_COMMIT="$(git -C "$SOURCE/vendor/llama.cpp" rev-parse HEAD)"
if [[ "$ACTUAL_LLAMA_COMMIT" != "$EXPECTED_LLAMA_COMMIT" ]]; then
  echo "Unexpected llama.cpp submodule revision: $ACTUAL_LLAMA_COMMIT" >&2
  exit 1
fi

mkdir -p "$(dirname "$TARGET")"
if [[ -e "$TARGET" && ! -f "$MARKER" ]]; then
  echo "Refusing to replace an unmanaged llama.cpp directory at $TARGET." >&2
  exit 1
fi
rm -rf "$TARGET"
cp -a "$SOURCE/vendor/llama.cpp" "$TARGET"
rm -f "$TARGET/.git"
printf '%s\n' "$SOURCE_MARKER" > "$MARKER"

echo "Prepared llama.cpp from $VERSION ($EXPECTED_COMMIT; $EXPECTED_LLAMA_COMMIT)."
