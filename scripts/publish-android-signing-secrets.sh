#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
KEYSTORE="$ROOT/android/seed-zero-release.p12"
ENV_FILE="$ROOT/android/signing.env"
REPOSITORY="${GITHUB_REPOSITORY:-mbi12/My-game}"

if [[ ! -f "$KEYSTORE" || ! -f "$ENV_FILE" ]]; then
  echo "Create a release key first with: npm run android:signing:generate" >&2
  exit 1
fi
if ! command -v gh >/dev/null 2>&1; then
  echo "GitHub CLI (gh) is required to upload Actions secrets." >&2
  exit 1
fi

# shellcheck disable=SC1090
source "$ENV_FILE"

base64 < "$KEYSTORE" | tr -d '\n' | gh secret set ANDROID_KEYSTORE_BASE64 --repo "$REPOSITORY"
gh secret set ANDROID_KEYSTORE_PASSWORD --repo "$REPOSITORY" --body "$ANDROID_KEYSTORE_PASSWORD"
gh secret set ANDROID_KEY_ALIAS --repo "$REPOSITORY" --body "$ANDROID_KEY_ALIAS"
gh secret set ANDROID_KEY_PASSWORD --repo "$REPOSITORY" --body "$ANDROID_KEY_PASSWORD"

echo "Android release signing secrets were uploaded to $REPOSITORY."
