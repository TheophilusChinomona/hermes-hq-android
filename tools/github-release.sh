#!/usr/bin/env bash
# Publishes a GitHub release for a tagged version: the CHANGELOG.md section as notes, plus the signed APK.
#   tools/github-release.sh v0.4.4 path/to/app-direct-release.apk
# The APK must be the signed "direct" release build of that tag (tools/publish-update.sh builds it).
set -euo pipefail
TAG="${1:?usage: github-release.sh <tag> <apk>}"
APK="${2:?usage: github-release.sh <tag> <apk>}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VERSION="${TAG#v}"
REPO="${GITHUB_REPO:-dmkjr/hermes-hq-android}"

[[ -f "$APK" ]] || { echo "APK not found: $APK" >&2; exit 1; }
git -C "$ROOT" rev-parse -q --verify "refs/tags/$TAG" >/dev/null || { echo "No tag $TAG" >&2; exit 1; }

NOTES="$(mktemp)"; trap 'rm -f "$NOTES"' EXIT
# The "## [x.y.z]" section of CHANGELOG.md, without its heading.
awk -v v="$VERSION" '
  $0 ~ "^## \\[" v "\\]" { on = 1; next }
  on && /^## \[/ { exit }
  on { print }
' "$ROOT/CHANGELOG.md" | sed -e '/./,$!d' > "$NOTES"
[[ -s "$NOTES" ]] || { echo "No CHANGELOG.md section for $VERSION" >&2; exit 1; }
{
  echo
  echo "---"
  echo "**Download:** \`HQ-$VERSION.apk\` below is signed and installs on Android 9 or later (allow installs from your browser or file manager)."
  echo "Prefer the Play Store? Join the public beta: https://play.google.com/apps/testing/net.sitekings.hermeshq"
} >> "$NOTES"

ASSET="$(mktemp -d)/HQ-$VERSION.apk"
cp "$APK" "$ASSET"
SHA="$(shasum -a 256 "$ASSET" | awk '{print $1}')"
# update.json for the in-app updater (Settings › About › Updates). The app reads
# https://github.com/<repo>/releases/latest/download/update.json. The apk address is pinned to this tag, so an
# offer made just before the next release still downloads after "latest" moves on.
FEED="$(dirname "$ASSET")/update.json"
AAPT2="$(ls -d "${ANDROID_HOME:-$HOME/Library/Android/sdk}"/build-tools/*/aapt2 | sort -V | tail -1)"
CODE="$("$AAPT2" dump badging "$APK" 2>/dev/null | head -1 | sed -E "s/.*versionCode='([0-9]+)'.*/\1/" || true)"
[[ "$CODE" =~ ^[0-9]+$ ]] || { echo "Couldn't read the APK's versionCode" >&2; exit 1; }
python3 - "$FEED" "$CODE" "$VERSION" "https://github.com/$REPO/releases/download/$TAG/HQ-$VERSION.apk" "$SHA" "$(stat -f %z "$ASSET")" "$NOTES" <<'PY'
import json, sys
out, code, name, apk, sha, size, notes = sys.argv[1:]
body = open(notes).read().split("\n---\n")[0].strip()
json.dump({"versionCode": int(code), "versionName": name, "apk": apk, "sha256": sha, "size": int(size), "notes": body},
          open(out, "w"), indent=2)
PY
echo "SHA-256 of HQ-$VERSION.apk: \`$SHA\`" >> "$NOTES"

if gh release view "$TAG" -R "$REPO" >/dev/null 2>&1; then
  gh release edit "$TAG" -R "$REPO" --title "HQ $VERSION" --notes-file "$NOTES" --latest
  gh release upload "$TAG" -R "$REPO" "$ASSET" "$FEED" --clobber
else
  gh release create "$TAG" -R "$REPO" --title "HQ $VERSION" --notes-file "$NOTES" --verify-tag --latest "$ASSET" "$FEED"
fi
rm -rf "$(dirname "$ASSET")"
gh release view "$TAG" -R "$REPO" --json url -q .url
