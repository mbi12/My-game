#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
KEYSTORE="$ROOT/android/seed-zero-release.p12"
ENV_FILE="$ROOT/android/signing.env"
ALIAS="seedzero-release"

if [[ -e "$KEYSTORE" || -e "$ENV_FILE" ]]; then
  echo "A signing keystore or signing.env already exists. Refusing to overwrite it." >&2
  exit 1
fi
if ! command -v openssl >/dev/null 2>&1; then
  echo "OpenSSL is required to create the release signing key." >&2
  exit 1
fi

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT
STORE_PASSWORD="$(openssl rand -hex 24)"

openssl req -x509 -newkey rsa:3072 -nodes -sha256 -days 36500 \
  -keyout "$TMP_DIR/release-key.pem" \
  -out "$TMP_DIR/release-cert.pem" \
  -subj "/CN=Seed Zero Android Release/O=Seed Zero"
openssl pkcs12 -export \
  -inkey "$TMP_DIR/release-key.pem" \
  -in "$TMP_DIR/release-cert.pem" \
  -name "$ALIAS" \
  -out "$KEYSTORE" \
  -passout "pass:$STORE_PASSWORD"
chmod 600 "$KEYSTORE"

{
  printf 'export ANDROID_KEYSTORE_PATH=%q\n' "$KEYSTORE"
  printf 'export ANDROID_KEYSTORE_PASSWORD=%q\n' "$STORE_PASSWORD"
  printf 'export ANDROID_KEY_ALIAS=%q\n' "$ALIAS"
  printf 'export ANDROID_KEY_PASSWORD=%q\n' "$STORE_PASSWORD"
} > "$ENV_FILE"
chmod 600 "$ENV_FILE"

echo "Created a private Android release keystore at android/seed-zero-release.p12."
echo "Signing credentials are in the ignored file android/signing.env. Back up both securely."
echo "Source android/signing.env before a local release build. Never commit either file."
