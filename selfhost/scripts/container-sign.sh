#!/bin/sh
# Runs inside the `signer` stage. The release keystore and .env arrive as BuildKit secrets under
# /run/secrets and scratch files go to the /run/signing tmpfs; neither is written to a layer.
set -eu

cd /src/rexling-android
set -- dist/Rexling-*-release.apk
apk=$1
name=$(basename "$apk")
keystore=/run/secrets/rexling_keystore
signing_env=/run/secrets/rexling_signing_env

env_value() { # KEY -> value from the .env secret; no shell evaluation of the file
  sed -n "s/^$1=//p" "$signing_env" | tail -n 1 | sed -e 's/^"\(.*\)"$/\1/' -e "s/^'\(.*\)'\$/\1/"
}

if [ -s "$keystore" ] && [ -s "$signing_env" ]; then
  KEYSTORE_PASSWORD=$(env_value KEYSTORE_PASSWORD)
  KEY_PASSWORD=$(env_value KEY_PASSWORD)
  KEY_ALIAS=$(env_value KEY_ALIAS)
  [ -n "$KEYSTORE_PASSWORD" ] && [ -n "$KEY_ALIAS" ] || { echo "KEYSTORE_PASSWORD/KEY_ALIAS missing from .env" >&2; exit 1; }
  [ -n "$KEY_PASSWORD" ] || KEY_PASSWORD=$KEYSTORE_PASSWORD
  export KEYSTORE_PASSWORD KEY_PASSWORD

  echo "==> re-signing $name with the release keystore"
  zipalign -f -P 16 4 "$apk" /run/signing/aligned.apk
  apksigner sign --ks "$keystore" --ks-key-alias "$KEY_ALIAS" \
    --ks-pass env:KEYSTORE_PASSWORD --key-pass env:KEY_PASSWORD \
    --min-sdk-version 28 --alignment-preserved \
    --out /run/signing/signed.apk /run/signing/aligned.apk
  unset KEYSTORE_PASSWORD KEY_PASSWORD
  cp /run/signing/signed.apk "$apk"
  signing=release
else
  if [ "${REQUIRE_RELEASE_KEY:-0}" = 1 ]; then
    echo "REQUIRE_RELEASE_KEY=1 but no keystore/.env secret was provided" >&2
    exit 1
  fi
  echo "warning: no release keystore secret; keeping the development signing identity" >&2
  signing=development
fi

cert_sha256=$(apksigner verify --print-certs "$apk" \
  | sed -n 's/^Signer #1 certificate SHA-256 digest: //p' | head -n 1)
[ -n "$cert_sha256" ] || { echo "could not read the signing certificate" >&2; exit 1; }
if [ "$signing" = release ]; then
  expected=$(printf '%s' "${SIGNING_CERT_SHA256:-}" | tr -d ': ' | tr 'A-F' 'a-f')
  if [ -n "$expected" ] && [ "$expected" != "$cert_sha256" ]; then
    echo "signed certificate $cert_sha256 does not match SIGNING_CERT_SHA256 $expected" >&2
    exit 1
  fi
fi

echo "==> verify_apk.py on the final APK"
python3 scripts/verify_apk.py --apk "$apk" --require-release --package "$APP_ID" --abis "$ABIS" > /run/signing/verify.json
cat /run/signing/verify.json

# Same format as Gradle's shareRelease task: "<hex>  <name>\n".
sha256=$(sha256sum "$apk" | cut -d' ' -f1)
printf '%s  %s\n' "$sha256" "$name" > "$apk.sha256"

mkdir -p /out/dist
cp "$apk" "$apk.sha256" /out/dist/
python3 /src/selfhost/scripts/make_index.py \
  --out /out/dist --apk-name "$name" --sha256 "$sha256" \
  --commit "$(git -C /src rev-parse HEAD)" \
  --commit-date "$(git -C /src log -1 --format=%cI)" \
  --package "$APP_ID" --signing "$signing" --cert-sha256 "$cert_sha256" \
  --verify-json /run/signing/verify.json --abis "$ABIS" \
  $( [ -f /out/symbols/mapping.txt ] && echo --mapping /out/symbols/mapping.txt )
ls -l /out/dist
