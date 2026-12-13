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
echo "SHA-256 of HQ-$VERSION.apk: \`$SHA\`" >> "$NOTES"

if gh release view "$TAG" -R "$REPO" >/dev/null 2>&1; then
  gh release edit "$TAG" -R "$REPO" --title "HQ $VERSION" --notes-file "$NOTES" --latest
  gh release upload "$TAG" -R "$REPO" "$ASSET" --clobber
else
  gh release create "$TAG" -R "$REPO" --title "HQ $VERSION" --notes-file "$NOTES" --verify-tag --latest "$ASSET"
fi
rm -rf "$(dirname "$ASSET")"
gh release view "$TAG" -R "$REPO" --json url -q .url
