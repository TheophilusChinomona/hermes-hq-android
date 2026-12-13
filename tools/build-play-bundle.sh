#!/usr/bin/env bash
# Build the signed Google Play bundle (play flavor: no self-updater, no REQUEST_INSTALL_PACKAGES).
# usage: tools/build-play-bundle.sh [--version-code N]
# versionCode defaults to minutes since 2026-01-01 UTC (same scheme as tools/publish-update.sh), so Play and
# sideloaded builds always increase together. The signing key is read from the properties file without echoing it;
# with Play App Signing this key is the upload key.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PROPS="${HQ_RELEASE_PROPERTIES:-$HOME/private_keys/hq-android-release.properties}"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}"
VERSION_CODE=$(( ($(date -u +%s) - 1767225600) / 60 ))
if [[ "${1:-}" == "--version-code" ]]; then VERSION_CODE="${2:?}"; fi
[[ -f "$PROPS" ]] || { echo "Release key properties not found: $PROPS" >&2; exit 1; }
prop() { awk -v k="$1" 'index($0, k "=") == 1 { sub(/^[^=]*=/, ""); sub(/\r$/, ""); print; exit }' "$PROPS"; }
STORE_FILE="$(prop storeFile)"
[[ "$STORE_FILE" == /* ]] || STORE_FILE="$(cd "$(dirname "$PROPS")" && pwd)/$STORE_FILE"
export ANDROID_KEYSTORE_PATH="$STORE_FILE"
ANDROID_KEYSTORE_PASSWORD="$(prop storePassword)"; ANDROID_KEY_ALIAS="$(prop keyAlias)"; ANDROID_KEY_PASSWORD="$(prop keyPassword)"
export ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_ALIAS ANDROID_KEY_PASSWORD
for v in ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_ALIAS ANDROID_KEY_PASSWORD; do
  [[ -n "${!v}" ]] || { echo "The release key properties are missing a value ($v)." >&2; exit 1; }
done
cd "$ROOT"
./gradlew -q --no-daemon bundlePlayRelease -PversionCode="$VERSION_CODE"
AAB="$ROOT/app/build/outputs/bundle/playRelease/app-play-release.aab"
[[ -f "$AAB" ]] || { echo "bundlePlayRelease produced no AAB." >&2; exit 1; }
echo "HQ $(sed -n 's/^hqVersionName=//p' gradle.properties) (versionCode $VERSION_CODE)"
echo "AAB: $AAB"
