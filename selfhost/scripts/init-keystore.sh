#!/bin/sh
# Create the persistent Android release keystore and selfhost/.env on the host, once.
#
#   selfhost/keystore/rexling-release.jks       PKCS#12 store, RSA 2048, alias "rexling"   (0600)
#   selfhost/keystore/rexling-release.cert.pem  public certificate                          (0644)
#   selfhost/.env                               passwords + SIGNING_CERT_SHA256 (gitignored, 0600)
#
# Safe to re-run: an existing keystore is never replaced. Uses the host keytool if a JDK is
# installed, otherwise runs keytool in an eclipse-temurin container with the keystore directory
# bind-mounted (passwords go in through a 0600 --env-file, not the command line).
set -eu

SELFHOST=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
KEYSTORE_DIR="$SELFHOST/keystore"
KEYSTORE="$KEYSTORE_DIR/rexling-release.jks"
CERT="$KEYSTORE_DIR/rexling-release.cert.pem"
ENV_FILE="$SELFHOST/.env"
KEY_ALIAS=rexling
KEYTOOL_IMAGE=${KEYTOOL_IMAGE:-eclipse-temurin:25-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89}
DNAME=${KEYSTORE_DNAME:-CN=Rexling self-hosted}
# RSA (deterministic signatures keep the signed APK reproducible). 2048 keeps the PKCS#12 store
# under Apple container 1.5's ~4.4 KB total limit for build secrets; Android's usual size.
KEY_SIZE=${KEY_SIZE:-2048}

umask 077
mkdir -p "$KEYSTORE_DIR"
chmod 700 "$KEYSTORE_DIR"

env_get() { [ -f "$ENV_FILE" ] && sed -n "s/^$1=//p" "$ENV_FILE" | tail -n 1 || true; }
env_set() { # KEY VALUE: replace or append, keeping the rest of .env
  tmp="$ENV_FILE.tmp.$$"
  { [ -f "$ENV_FILE" ] && grep -v "^$1=" "$ENV_FILE" || true; printf '%s=%s\n' "$1" "$2"; } > "$tmp"
  mv "$tmp" "$ENV_FILE"
}

if [ -f "$KEYSTORE" ] && [ -z "$(env_get KEYSTORE_PASSWORD)" ]; then
  echo "error: $KEYSTORE exists but $ENV_FILE has no KEYSTORE_PASSWORD." >&2
  echo "Restore .env from your backup; a new key would stop Android from updating the installed app." >&2
  exit 1
fi

if [ ! -f "$ENV_FILE" ]; then
  cat > "$ENV_FILE" <<'EOF'
# Rexling self-host settings. Contains the release keystore passwords: keep it 0600, out of Git,
# and back it up together with keystore/. Losing either means a reinstall on the phone.

# Where the download page listens. 127.0.0.1 keeps it local; use your host's 100.x.y.z Tailscale
# address to reach it from the phone over the tailnet.
BIND_ADDR=127.0.0.1
HOST_PORT=8080
# Upstream package ID upgrades an existing dev.shulhi.rex install signed with this key.
# dev.shulhi.rex.selfhosted installs side by side instead.
APP_ID=dev.shulhi.rex
EOF
fi

KEYSTORE_PASSWORD=$(env_get KEYSTORE_PASSWORD)
if [ -z "$KEYSTORE_PASSWORD" ]; then
  KEYSTORE_PASSWORD=$(openssl rand -hex 32)
  env_set KEYSTORE_PASSWORD "$KEYSTORE_PASSWORD"
  # PKCS#12 keystores use one password for the store and the key.
  env_set KEY_PASSWORD "$KEYSTORE_PASSWORD"
fi
[ -n "$(env_get KEY_ALIAS)" ] || env_set KEY_ALIAS "$KEY_ALIAS"
KEY_ALIAS=$(env_get KEY_ALIAS)

keytool_run() { # keytool arguments; paths come from ks_path
  if command -v keytool >/dev/null 2>&1 && keytool -help >/dev/null 2>&1; then
    KS_PASS="$KEYSTORE_PASSWORD" keytool "$@"
    return
  fi
  if command -v docker >/dev/null 2>&1; then runtime="docker run --user $(id -u):$(id -g)"
  elif command -v podman >/dev/null 2>&1; then runtime="podman run --userns=keep-id"
  elif command -v container >/dev/null 2>&1; then runtime="container run"
  else echo "error: need a JDK (keytool) or docker/podman/container" >&2; exit 1
  fi
  envdir=$(mktemp -d); printf 'KS_PASS=%s\n' "$KEYSTORE_PASSWORD" > "$envdir/env"
  set +e
  $runtime --rm --env-file "$envdir/env" -v "$KEYSTORE_DIR:/ks" "$KEYTOOL_IMAGE" keytool "$@"
  status=$?
  set -e
  rm -rf "$envdir"
  return $status
}
# Host mode runs keytool on the real path; translate /ks there.
ks_path() { if command -v keytool >/dev/null 2>&1 && keytool -help >/dev/null 2>&1; then echo "$KEYSTORE_DIR/$1"; else echo "/ks/$1"; fi; }

if [ ! -f "$KEYSTORE" ]; then
  echo "Generating $KEYSTORE (RSA $KEY_SIZE, valid ~27 years)…"
  keytool_run -genkeypair -noprompt -storetype PKCS12 \
    -keystore "$(ks_path rexling-release.jks)" -storepass:env KS_PASS \
    -alias "$KEY_ALIAS" -keyalg RSA -keysize "$KEY_SIZE" -sigalg SHA256withRSA \
    -validity 10000 -dname "$DNAME"
fi
chmod 600 "$KEYSTORE"

if [ ! -f "$CERT" ]; then
  keytool_run -exportcert -rfc -keystore "$(ks_path rexling-release.jks)" -storepass:env KS_PASS \
    -alias "$KEY_ALIAS" -file "$(ks_path rexling-release.cert.pem)"
fi
chmod 644 "$CERT"

fingerprint=$(openssl x509 -in "$CERT" -noout -fingerprint -sha256 | sed 's/.*=//' | tr -d ':' | tr 'A-F' 'a-f')
[ "$(env_get SIGNING_CERT_SHA256)" = "$fingerprint" ] || env_set SIGNING_CERT_SHA256 "$fingerprint"
chmod 600 "$ENV_FILE"

echo "Release keystore: $KEYSTORE"
echo "Settings/passwords: $ENV_FILE (0600)"
echo "Signing certificate SHA-256: $fingerprint"
echo "Back up $KEYSTORE_DIR and $ENV_FILE together; every future update must be signed by this key."
