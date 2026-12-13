#!/usr/bin/env bash
# Show what changed upstream (iOS) since the commit recorded in UPSTREAM.md, in the areas this port follows.
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
upstream="${1:-$here/../hermes-hq-app}"
base="$(grep -oE '[0-9a-f]{40}' "$here/UPSTREAM.md" | head -1)"
[ -n "$base" ] || { echo "No synced commit found in UPSTREAM.md" >&2; exit 1; }
git -C "$upstream" fetch --quiet origin
head="$(git -C "$upstream" rev-parse origin/HEAD 2>/dev/null || git -C "$upstream" rev-parse origin/main)"
echo "Upstream $base..$head"
git -C "$upstream" log --oneline "$base..$head" -- docs/spec HermesKit/Net HermesKit/Chat Tests | head -200
echo
git -C "$upstream" diff --stat "$base..$head" -- docs/spec HermesKit/Net HermesKit/Chat Tests
