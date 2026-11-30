#!/bin/sh
# Create the CI-only release key for public GitHub releases of this fork, once, and hand it to
# GitHub Actions. Run it yourself on a trusted machine:
#
#   ./selfhost/scripts/init-ci-keystore.sh                   # key lives only in GitHub secrets
#   BACKUP_DIR=/Volumes/vault ./selfhost/scripts/init-ci-keystore.sh   # also keep an offline copy
#
# It is a different key from selfhost/keystore (the Mac's key): CI-signed APKs use their own app
# id (io.imja.rexling) and never update a Mac-signed install. What it sets on $REPO:
#   secret   REXLING_CI_KEYSTORE_B64   PKCS#12 keystore, base64
#   secret   REXLING_CI_SIGNING_ENV    KEY_ALIAS / KEYSTORE_PASSWORD / KEY_PASSWORD lines
#   variable REXLING_CI_CERT_SHA256    public certificate SHA-256, checked after signing
# and writes the public certificate to .github/release-signing-cert.pem (commit it).
#
# GitHub secrets cannot be read back. Without BACKUP_DIR, losing them means a new key, and every
# user must uninstall before the next release installs. Refuses to replace an existing key.
set -eu

REPO=${REPO:-prasincs/rexling}
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
CERT_OUT="$ROOT/.github/release-signing-cert.pem"
KEY_ALIAS=rexling
DNAME=${KEYSTORE_DNAME:-CN=Rexling (prasincs fork) release}
KEYTOOL_IMAGE=${KEYTOOL_IMAGE:-eclipse-temurin:25-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89}

command -v gh >/dev/null || { echo "error: needs the GitHub CLI (gh), signed in with access to $REPO" >&2; exit 1; }
if gh secret list -R "$REPO" | grep -q '^REXLING_CI_KEYSTORE_B64\b'; then
  echo "error: $REPO already has REXLING_CI_KEYSTORE_B64. A new key would break updates for every install." >&2
  echo "Delete the secret on GitHub first if you really mean to rotate the key." >&2
  exit 1
fi

umask 077
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
PASSWORD=$(openssl rand -hex 32)
printf 'KS_PASS=%s\n' "$PASSWORD" > "$WORK/pass.env"

keytool_run() {
  if command -v keytool >/dev/null 2>&1 && keytool -help >/dev/null 2>&1; then
    (cd "$WORK" && KS_PASS="$PASSWORD" keytool "$@"); return
  fi
  if command -v docker >/dev/null 2>&1; then runtime="docker run --user $(id -u):$(id -g)"
  elif command -v podman >/dev/null 2>&1; then runtime="podman run --userns=keep-id"
  elif command -v container >/dev/null 2>&1; then runtime="container run"
  else echo "error: need a JDK (keytool) or docker/podman/container" >&2; exit 1
  fi
  $runtime --rm --env-file "$WORK/pass.env" -v "$WORK:/ks" -w /ks "$KEYTOOL_IMAGE" keytool "$@"
}

echo "Generating a new RSA 4096 release key (valid ~27 years)…"
keytool_run -genkeypair -noprompt -storetype PKCS12 -keystore ci-release.jks -storepass:env KS_PASS \
  -alias "$KEY_ALIAS" -keyalg RSA -keysize 4096 -sigalg SHA256withRSA -validity 10000 -dname "$DNAME"
keytool_run -exportcert -rfc -keystore ci-release.jks -storepass:env KS_PASS -alias "$KEY_ALIAS" -file ci-release.cert.pem
fingerprint=$(openssl x509 -in "$WORK/ci-release.cert.pem" -noout -fingerprint -sha256 | sed 's/.*=//' | tr -d ':' | tr 'A-F' 'a-f')

printf 'KEY_ALIAS=%s\nKEYSTORE_PASSWORD=%s\nKEY_PASSWORD=%s\n' "$KEY_ALIAS" "$PASSWORD" "$PASSWORD" > "$WORK/signing.env"
openssl base64 -A -in "$WORK/ci-release.jks" | gh secret set REXLING_CI_KEYSTORE_B64 -R "$REPO"
gh secret set REXLING_CI_SIGNING_ENV -R "$REPO" < "$WORK/signing.env"
gh variable set REXLING_CI_CERT_SHA256 -R "$REPO" --body "$fingerprint"

mkdir -p "$(dirname "$CERT_OUT")"
cp "$WORK/ci-release.cert.pem" "$CERT_OUT"; chmod 644 "$CERT_OUT"

if [ -n "${BACKUP_DIR:-}" ]; then
  mkdir -p "$BACKUP_DIR"
  cp "$WORK/ci-release.jks" "$WORK/signing.env" "$BACKUP_DIR/"
  echo "Offline copy: $BACKUP_DIR/ci-release.jks and $BACKUP_DIR/signing.env (keep them together, encrypted)"
else
  echo "No offline copy kept (BACKUP_DIR unset): the key now exists only in $REPO's Actions secrets."
fi
echo "Set on $REPO: REXLING_CI_KEYSTORE_B64, REXLING_CI_SIGNING_ENV (secrets), REXLING_CI_CERT_SHA256 (variable)"
echo "Signing certificate SHA-256: $fingerprint"
echo "Commit $CERT_OUT so people can check releases against it."
