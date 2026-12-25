#!/bin/sh
# Sign a remotely-built unsigned APK locally on this Mac, verify it, and publish to the
# local updatehost channel. The release keystore and .env never leave this machine.
#
# Usage:
#   ./selfhost/scripts/sign-local.sh <unsigned-dir> [--variant clean|dirty|preview|profileable] [--make-current]
#
# Expects <unsigned-dir> to contain the output of `selfhost/Dockerfile --target unsigned`:
#   Rexling-*-release.apk, Rexling-*-release.apk.sha256, build-meta.json, build-metrics.json, symbols/
set -eu

SELFHOST=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
ROOT=$(dirname "$SELFHOST")
ENV_FILE="$SELFHOST/.env"
OUT="$SELFHOST/out"
STATE="$OUT/channel"
SIGNER_IMAGE=rexling-signer:local

[ $# -ge 1 ] || { echo "usage: $0 <unsigned-dir> [--variant ...] [--make-current]" >&2; exit 1; }
UNSIGNED=$(CDPATH= cd -- "$1" && pwd); shift
VARIANT=""
MAKE_CURRENT=0
while [ $# -gt 0 ]; do
  case "$1" in
    --variant) VARIANT=$2; shift 2;;
    --make-current) MAKE_CURRENT=1; shift;;
    *) echo "unknown arg: $1" >&2; exit 1;;
  esac
done

env_get() { sed -n "s/^$1=//p" "$ENV_FILE" | tail -n 1; }
SIGN_START=$(date +%s)

# 1. Verify the fetched unsigned artifact before touching the keystore.
[ -f "$UNSIGNED/build-meta.json" ] || { echo "error: missing $UNSIGNED/build-meta.json" >&2; exit 1; }
APK_NAME=$(python3 -c 'import json,sys;print(json.load(open(sys.argv[1]))["apk"])' "$UNSIGNED/build-meta.json")
COMMIT=$(python3 -c 'import json,sys;print(json.load(open(sys.argv[1]))["commit"])' "$UNSIGNED/build-meta.json")
COMMIT_DATE=$(python3 -c 'import json,sys;print(json.load(open(sys.argv[1]))["commit_date"])' "$UNSIGNED/build-meta.json")
APP_ID=$(python3 -c 'import json,sys;print(json.load(open(sys.argv[1]))["package"])' "$UNSIGNED/build-meta.json")
ABIS=$(python3 -c 'import json,sys;print(json.load(open(sys.argv[1]))["abis"])' "$UNSIGNED/build-meta.json")
PROFILEABLE=$(python3 -c 'import json,sys;print("1" if json.load(open(sys.argv[1])).get("profileable") else "0")' "$UNSIGNED/build-meta.json")

(cd "$UNSIGNED" && shasum -a 256 -c "$APK_NAME.sha256") \
  || { echo "error: unsigned APK checksum mismatch" >&2; exit 1; }

# 2. Ensure local keystore & pin exist.
"$SELFHOST/scripts/init-keystore.sh"
SIGNING_CERT_SHA256=$(env_get SIGNING_CERT_SHA256)
[ -n "$SIGNING_CERT_SHA256" ] || { echo "error: SIGNING_CERT_SHA256 missing in $ENV_FILE" >&2; exit 1; }

# 3. Pick container runtime (Docker/Podman if present, else Apple container).
RUNTIME=${RUNTIME:-}
if [ -z "$RUNTIME" ]; then
  if command -v docker >/dev/null 2>&1 && docker info >/dev/null 2>&1; then RUNTIME=docker
  elif command -v podman >/dev/null 2>&1; then RUNTIME=podman
  elif command -v container >/dev/null 2>&1; then RUNTIME=container
  else echo "error: need docker, podman, or Apple container" >&2; exit 1
  fi
fi

# Build the tiny signer image once if missing.
if ! $RUNTIME image inspect "$SIGNER_IMAGE" >/dev/null 2>&1; then
  echo "==> building tiny local signer image ($SIGNER_IMAGE)"
  $RUNTIME build -f "$SELFHOST/Dockerfile.signer" -t "$SIGNER_IMAGE" "$SELFHOST"
fi

# 4. Sign inside an isolated container with read-only keystore mount (never copied to any layer).
SECRETS=$(mktemp -d); chmod 700 "$SECRETS"
DIST=$(mktemp -d)
TOOLS=$(mktemp -d)
cleanup() { rm -rf "$SECRETS" "$DIST" "$TOOLS"; }
trap cleanup EXIT INT TERM
( umask 077
  cp "$SELFHOST/keystore/rexling-release.jks" "$SECRETS/keystore.jks"
  for k in KEY_ALIAS KEYSTORE_PASSWORD KEY_PASSWORD; do
    printf '%s=%s\n' "$k" "$(env_get "$k")"
  done > "$SECRETS/signing.env"
)
cp "$ROOT/rexling-android/scripts/verify_apk.py" "$SELFHOST/scripts/make_index.py" "$TOOLS/"
cp "$UNSIGNED/$APK_NAME" "$DIST/$APK_NAME"
[ -f "$UNSIGNED/symbols/mapping.txt" ] && cp "$UNSIGNED/symbols/mapping.txt" "$DIST/mapping.txt"

RUN_FLAGS=""
[ "$RUNTIME" = container ] && RUN_FLAGS="--rosetta"
echo "==> signing $APK_NAME locally ($RUNTIME)"
$RUNTIME run --rm $RUN_FLAGS \
  --mount type=bind,source="$DIST",target=/work/dist \
  --mount type=bind,source="$SECRETS",target=/run/secrets,readonly \
  --mount type=bind,source="$TOOLS",target=/work/tools,readonly \
  -e APK_NAME="$APK_NAME" \
  -e APP_ID="$APP_ID" \
  -e ABIS="$ABIS" \
  -e COMMIT="$COMMIT" \
  -e COMMIT_DATE="$COMMIT_DATE" \
  -e SIGNING_CERT_SHA256="$SIGNING_CERT_SHA256" \
  "$SIGNER_IMAGE" sh -eu -c '
    env_value() { sed -n "s/^$1=//p" /run/secrets/signing.env | tail -n 1 | sed -e "s/^\"\(.*\)\"$/\1/" -e "s/^'\''\(.*\)'\''$/\1/"; }
    KEYSTORE_PASSWORD=$(env_value KEYSTORE_PASSWORD)
    KEY_PASSWORD=$(env_value KEY_PASSWORD)
    KEY_ALIAS=$(env_value KEY_ALIAS)
    [ -n "$KEY_PASSWORD" ] || KEY_PASSWORD=$KEYSTORE_PASSWORD
    export KEYSTORE_PASSWORD KEY_PASSWORD
    apk="/work/dist/$APK_NAME"
    zipalign -f -P 16 4 "$apk" /tmp/aligned.apk
    apksigner sign --ks /run/secrets/keystore.jks --ks-key-alias "$KEY_ALIAS" \
      --ks-pass env:KEYSTORE_PASSWORD --key-pass env:KEY_PASSWORD \
      --min-sdk-version 28 --alignment-preserved \
      --out /tmp/signed.apk /tmp/aligned.apk
    unset KEYSTORE_PASSWORD KEY_PASSWORD
    mv /tmp/signed.apk "$apk"
    rm -f /tmp/aligned.apk
    cert=$(apksigner verify --print-certs "$apk" | sed -n "s/^Signer #1 certificate SHA-256 digest: //p" | head -n 1)
    expected=$(printf "%s" "$SIGNING_CERT_SHA256" | tr -d ": " | tr "A-F" "a-f")
    [ "$cert" = "$expected" ] || { echo "cert mismatch: $cert != $expected" >&2; exit 1; }
    zipalign -c -P 16 4 "$apk" >/dev/null
    ver_name=$(apkanalyzer manifest version-name "$apk")
    ver_code=$(apkanalyzer manifest version-code "$apk")
    python3 -c "import json,sys; print(json.dumps({\"version_name\":sys.argv[1],\"version_code\":int(sys.argv[2])}))" "$ver_name" "$ver_code" > /tmp/verify.json
    sha=$(sha256sum "$apk" | cut -d" " -f1)
    printf "%s  %s\n" "$sha" "$APK_NAME" > "$apk.sha256"
    python3 /work/tools/make_index.py \
      --out /work/dist --apk-name "$APK_NAME" --sha256 "$sha" \
      --commit "$COMMIT" --commit-date "$COMMIT_DATE" \
      --package "$APP_ID" --signing release --cert-sha256 "$cert" \
      --verify-json /tmp/verify.json --abis "$ABIS" \
      $( [ -f /work/dist/mapping.txt ] && echo --mapping /work/dist/mapping.txt )
  '

# 5. Publish to the local updatehost channel.
if [ -z "$VARIANT" ]; then
  VARIANT=clean
  case "$APK_NAME" in *-modified-*) VARIANT=dirty;; esac
  [ "$PROFILEABLE" = 1 ] && VARIANT=profileable
fi
KEY=$COMMIT; [ "$VARIANT" = clean ] || KEY=$COMMIT-$VARIANT
mkdir -p "$OUT/symbols/$KEY"
if [ -d "$UNSIGNED/symbols" ]; then
  rm -rf "$OUT/symbols/$KEY"
  cp -R "$UNSIGNED/symbols" "$OUT/symbols/$KEY"
fi

NOTES="$OUT/release-notes.md"
python3 -c 'import re,sys
t=open(sys.argv[1],encoding="utf-8").read()
m=re.search(r"^## .*?(?=^## |\Z)",t,re.M|re.S)
sys.stdout.write(m.group(0).strip()+"\n" if m else "")' "$ROOT/CHANGELOG.md" > "$NOTES" 2>/dev/null || : > "$NOTES"

python3 "$ROOT/updatehost/publish.py" init --state "$STATE" --package "$APP_ID" --cert-sha256 "$SIGNING_CERT_SHA256" --title Rexling >/dev/null
CURRENT_FLAG=""; [ "$MAKE_CURRENT" = 1 ] && CURRENT_FLAG="--make-current"
python3 "$ROOT/updatehost/publish.py" release \
  --state "$STATE" --apk "$DIST/$APK_NAME" --release-json "$DIST/latest.json" \
  --variant "$VARIANT" $CURRENT_FLAG \
  $( [ -s "$NOTES" ] && printf -- '--notes %s' "$NOTES" ) \
  --symbols "$OUT/symbols/$KEY"
chmod -R a+rX "$STATE"

# Optional Secure Enclave attestation of the checksum.
if command -v se-sign >/dev/null 2>&1 && [ -f "$HOME/.config/se-sign/git.pub" ]; then
  mkdir -p "$OUT"
  cp "$DIST/$APK_NAME.sha256" "$OUT/$APK_NAME.sha256"
  se-sign sign --namespace rexling-apk "$OUT/$APK_NAME.sha256" 2>/dev/null || true
fi

SIGN_END=$(date +%s)
echo "==> signed and published $APK_NAME (variant=$VARIANT, key=$KEY) in $((SIGN_END - SIGN_START))s"
cat "$DIST/$APK_NAME.sha256"
