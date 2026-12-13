#!/usr/bin/env bash
# Builds a signed release of HQ and publishes it to an update folder that the app reads (Settings › About › Updates).
#
#   tools/publish-update.sh <destination-dir> [--feed-base <public base URL>]
#
# Release flow: bump hqVersionName in gradle.properties, move CHANGELOG.md's Unreleased notes into a new
# "## [x.y.z] - date" section, then run this. It refuses a version with no CHANGELOG.md section, and a version the
# destination already offers (a re-publish needs a bump). That section's text becomes update.json's notes.
#
# <destination-dir> is a local or mounted folder. It receives hq-<versionCode>.apk and update.json (the last 3 APKs are
# kept). --feed-base is the URL that folder is served at, e.g. https://files.example.com/hq/; the build reads
# <feed-base>update.json. Without it the build uses $HQ_UPDATE_FEED, else none (set it in the app instead).
#
# Signing: the release key's properties (storeFile, storePassword, keyAlias, keyPassword) are read from
# $HQ_RELEASE_PROPERTIES (default ~/private_keys/hq-android-release.properties) into the environment only.
# Nothing secret is printed, written or passed on a command line. Do not add `set -x`.
set -euo pipefail

usage() { echo "usage: tools/publish-update.sh <destination-dir> [--feed-base <url>] [--sftp <target-file>]" >&2; exit 2; }

[[ $# -ge 1 ]] || usage
DEST="$1"; shift
FEED_BASE=""
SFTP_TARGET=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --feed-base) [[ $# -ge 2 ]] || usage; FEED_BASE="$2"; shift 2 ;;
    --sftp) [[ $# -ge 2 ]] || usage; SFTP_TARGET="$2"; shift 2 ;;
    *) usage ;;
  esac
done

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PROPS="${HQ_RELEASE_PROPERTIES:-$HOME/private_keys/hq-android-release.properties}"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}"

[[ -f "$PROPS" ]] || { echo "Release key properties not found: $PROPS" >&2; exit 1; }
mkdir -p "$DEST"
DEST="$(cd "$DEST" && pwd)"

# The feed the build checks: <feed-base>update.json, else $HQ_UPDATE_FEED, else none.
FEED_URL="${HQ_UPDATE_FEED:-}"
if [[ -n "$FEED_BASE" ]]; then
  [[ "$FEED_BASE" == https://* || "$FEED_BASE" == http://* ]] || { echo "--feed-base must start with https:// (or http:// on your LAN)" >&2; exit 2; }
  FEED_BASE="${FEED_BASE%/}/"
  FEED_URL="${FEED_BASE}update.json"
fi

# The version (gradle.properties hqVersionName) must have a CHANGELOG.md section and must not be published here yet.
release_info() {
  python3 -I - "$1" "$ROOT" "$DEST" <<'PY'
import json, os, re, sys
mode, root, dest = sys.argv[1:4]
props = open(os.path.join(root, "gradle.properties"), encoding="utf-8").read()
m = re.search(r"^hqVersionName\s*=\s*(\S+)\s*$", props, re.M)
if not m or not re.fullmatch(r"\d+\.\d+\.\d+", m.group(1)):
    sys.exit("gradle.properties needs hqVersionName=x.y.z")
version = m.group(1)
path = os.path.join(root, "CHANGELOG.md")
text = open(path, encoding="utf-8").read() if os.path.exists(path) else ""
sec = re.search(r"^## \[" + re.escape(version) + r"\][^\n]*\n(.*?)(?=^## \[|\Z)", text, re.M | re.S)
notes = sec.group(1).strip() if sec else ""
if not notes:
    sys.exit(f"CHANGELOG.md has no '## [{version}]' section with notes. Move the Unreleased notes into one first.")
feed = os.path.join(dest, "update.json")
if os.path.exists(feed):
    try:
        published = json.load(open(feed, encoding="utf-8")).get("versionName")
    except ValueError:
        sys.exit(f"{feed} isn't valid JSON; fix or remove it first.")
    if published == version:
        sys.exit(f"{version} is already published in {dest}. Bump hqVersionName and add its CHANGELOG.md section.")
print(version if mode == "version" else notes)
PY
}
VERSION_NAME="$(release_info version)"
NOTES="$(release_info notes)"

# A rising versionCode: minutes since 2026-01-01 00:00 UTC, and always above what the folder already offers.
EPOCH_2026=1767225600
NOW="$(date -u +%s)"
VERSION_CODE=$(( (NOW - EPOCH_2026) / 60 ))
if [[ -f "$DEST/update.json" ]]; then
  PREV="$(python3 -I -c 'import json,sys; print(int(json.load(open(sys.argv[1]))["versionCode"]))' "$DEST/update.json" 2>/dev/null || echo 0)"
  if (( VERSION_CODE <= PREV )); then VERSION_CODE=$(( PREV + 1 )); fi
fi

# Read one key from the properties file (key=value; the value may contain '='), without echoing it.
prop() { awk -v k="$1" 'index($0, k "=") == 1 { sub(/^[^=]*=/, ""); sub(/\r$/, ""); print; exit }' "$PROPS"; }
STORE_FILE="$(prop storeFile)"
[[ "$STORE_FILE" == /* ]] || STORE_FILE="$(cd "$(dirname "$PROPS")" && pwd)/$STORE_FILE"
ANDROID_KEYSTORE_PATH="$STORE_FILE"
ANDROID_KEYSTORE_PASSWORD="$(prop storePassword)"
ANDROID_KEY_ALIAS="$(prop keyAlias)"
ANDROID_KEY_PASSWORD="$(prop keyPassword)"
export ANDROID_KEYSTORE_PATH ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_ALIAS ANDROID_KEY_PASSWORD
for v in ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_ALIAS ANDROID_KEY_PASSWORD; do
  [[ -n "${!v}" ]] || { echo "The release key properties are missing a value ($v)." >&2; exit 1; }
done
[[ -f "$ANDROID_KEYSTORE_PATH" ]] || { echo "The release keystore named in $PROPS doesn't exist." >&2; exit 1; }

# Demo sign-in password for Google Play review (not committed; see docs/play/review-access.md).
DEMO_PW_FILE="${HQ_DEMO_PASSWORD_FILE:-$HOME/private_keys/hq-demo-review-password.txt}"
if [[ -z "${HQ_DEMO_PASSWORD:-}" && -f "$DEMO_PW_FILE" ]]; then HQ_DEMO_PASSWORD="$(tr -d '\r\n' < "$DEMO_PW_FILE")"; export HQ_DEMO_PASSWORD; fi
cd "$ROOT"
# --no-daemon: the signing values leave with this build instead of staying in a background Gradle process.
./gradlew -q --no-daemon assembleDirectRelease \
  -PversionCode="$VERSION_CODE" -PhqUpdateFeed="$FEED_URL"
unset ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_PASSWORD ANDROID_KEY_ALIAS ANDROID_KEYSTORE_PATH

BUILT="$ROOT/app/build/outputs/apk/direct/release/app-direct-release.apk"
[[ -f "$BUILT" ]] || { echo "assembleDirectRelease produced no APK." >&2; exit 1; }

APK_NAME="hq-$VERSION_CODE.apk"
cp "$BUILT" "$DEST/.$APK_NAME.tmp"
mv -f "$DEST/.$APK_NAME.tmp" "$DEST/$APK_NAME"

# update.json, written beside the APK and moved into place last so readers never see a half-written feed.
python3 -I - "$DEST" "$APK_NAME" "$VERSION_CODE" "$VERSION_NAME" "$NOTES" <<'PY'
import hashlib, json, os, sys
dest, apk, code, name, notes = sys.argv[1:6]
path = os.path.join(dest, apk)
h = hashlib.sha256()
with open(path, "rb") as f:
    for chunk in iter(lambda: f.read(1 << 20), b""):
        h.update(chunk)
feed = {"versionCode": int(code), "versionName": name, "apk": apk, "sha256": h.hexdigest(),
        "size": os.path.getsize(path), "notes": notes, "minSdk": 28}
tmp = os.path.join(dest, ".update.json.tmp")
with open(tmp, "w") as f:
    json.dump(feed, f, indent=2)
    f.write("\n")
os.replace(tmp, os.path.join(dest, "update.json"))
PY

# Keep the newest 3 APKs.
ls "$DEST" | grep -E '^hq-[0-9]+\.apk$' | sed -E 's/^hq-([0-9]+)\.apk$/\1/' | sort -rn | tail -n +4 \
  | while read -r old; do rm -f "$DEST/hq-$old.apk"; done || true

# ---- Upload (optional) -----------------------------------------------------------------------------------------------
# --sftp <target-file>: a private file (outside the repo, e.g. ~/private_keys/hq-updates-sftp.txt) with lines
#   host=…  user=…  port=22  identity=/path/to/private/key  remote_dir=/path/to/web/root/hq
# The APK goes up first and update.json last (as a temp name, then renamed), so a phone never reads a feed that
# names a missing APK. Key-based login only; nothing secret is printed.
if [[ -n "$SFTP_TARGET" ]]; then
  [[ -f "$SFTP_TARGET" ]] || { echo "SFTP target file not found: $SFTP_TARGET" >&2; exit 1; }
  sget() { sed -n "s/^$1=//p" "$SFTP_TARGET" | head -1; }
  S_HOST="$(sget host)"; S_USER="$(sget user)"; S_PORT="$(sget port)"; S_ID="$(sget identity)"; S_DIR="$(sget remote_dir)"
  [[ -n "$S_HOST" && -n "$S_USER" && -n "$S_ID" && -n "$S_DIR" ]] || { echo "SFTP target needs host, user, identity and remote_dir." >&2; exit 1; }
  sftp -q -b - -P "${S_PORT:-22}" -i "$S_ID" -o BatchMode=yes -o StrictHostKeyChecking=accept-new "$S_USER@$S_HOST" <<SFTP
-mkdir $S_DIR
put $DEST/$APK_NAME $S_DIR/$APK_NAME
put $DEST/update.json $S_DIR/update.json.tmp
-rm $S_DIR/update.json
rename $S_DIR/update.json.tmp $S_DIR/update.json
SFTP
  echo "Uploaded to $S_HOST:$S_DIR"
fi
# -----------------------------------------------------------------------------------------------------------------------

echo "HQ $VERSION_NAME (versionCode $VERSION_CODE)"
echo "APK:  $DEST/$APK_NAME"
echo "Feed: $DEST/update.json"
[[ -n "$FEED_URL" ]] && echo "Built to check: ${FEED_URL%%\?*}" || echo "No feed address built in: set one in Settings › About › Updates › Update Address."
