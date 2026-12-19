#!/usr/bin/env bash
set -euo pipefail

APK="${1:-}"
RELEASE_APK="${2:-}"

if [[ -z "$APK" || -z "$RELEASE_APK" || ! -f "$APK" || ! -f "$RELEASE_APK" ]]; then
  echo "Usage: $0 <candidate.apk> <currently-released.apk>" >&2
  exit 2
fi

if ! command -v apkanalyzer >/dev/null 2>&1; then
  echo "apkanalyzer is required (install Android SDK command-line tools)." >&2
  exit 2
fi

if ! command -v apksigner >/dev/null 2>&1; then
  echo "apksigner is required (install Android build-tools)." >&2
  exit 2
fi

candidate_id="$(apkanalyzer manifest application-id "$APK")"
release_id="$(apkanalyzer manifest application-id "$RELEASE_APK")"
candidate_version="$(apkanalyzer manifest version-code "$APK")"
release_version="$(apkanalyzer manifest version-code "$RELEASE_APK")"
candidate_cert="$(apksigner verify --print-certs "$APK" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p' | head -n 1)"
release_cert="$(apksigner verify --print-certs "$RELEASE_APK" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p' | head -n 1)"

printf 'Candidate application ID: %s\nReleased application ID:  %s\n' "$candidate_id" "$release_id"
printf 'Candidate version code:  %s\nReleased version code:   %s\n' "$candidate_version" "$release_version"
printf 'Candidate cert SHA-256:  %s\nReleased cert SHA-256:   %s\n' "$candidate_cert" "$release_cert"

[[ "$candidate_id" == "$release_id" ]] || { echo "Application IDs differ; this is not an in-place update." >&2; exit 1; }
[[ "$candidate_version" =~ ^[0-9]+$ && "$release_version" =~ ^[0-9]+$ ]] || { echo "Could not read numeric version codes." >&2; exit 1; }
(( candidate_version > release_version )) || { echo "Candidate version code must be greater than released APK." >&2; exit 1; }
[[ -n "$candidate_cert" && "$candidate_cert" == "$release_cert" ]] || { echo "Signing certificate mismatch; refusing in-place update." >&2; exit 1; }

echo "Release identity verified: application ID, version code, and signing certificate are compatible."
