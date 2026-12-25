#!/bin/sh
# Publish the newest GitHub release of the fork (CI-built, io.imja.rexling, CI release key) to the
# local release channel, served on 127.0.0.1:${RELEASE_PORT:-8089} beside the dev channel (8088).
# Run daily by selfhost/launchd/io.imja.rexling.fetch-release.plist, or by hand.
#
# Before publishing, every check must pass, else nothing changes:
#   1. the APK's SHA-256 matches the release's .sha256 asset and latest.json;
#   2. GitHub's build provenance attestation verifies for this repository (gh attestation verify);
#   3. publish.py: the APK's v2/v3 signers are exactly the pinned CI certificate (the committed
#      .github/release-signing-cert.pem, pinned when the channel is created), and the release is
#      not older than the current one.
# The content digest (signature excluded) is logged; the release also publishes it.
set -eu
REPO=${REPO:-prasincs/rexling}
SELFHOST=$(cd "$(dirname "$0")/.." && pwd)
ROOT=$(dirname "$SELFHOST")
STATE=${STATE:-$SELFHOST/out/channel-release}
PORT=${RELEASE_PORT:-8089}
NAME=rexling-release
IMAGE=updatehost:latest
PACKAGE=io.imja.rexling
PATH=/opt/homebrew/bin:/usr/local/bin:$PATH   # launchd starts with a minimal PATH
log() { echo "$(date -u +%Y-%m-%dT%H:%M:%SZ) $*"; }

tag=$(gh release view -R "$REPO" --json tagName -q .tagName 2>/dev/null) || { log "no release on $REPO yet"; exit 0; }
if [ "$(cat "$STATE/.last-tag" 2>/dev/null)" = "$tag" ]; then log "up to date ($tag)"; exit 0; fi
log "new release $tag"

work=$(mktemp -d "${TMPDIR:-/tmp}/rexling-release.XXXXXX")
trap 'rm -rf "$work"' EXIT
gh release download "$tag" -R "$REPO" -D "$work" -p '*.apk' -p '*.apk.sha256' -p '*.content-sha256' -p latest.json
set -- "$work"/*.apk
[ "$#" -eq 1 ] && [ -f "$1" ] || { log "error: expected one APK in $tag, got: $*"; exit 1; }
apk=$1

# 1. checksum
(cd "$work" && shasum -a 256 -c "$(basename "$apk").sha256") >/dev/null || { log "error: SHA-256 mismatch"; exit 1; }
# 2. provenance: built by this repository's release workflow on GitHub Actions
gh attestation verify "$apk" -R "$REPO" >/dev/null || { log "error: provenance attestation does not verify"; exit 1; }

# 3. channel with the CI certificate pinned from the committed PEM at the tag
if [ ! -f "$STATE/channel.json" ]; then
  pem=$(gh api "repos/$REPO/contents/.github/release-signing-cert.pem?ref=$tag" -H "Accept: application/vnd.github.raw")
  cert=$(printf '%s\n' "$pem" | openssl x509 -noout -fingerprint -sha256 | sed 's/.*=//' | tr -d ':' | tr 'A-F' 'a-f')
  echo "$cert" | grep -Eq '^[0-9a-f]{64}$' || { log "error: no release signing certificate at $tag"; exit 1; }
  python3 "$ROOT/updatehost/publish.py" init --state "$STATE" --package "$PACKAGE" --cert-sha256 "$cert" --title "Rexling"
fi

# Notes: the newest CHANGELOG.md section at the tag.
gh api "repos/$REPO/contents/CHANGELOG.md?ref=$tag" -H "Accept: application/vnd.github.raw" 2>/dev/null \
  | python3 -c 'import re,sys
t=re.sub(r"<!--.*?-->","",sys.stdin.read(),flags=re.S)
m=re.search(r"^## .*?(?=^## |\Z)",t,re.S|re.M)
sys.stdout.write(m.group(0).strip()+"\n" if m else "")' > "$work/notes.md" || : > "$work/notes.md"

set -- --state "$STATE" --apk "$apk" --release-json "$work/latest.json"
[ -s "$work/notes.md" ] && set -- "$@" --notes "$work/notes.md"
python3 "$ROOT/updatehost/publish.py" release "$@"
log "content digest (signature excluded): $(python3 "$SELFHOST/scripts/apk_content_digest.py" "$apk")"
echo "$tag" > "$STATE/.last-tag"

# Serve it (read-only, unprivileged, loopback only), like the dev channel.
if ! container ls 2>/dev/null | grep -q "^$NAME "; then
  container delete "$NAME" >/dev/null 2>&1 || true
  container run -d --name "$NAME" --read-only --cap-drop ALL --user 65534:65534 \
    --mount type=bind,source="$STATE",target=/srv/updates,readonly \
    -p "127.0.0.1:$PORT:8080" "$IMAGE" >/dev/null
fi
log "published $tag at http://127.0.0.1:$PORT/"
