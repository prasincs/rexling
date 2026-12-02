#!/bin/sh
# Pull the latest source, build + verify + sign the APK with BuildKit secrets, restart the download
# server, check what it serves, and print the URL and SHA-256.
#
#   ./selfhost/rebuild.sh                  # fast-forward the current branch from origin, rebuild
#   SYNC_UPSTREAM=1 ./selfhost/rebuild.sh  # also merge shulhi/rexling main (signed merge commit)
#   NO_PULL=1 ./selfhost/rebuild.sh        # build the checkout as it is
#   PROFILEABLE=1 ./selfhost/rebuild.sh    # diagnostic build that adb/Perfetto can CPU-profile
#
# Runtime: Docker/Podman Compose if available, otherwise Apple's `container` CLI (macOS).
# Override with RUNTIME=compose|container.
set -eu

SELFHOST=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
ROOT=$(dirname "$SELFHOST")
ENV_FILE="$SELFHOST/.env"
OUT="$SELFHOST/out"
IMAGE=rexling-selfhost:latest
NAME=rexling-selfhost
BUILDER_CPUS=${BUILDER_CPUS:-12}
BUILDER_MEMORY_GIB=${BUILDER_MEMORY_GIB:-16}

cd "$ROOT"
log() { printf '\n==> %s\n' "$*"; }
env_get() { sed -n "s/^$1=//p" "$ENV_FILE" | tail -n 1; }

# 1. Source
if [ -n "$(git status --porcelain --untracked-files=no)" ] && [ "${ALLOW_DIRTY:-0}" != 1 ]; then
  echo "error: tracked files have local edits (the APK would be named -modified). Commit them or set ALLOW_DIRTY=1." >&2
  exit 1
fi
if [ "${NO_PULL:-0}" != 1 ]; then
  log "pulling $(git rev-parse --abbrev-ref HEAD)"
  git pull --ff-only
  if [ "${SYNC_UPSTREAM:-0}" = 1 ]; then
    log "merging upstream main"
    git fetch upstream main
    git merge --no-edit upstream/main
  fi
fi
log "source $(git rev-parse --short=10 HEAD) $(git log -1 --format=%s)"

# 2. Keystore (idempotent)
"$SELFHOST/scripts/init-keystore.sh"
BIND_ADDR=$(env_get BIND_ADDR); BIND_ADDR=${BIND_ADDR:-127.0.0.1}
HOST_PORT=$(env_get HOST_PORT); HOST_PORT=${HOST_PORT:-8080}
APP_ID=$(env_get APP_ID); APP_ID=${APP_ID:-dev.shulhi.rex}
SIGNING_CERT_SHA256=$(env_get SIGNING_CERT_SHA256)
case "$BIND_ADDR" in 0.0.0.0|::|"[::]") echo "error: refusing BIND_ADDR=$BIND_ADDR (all interfaces)" >&2; exit 1;; esac

RUNTIME=${RUNTIME:-}
if [ -z "$RUNTIME" ]; then
  if docker compose version >/dev/null 2>&1 || podman compose version >/dev/null 2>&1; then RUNTIME=compose
  elif command -v container >/dev/null 2>&1; then RUNTIME=container
  else echo "error: need docker/podman compose or Apple container" >&2; exit 1
  fi
fi

# 3-4. Build and restart
if [ "$RUNTIME" = compose ]; then
  compose="docker compose"; docker compose version >/dev/null 2>&1 || compose="podman compose"
  log "building with $compose (BuildKit)"
  DOCKER_BUILDKIT=1 $compose -f "$SELFHOST/compose.yml" build --pull
  $compose -f "$SELFHOST/compose.yml" up -d --force-recreate rexling
else
  container system status >/dev/null 2>&1 || container system start
  # The default builder VM (2 CPUs / 2 GiB) cannot run Gradle + R8 + Rust under Rosetta.
  status=$(container builder status --format json 2>/dev/null || echo '[]')
  have=$(printf '%s' "$status" | python3 -c 'import json,sys
d=json.load(sys.stdin); c=(d[0]["configuration"]["resources"] if d else {})
print(c.get("cpus",0), c.get("memoryInBytes",0)//1073741824)' 2>/dev/null || echo "0 0")
  set -- $have
  if [ "$1" -lt "$BUILDER_CPUS" ] || [ "$2" -lt "$BUILDER_MEMORY_GIB" ]; then
    log "resizing the builder VM to ${BUILDER_CPUS} CPUs / ${BUILDER_MEMORY_GIB} GiB (was $1 / $2)"
    # `builder stop` can hang on a cancelled job; a forced delete is reliable. This drops the
    # builder's layer and cache-mount store, so it only happens when resources are too small.
    container builder delete --force >/dev/null 2>&1 || true
    container builder start --cpus "$BUILDER_CPUS" --memory "${BUILDER_MEMORY_GIB}G"
  fi
  # `container build` re-creates the builder with its own defaults unless given resources too.
  # Apple container 1.5 drops the build ("Stream unexpectedly closed") when the build secrets
  # total more than ~4.4 KB with a context this size. Send only what signing needs: the keystore
  # and a minimal alias/password file, written to a private temp dir and removed on exit.
  SECRETS=$(mktemp -d); chmod 700 "$SECRETS"
  SNAP=$(mktemp -d); trap 'rm -rf "$SECRETS" "$SNAP"' EXIT INT TERM
  ( umask 077; for k in KEY_ALIAS KEYSTORE_PASSWORD KEY_PASSWORD; do printf '%s=%s\n' "$k" "$(env_get $k)"; done ) > "$SECRETS/signing.env"
  total=$(( $(wc -c < "$SELFHOST/keystore/rexling-release.jks") + $(wc -c < "$SECRETS/signing.env") ))
  if [ "$total" -gt 4300 ]; then
    echo "error: build secrets are $total bytes; Apple container fails above ~4.4 KB." >&2
    echo "Use an RSA-2048 keystore (init-keystore.sh default) or the compose runtime." >&2
    exit 1
  fi
  # Both passes below must see the same source. Build from a fresh clone of HEAD (tracked files only),
  # so edits or commits made during the build can't leak into the second pass. ALLOW_DIRTY=1 builds
  # the working tree as-is, to test local edits, and warns if it changed between the passes.
  if [ "${ALLOW_DIRTY:-0}" = 1 ]; then
    CONTEXT=$ROOT
  else
    git clone -q --no-local --no-checkout "$ROOT" "$SNAP/src"
    git -C "$SNAP/src" checkout -q --detach "$(git rev-parse HEAD)"
    CONTEXT=$SNAP/src
  fi
  tree_state() { git -C "$ROOT" rev-parse HEAD; git -C "$ROOT" diff HEAD | shasum; }
  before=$(tree_state)
  build() {
    container build --progress plain -f "$CONTEXT/selfhost/Dockerfile" \
      --cpus "$BUILDER_CPUS" --memory "${BUILDER_MEMORY_GIB}G" \
      --build-arg APP_ID="$APP_ID" \
      --build-arg PROFILEABLE="${PROFILEABLE:-0}" \
      --build-arg SIGNING_CERT_SHA256="$SIGNING_CERT_SHA256" \
      --build-arg REQUIRE_RELEASE_KEY=1 \
      --secret id=rexling_keystore,src="$SELFHOST/keystore/rexling-release.jks" \
      --secret id=rexling_signing_env,src="$SECRETS/signing.env" \
      "$@" "$CONTEXT"
  }
  log "building (first run downloads the SDK/NDK and toolchains; later runs reuse caches)"
  rm -rf "$OUT/dist"; mkdir -p "$OUT/dist"
  build --target dist --output type=local,dest="$OUT/dist"
  build --target host -t "$IMAGE"
  commit=$(git -C "$CONTEXT" rev-parse HEAD)
  rm -rf "$OUT/symbols/$commit"; mkdir -p "$OUT/symbols/$commit"
  build --target symbols --output type=local,dest="$OUT/symbols/$commit" >/dev/null 2>&1 \
    && echo "R8 mapping: $(find "$OUT/symbols/$commit" -name mapping.txt | head -1)" \
    || echo "note: could not export the R8 mapping" >&2
  # Served copies (read-only bind mount at /symbols), keyed by the full commit SHA: <commit>/mapping.txt and by-id/<pg_map_id>.txt.
  SERVED="$OUT/symbols-served"; mkdir -p "$SERVED/by-id"
  for dir in "$OUT"/symbols/*/; do
    c=$(basename "$dir"); m=$(find "$dir" -name mapping.txt | head -1)
    [ -n "$m" ] && [ ! -f "$SERVED/$c/mapping.txt" ] || continue
    mkdir -p "$SERVED/$c"; cp "$m" "$SERVED/$c/mapping.txt"
    id=$(sed -n '1,32s/^# pg_map_id: *\([0-9a-f]\{64\}\)$/\1/p' "$m" | head -1)
    [ -z "$id" ] || ln -f "$SERVED/$c/mapping.txt" "$SERVED/by-id/$id.txt"
  done
  # Native: <commit>/native-debug-symbols.zip and native/<build-id>/<lib>.so (unstripped).
  for dir in "$OUT"/symbols/*/; do
    c=$(basename "$dir"); z=$(find "$dir" -name native-debug-symbols.zip | head -1)
    [ -n "$z" ] && [ ! -f "$SERVED/$c/native-debug-symbols.zip" ] || continue
    mkdir -p "$SERVED/$c"; cp "$z" "$SERVED/$c/native-debug-symbols.zip"
    ids=$(find "$dir" -path '*/native/build-ids.txt' | head -1); [ -n "$ids" ] || continue
    while read -r abi lib id; do
      case "$id$lib" in *[!0-9A-Za-z._+-]*) continue;; esac
      mkdir -p "$SERVED/native/$id"; cp "$(dirname "$ids")/$abi/$lib" "$SERVED/native/$id/$lib"
    done < "$ids"
  done
  chmod -R a+rX "$SERVED"
  if [ "$CONTEXT" = "$ROOT" ] && [ "$(tree_state)" != "$before" ]; then
    echo "warning: the checkout changed during the build; the served APK may not match $(git rev-parse --short HEAD)" >&2
  fi
  log "restarting $NAME on $BIND_ADDR:$HOST_PORT"
  container stop "$NAME" >/dev/null 2>&1 || true
  container delete "$NAME" >/dev/null 2>&1 || true
  container run -d --name "$NAME" --read-only --tmpfs /tmp --cap-drop ALL --user 101:101 \
    --mount type=bind,source="$OUT/symbols-served",target=/usr/share/nginx/html/symbols,readonly \
    -p "$BIND_ADDR:$HOST_PORT:8080" "$IMAGE" >/dev/null
fi

# 5. Check what is actually served
BASE="http://$BIND_ADDR:$HOST_PORT"
case "$BIND_ADDR" in *:*) BASE="http://[$BIND_ADDR]:$HOST_PORT";; esac
log "checking $BASE"
i=0; until curl -fsS "$BASE/latest.json" -o /dev/null 2>/dev/null; do
  i=$((i+1)); [ $i -lt 30 ] || { echo "error: server did not come up" >&2; exit 1; }; sleep 1
done
mkdir -p "$OUT"
curl -fsS "$BASE/latest.json" -o "$OUT/latest.json"
apk=$(python3 -c 'import json,sys;print(json.load(open(sys.argv[1]))["apk"])' "$OUT/latest.json")
sha=$(python3 -c 'import json,sys;print(json.load(open(sys.argv[1]))["sha256"])' "$OUT/latest.json")
ctype=$(curl -fsSI "$BASE/$apk" | tr -d '\r' | sed -n 's/^[Cc]ontent-[Tt]ype: *//p')
[ "$ctype" = application/vnd.android.package-archive ] || { echo "error: APK served as '$ctype'" >&2; exit 1; }
curl -fsS "$BASE/$apk" -o "$OUT/$apk"
curl -fsS "$BASE/$apk.sha256" -o "$OUT/$apk.sha256"
(cd "$OUT" && shasum -a 256 -c "$apk.sha256" >/dev/null) || { echo "error: served APK does not match its .sha256" >&2; exit 1; }
[ "$(cut -d' ' -f1 "$OUT/$apk.sha256")" = "$sha" ] || { echo "error: latest.json and .sha256 disagree" >&2; exit 1; }

# Optional: attest the checksum with the Secure Enclave key (verify with ssh-keygen -Y verify).
if command -v se-sign >/dev/null 2>&1 && [ -f "$HOME/.config/se-sign/git.pub" ]; then
  if se-sign -Y sign -n rexling-apk -f "$HOME/.config/se-sign/git.pub" "$OUT/$apk.sha256" >/dev/null 2>&1; then
    echo "se-sign attestation: $OUT/$apk.sha256.sig"
  else
    echo "note: se-sign could not sign (Mac locked?); skipped the checksum attestation" >&2
  fi
fi

log "ready"
echo "Download page: $BASE/"
echo "APK:           $BASE/$apk"
echo "SHA-256:       $sha"
echo "Signing cert:  $(python3 -c 'import json,sys;print(json.load(open(sys.argv[1]))["signing_cert_sha256"])' "$OUT/latest.json")"
if [ "$BIND_ADDR" = 127.0.0.1 ]; then
  echo "Phone access:  tailscale serve --bg --https=443 http://127.0.0.1:$HOST_PORT   (then https://<this-host>.<tailnet>.ts.net/)"
fi
