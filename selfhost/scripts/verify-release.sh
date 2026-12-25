#!/bin/sh
# Rebuild a GitHub release locally and check it matches CI's APK, signature aside.
#
#   selfhost/scripts/verify-release.sh fork-2026.12.20 [owner/repo]
#
# Downloads the release APK, builds the tagged commit from a clean snapshot with the release's app
# id and no signing secrets (so a development key signs it), and compares the two with
# apk_content_digest.py: same files, same bytes, same order, ignoring the APK Signing Block. Uses
# Apple `container` when present, otherwise `docker buildx`.
set -eu
TAG=${1:?usage: verify-release.sh TAG [owner/repo]}
REPO=${2:-prasincs/rexling}
APP_ID=${APP_ID:-io.imja.rexling}
ABIS=${ABIS:-arm64-v8a,x86_64}
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
BUILDER_CACHE_MIB=${BUILDER_CACHE_MIB:-20000}
WORK=$(mktemp -d "${TMPDIR:-/tmp}/rexling-verify.XXXXXX")
cleanup() {
  trap - EXIT INT TERM
  rm -rf "$WORK"
  if command -v container >/dev/null 2>&1 && [ "${BUILDER_CACHE_MIB:-20000}" -gt 0 ] 2>/dev/null; then
    container exec buildkit buildctl prune --keep-storage "$BUILDER_CACHE_MIB" >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT
trap 'cleanup; exit 130' INT
trap 'cleanup; exit 143' TERM

echo "==> downloading the $TAG APK from $REPO"
mkdir -p "$WORK/ci"
gh release download "$TAG" -R "$REPO" -p '*.apk' -D "$WORK/ci"
set -- "$WORK"/ci/*.apk
[ "$#" -eq 1 ] && [ -f "$1" ] || { echo "expected one APK in the release, got: $*" >&2; exit 1; }
ci_apk=$1

echo "==> snapshot of $TAG"
git -C "$ROOT" fetch -q --depth 1 "https://github.com/$REPO.git" "refs/tags/$TAG:refs/tags/$TAG" 2>/dev/null || true
commit=$(git -C "$ROOT" rev-list -n 1 "$TAG")
git init -q "$WORK/src"
git -C "$WORK/src" fetch -q --depth 1 "file://$ROOT" "$commit"
git -C "$WORK/src" checkout -q --detach FETCH_HEAD

echo "==> building $commit with app id $APP_ID (no signing secrets)"
if command -v container >/dev/null 2>&1; then
  container build --progress plain -f "$WORK/src/selfhost/Dockerfile" \
    --cpus "${BUILDER_CPUS:-12}" --memory "${BUILDER_MEMORY_GIB:-16}G" \
    --build-arg APP_ID="$APP_ID" --build-arg ABIS="$ABIS" \
    --target dist --output type=local,dest="$WORK/local" "$WORK/src" > "$WORK/build.log" 2>&1 \
    || { tail -n 40 "$WORK/build.log"; exit 1; }
else
  docker buildx build --progress plain -f "$WORK/src/selfhost/Dockerfile" \
    --build-arg APP_ID="$APP_ID" --build-arg ABIS="$ABIS" \
    --target dist --output type=local,dest="$WORK/local" "$WORK/src" > "$WORK/build.log" 2>&1 \
    || { tail -n 40 "$WORK/build.log"; exit 1; }
fi
local_apk=$(find "$WORK/local" -name 'Rexling-*-release.apk' | head -1)
[ -f "$local_apk" ] || { echo "no APK in the local build output" >&2; exit 1; }

echo "==> comparing (signatures ignored)"
python3 "$ROOT/selfhost/scripts/apk_content_digest.py" "$ci_apk" "$local_apk"
