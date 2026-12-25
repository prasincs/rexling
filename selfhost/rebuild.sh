#!/bin/sh
# Pull the latest source, build + verify + sign the APK with BuildKit secrets, restart the download
# server, check what it serves, and print the URL and SHA-256.
#
#   ./selfhost/rebuild.sh                  # fast-forward the current branch from origin, rebuild
#   SYNC_UPSTREAM=1 ./selfhost/rebuild.sh  # also merge shulhi/rexling main (signed merge commit)
#   NO_PULL=1 ./selfhost/rebuild.sh        # build the checkout as it is
#   PROFILEABLE=1 ./selfhost/rebuild.sh    # diagnostic build that adb/Perfetto can CPU-profile, published
#                                          # at releases/<commit>-profileable/ (MAKE_CURRENT=1: also latest)
#   PREVIEW=1 ./selfhost/rebuild.sh        # build of a branch awaiting approval: releases/<commit>-preview/,
#                                          # not the current download until rebuilt without PREVIEW
#
# Runtime: Docker/Podman Compose if available, otherwise Apple's `container` CLI (macOS).
# Override with RUNTIME=compose|container.
set -eu

SELFHOST=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
ROOT=$(dirname "$SELFHOST")
ENV_FILE="$SELFHOST/.env"
OUT="$SELFHOST/out"
IMAGE=updatehost:latest
STATE="$OUT/channel"   # the updatehost tree the server mounts read-only (updatehost/publish.py)
NAME=rexling-selfhost
BUILDER_CPUS=${BUILDER_CPUS:-12}
BUILDER_MEMORY_GIB=${BUILDER_MEMORY_GIB:-16}
BUILDER_CACHE_MIB=${BUILDER_CACHE_MIB:-20000}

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
# A literal, non-wildcard IP only ("0", "::0", hostnames that resolve to 0.0.0.0 are refused).
python3 -c 'import ipaddress,sys
a=ipaddress.ip_address(sys.argv[1].strip("[]"))
sys.exit(1 if a.is_unspecified else 0)' "$BIND_ADDR" 2>/dev/null \
  || { echo "error: BIND_ADDR=$BIND_ADDR must be a loopback or single-interface IP address, not a wildcard or hostname" >&2; exit 1; }
[ -n "$SIGNING_CERT_SHA256" ] || { echo "error: SIGNING_CERT_SHA256 missing from $ENV_FILE (init-keystore.sh writes it); the channel pin must come from it" >&2; exit 1; }

RUNTIME=${RUNTIME:-}
if [ -z "$RUNTIME" ]; then
  if docker compose version >/dev/null 2>&1 || podman compose version >/dev/null 2>&1; then RUNTIME=compose
  elif command -v container >/dev/null 2>&1; then RUNTIME=container
  else echo "error: need docker/podman compose or Apple container" >&2; exit 1
  fi
fi

# Publish the build into the updatehost channel ($STATE): pins the release certificate on first use,
# adds symbols of every build in out/symbols/, then the new release (refused unless its signing
# certificate matches the pin).
publish_channel() {
  pub() { python3 "$ROOT/updatehost/publish.py" "$@"; }
  # Apple container exports into out.tar/<platform>/; Docker writes the files directly.
  dist=$(dirname "$(find "$OUT/dist" -name latest.json | head -1)")
  pub init --state "$STATE" --package "$APP_ID" --cert-sha256 "$SIGNING_CERT_SHA256" --title Rexling >/dev/null
  apk=$(cd "$dist" && ls *.apk | head -1)
  # Builds of uncommitted edits (APK named -modified) and profileable builds get their own release
  # key (<commit>-dirty / -profileable): they never overwrite the clean release of that commit, may
  # be rebuilt, and are served no-cache.
  # ALLOW_DIRTY=1 builds the working tree, untracked files included, so it is always "dirty".
  variant=clean
  case "$apk" in *-modified-*) variant=dirty;; esac
  [ "${ALLOW_DIRTY:-0}" = 1 ] && variant=dirty
  [ "${PREVIEW:-0}" = 1 ] && variant=preview
  [ "${PROFILEABLE:-0}" = 1 ] && variant=profileable
  # Variants stay at their own URL; MAKE_CURRENT=1 also makes one the download for every device.
  current=; [ "${MAKE_CURRENT:-0}" = 1 ] && current=--make-current
  key=$commit; [ "$variant" = clean ] || key=$commit-$variant
  if [ "$key" != "$commit" ] && [ -d "$OUT/symbols/$commit" ]; then
    rm -rf "$OUT/symbols/$key"; mv "$OUT/symbols/$commit" "$OUT/symbols/$key"
  fi
  for dir in "$OUT"/symbols/*/; do
    c=$(basename "$dir")
    printf '%s' "$c" | grep -Eq '^[0-9a-f]{40}(-(dirty|profileable|preview))?$' || continue
    pub symbols --state "$STATE" --key "$c" --symbols "$dir" >/dev/null
  done
  # Release notes: the newest section of CHANGELOG.md (from its first "## " heading to the next).
  notes="$OUT/release-notes.md"
  python3 -c 'import re,sys
t=open(sys.argv[1],encoding="utf-8").read() if len(sys.argv)>1 else ""
m=re.search(r"^## .*?(?=^## |\Z)",t,re.M|re.S)
sys.stdout.write(m.group(0).strip()+"\n" if m else "")' "${CONTEXT:-$ROOT}/CHANGELOG.md" > "$notes" 2>/dev/null || : > "$notes"
  pub release --state "$STATE" --apk "$dist/$apk" --release-json "$dist/latest.json" --variant "$variant" $current \
    $( [ -s "$notes" ] && printf -- '--notes %s' "$notes" ) \
    --symbols "$OUT/symbols/$key"
  chmod -R a+rX "$STATE"
}

# updatehost is standard library only; tailnet HTTPS comes from the host's `tailscale serve`.
! grep -q '^require' "$ROOT/updatehost/go.mod" || { echo "error: updatehost/go.mod has requirements; it must stay standard library only" >&2; exit 1; }

# 3-4. Build and restart
if [ "$RUNTIME" = compose ]; then
  compose="docker compose"; docker compose version >/dev/null 2>&1 || compose="podman compose"
  docker=docker; docker version >/dev/null 2>&1 || docker=podman
  log "building with $docker (BuildKit)"
  build() {
    DOCKER_BUILDKIT=1 $docker build --pull -f "$ROOT/selfhost/Dockerfile" \
      --build-arg APP_ID="$APP_ID" --build-arg PROFILEABLE="${PROFILEABLE:-0}" \
      --build-arg SIGNING_CERT_SHA256="$SIGNING_CERT_SHA256" --build-arg REQUIRE_RELEASE_KEY=1 \
      --secret id=rexling_keystore,src="$SELFHOST/keystore/rexling-release.jks" \
      --secret id=rexling_signing_env,src="$ENV_FILE" "$@" "$ROOT"
  }
  rm -rf "$OUT/dist"; mkdir -p "$OUT/dist"
  build --target dist --output type=local,dest="$OUT/dist"
  commit=$(git rev-parse HEAD)
  rm -rf "$OUT/symbols/$commit"; mkdir -p "$OUT/symbols/$commit"
  build --target symbols --output type=local,dest="$OUT/symbols/$commit" >/dev/null 2>&1 \
    || echo "note: could not export the symbols" >&2
  publish_channel
  $docker build -f "$ROOT/updatehost/Containerfile" --target image -t "$IMAGE" "$ROOT/updatehost"
  rm -rf "$OUT/bin"; mkdir -p "$OUT/bin"
  $docker build -f "$ROOT/updatehost/Containerfile" --target bin --output type=local,dest="$OUT/bin" "$ROOT/updatehost" >/dev/null
  $compose -f "$SELFHOST/compose.yml" up -d --force-recreate updates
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
  SNAP=$(mktemp -d)
  prune_builder() {
    [ "${BUILDER_CACHE_MIB:-20000}" -gt 0 ] 2>/dev/null || return 0
    container exec buildkit buildctl prune --keep-storage "$BUILDER_CACHE_MIB" >/dev/null 2>&1 || true
  }
  cleanup() {
    trap - EXIT INT TERM
    rm -rf "$SECRETS" "$SNAP"
    prune_builder
  }
  trap cleanup EXIT
  trap 'cleanup; exit 130' INT
  trap 'cleanup; exit 143' TERM
  ( umask 077; for k in KEY_ALIAS KEYSTORE_PASSWORD KEY_PASSWORD; do printf '%s=%s\n' "$k" "$(env_get $k)"; done ) > "$SECRETS/signing.env"
  # Apple container 1.5 sends the Dockerfile and the secrets in one request and drops the build
  # ("Stream unexpectedly closed") above roughly 14 KB together (11.2 KB + 2.8 KB worked, 12.8 KB +
  # 2.8 KB did not).
  secrets=$(( $(wc -c < "$SELFHOST/keystore/rexling-release.jks") + $(wc -c < "$SECRETS/signing.env") ))
  total=$(( secrets + $(wc -c < "$SELFHOST/Dockerfile") ))
  if [ "$total" -gt 14000 ]; then
    echo "error: Dockerfile + build secrets are $total bytes; Apple container fails above ~14 KB." >&2
    echo "Keep selfhost/Dockerfile small, use an RSA-2048 keystore (init-keystore.sh), or the compose runtime." >&2
    exit 1
  fi
  # Both passes below must see the same source. Build from a fresh clone of HEAD (tracked files only),
  # so edits or commits made during the build can't leak into the second pass. ALLOW_DIRTY=1 builds
  # the working tree as-is, to test local edits, and warns if it changed between the passes.
  if [ "${ALLOW_DIRTY:-0}" = 1 ]; then
    CONTEXT=$ROOT
  else
    # Depth 1: nothing in the build reads older history, and Apple container 1.5 drops builds whose
    # context plus secrets is too large ("Stream unexpectedly closed"); full history is ~20 MB more.
    git init -q "$SNAP/src"
    git -C "$SNAP/src" fetch -q --depth 1 "file://$ROOT" "$(git rev-parse HEAD)"
    git -C "$SNAP/src" checkout -q --detach FETCH_HEAD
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
  commit=$(git -C "$CONTEXT" rev-parse HEAD)
  rm -rf "$OUT/symbols/$commit"; mkdir -p "$OUT/symbols/$commit"
  build --target symbols --output type=local,dest="$OUT/symbols/$commit" >/dev/null 2>&1 \
    && echo "R8 mapping: $(find "$OUT/symbols/$commit" -name mapping.txt | head -1)" \
    || echo "note: could not export the symbols" >&2
  publish_channel
  uh() { container build --progress plain --cpus "$BUILDER_CPUS" --memory "${BUILDER_MEMORY_GIB}G" \
           -f "$CONTEXT/updatehost/Containerfile" "$@" "$CONTEXT/updatehost"; }
  uh --target image -t "$IMAGE" >/dev/null
  rm -rf "$OUT/bin"; mkdir -p "$OUT/bin"
  uh --target bin --output type=local,dest="$OUT/bin" >/dev/null
  if [ "$CONTEXT" = "$ROOT" ] && [ "$(tree_state)" != "$before" ]; then
    echo "warning: the checkout changed during the build; the served APK may not match $(git rev-parse --short HEAD)" >&2
  fi
  log "restarting $NAME on $BIND_ADDR:$HOST_PORT"
  container stop "$NAME" >/dev/null 2>&1 || true
  container delete "$NAME" >/dev/null 2>&1 || true
  container run -d --name "$NAME" --read-only --cap-drop ALL --user 65534:65534 \
    --mount type=bind,source="$STATE",target=/srv/updates,readonly \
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
# Same digest CI publishes for releases: equal for any build of this commit with the same app id,
# whatever key signed it (selfhost/scripts/apk_content_digest.py, verify-release.sh).
echo "Content:       $(python3 "$ROOT/selfhost/scripts/apk_content_digest.py" "$OUT/$apk") (no signature; app id $APP_ID)"
echo "Signing cert:  $(python3 -c 'import json,sys;print(json.load(open(sys.argv[1]))["signing_cert_sha256"])' "$OUT/latest.json")"
if [ "$BIND_ADDR" = 127.0.0.1 ]; then
  echo "Phone access:  tailscale serve --bg --https=443 http://127.0.0.1:$HOST_PORT   (then https://<this-host>.<tailnet>.ts.net/)"
fi
