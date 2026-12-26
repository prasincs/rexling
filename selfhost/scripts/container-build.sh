#!/bin/sh
# Runs inside the `builder` stage. No signing secrets are available here.
set -eu

cd /src/rexling-android

if [ -z "${SOURCE_DATE_EPOCH:-}" ]; then
  SOURCE_DATE_EPOCH=$(git -C /src log -1 --format=%ct)
fi
export SOURCE_DATE_EPOCH
export REXLING_APPLICATION_ID="$APP_ID"
export REXLING_PROFILEABLE="${PROFILEABLE:-0}"
[ "$REXLING_PROFILEABLE" = 1 ] && echo "==> PROFILEABLE diagnostic build" >&2

METRICS_DIR=/out/unsigned
TIMINGS_TSV=/tmp/rexling-build-timings.tsv
: > "$TIMINGS_TSV"
BUILD_START=$(date +%s)
mkdir -p "$METRICS_DIR"

step() {
  name=$1; shift
  s=$(date +%s)
  echo "==> $name"
  "$@"
  e=$(date +%s)
  printf '%s\t%s\n' "$name" "$((e - s))" >> "$TIMINGS_TSV"
  echo "    (${name}: $((e - s))s)"
}

dirty=$(git -C /src status --porcelain --untracked-files=no)
if [ -n "$dirty" ]; then
  echo "warning: tracked files differ from the commit; the APK name will say -modified:" >&2
  echo "$dirty" >&2
fi

FAST_BUILD="${FAST_BUILD:-0}"
# Lint and unit tests read the app's resources only; jniLibs are rebuilt by Gradle's buildRust.
gradle() {
  extra=""
  [ "$FAST_BUILD" = 1 ] && extra="--parallel --build-cache"
  ./scripts/gradle.sh --no-daemon --console=plain --stacktrace $extra \
    --init-script /src/selfhost/gradle/selfhost.init.gradle -Prexling.abis="$ABIS" "$@"
}

# One Gradle invocation avoids 3x cold JVM/configuration overhead while still running unit tests,
# release lint, release build, and shareRelease in dependency order.
rm -rf dist
if [ "$FAST_BUILD" = 1 ]; then
  echo "==> FAST_BUILD=1: running jni_smoke_test in parallel with gradle_test_lint_and_build"
  JNI_LOG=/tmp/rexling-jni-smoke.log
  step "jni_smoke_test" python3 scripts/test_jni.py >"$JNI_LOG" 2>&1 &
  JNI_PID=$!
  GRADLE_RC=0
  step "gradle_test_lint_and_build" gradle :app:testDebugUnitTest :app:lintRelease :app:assembleRelease :app:shareRelease || GRADLE_RC=$?
  JNI_RC=0
  wait "$JNI_PID" || JNI_RC=$?
  echo "==> jni_smoke_test output"
  cat "$JNI_LOG"
  rm -f "$JNI_LOG"
  [ "$GRADLE_RC" -eq 0 ] || exit "$GRADLE_RC"
  [ "$JNI_RC" -eq 0 ] || exit "$JNI_RC"
else
  step "gradle_test_lint_and_build" gradle :app:testDebugUnitTest :app:lintRelease :app:assembleRelease :app:shareRelease
  step "jni_smoke_test" python3 scripts/test_jni.py
fi

step "verify_apk_unsigned" python3 scripts/verify_apk.py \
  --apk app/build/outputs/apk/release/app-release.apk \
  --require-release --package "$APP_ID" --abis "$ABIS"

set -- dist/Rexling-*-release.apk
[ "$#" -eq 1 ] && [ -f "$1" ] || { echo "expected exactly one shareRelease APK, got: $*" >&2; exit 1; }
echo "built $1"
apk_name=$(basename "$1")

# Keep this build's R8 mapping outside the cache so obfuscated names in traces and crash
# reports can be decoded later (exported by the `symbols` and `unsigned` targets).
mkdir -p /out/symbols
cp app/build/outputs/mapping/release/mapping.txt /out/symbols/mapping.txt
git -C /src rev-parse HEAD > /out/symbols/commit.txt

# Unstripped native libraries (the APK carries stripped copies), in the per-ABI layout of
# native-debug-symbols.zip (Play Console, ndk-stack -sym, simpleperf --symfs), plus their ELF
# build IDs so a library can be fetched by the ID a trace records.
collect_symbols() {
  lib=$(find app/build/intermediates/merged_native_libs -path '*release*' -name librex_android.so 2>/dev/null | head -1)
  merged=${lib:+$(dirname "$(dirname "$lib")")}
  readelf=$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf  # a symlink to llvm-readobj
  [ -x "$readelf" ] || readelf=
  echo "native symbols: libraries ${merged:-not found}, readelf ${readelf:-not found}"
  if [ -n "$merged" ] && [ -n "$readelf" ]; then
    mkdir -p /out/symbols/native
    (cd "$merged" && find . -name '*.so' | sort | while read -r so; do
      abi=$(dirname "${so#./}"); lib=$(basename "$so")
      mkdir -p "/out/symbols/native/$abi"; cp "$so" "/out/symbols/native/$abi/$lib"
      id=$("$readelf" -n "$so" | sed -n 's/^ *Build ID: *\([0-9a-f]*\)$/\1/p' | head -1)
      [ -z "$id" ] || printf '%s %s %s\n' "$abi" "$lib" "$id" >> /out/symbols/native/build-ids.txt
    done)
    python3 - <<'PY'
import os, zipfile
root = "/out/symbols/native"
names = sorted(os.path.relpath(os.path.join(d, f), root) for d, _, fs in os.walk(root) for f in fs if f.endswith(".so"))
with zipfile.ZipFile("/out/symbols/native-debug-symbols.zip", "w", zipfile.ZIP_DEFLATED) as z:
    for name in names:  # fixed timestamps: the archive depends only on the libraries
        info = zipfile.ZipInfo(name, (1980, 1, 1, 0, 0, 0)); info.compress_type = zipfile.ZIP_DEFLATED
        info.external_attr = 0o644 << 16
        with open(os.path.join(root, name), "rb") as f:
            z.writestr(info, f.read())
PY
    cat /out/symbols/native/build-ids.txt 2>/dev/null || echo "note: no build IDs found"
  else
    echo "note: unstripped native libraries not found; native symbols not kept" >&2
  fi
}
step "collect_symbols" collect_symbols

# Export pre-release-signed APK, metadata, and timing/cache metrics for remote-build + local-sign.
BUILD_END=$(date +%s)
cp "$1" "$1.sha256" "$METRICS_DIR/"
COMMIT=$(git -C /src rev-parse HEAD)
COMMIT_DATE=$(git -C /src log -1 --format=%cI)
export COMMIT COMMIT_DATE APK_NAME="$apk_name" BUILD_START BUILD_END TIMINGS_TSV METRICS_DIR
python3 - <<'PY'
import json, os, subprocess
from pathlib import Path

def dir_mb(path):
    if not os.path.exists(path):
        return None
    out = subprocess.check_output(["du", "-sm", path], stderr=subprocess.DEVNULL, text=True)
    return int(out.split()[0])

timings = {}
for line in Path(os.environ["TIMINGS_TSV"]).read_text().splitlines():
    k, v = line.split("\t", 1)
    timings[k] = int(v)

apk_path = Path(os.environ["METRICS_DIR"]) / os.environ["APK_NAME"]
meta = {
    "apk": os.environ["APK_NAME"],
    "commit": os.environ["COMMIT"],
    "commit_date": os.environ["COMMIT_DATE"],
    "package": os.environ["APP_ID"],
    "abis": os.environ["ABIS"],
    "profileable": os.environ.get("PROFILEABLE", "0") == "1",
    "source_date_epoch": int(os.environ["SOURCE_DATE_EPOCH"]),
    "apk_bytes": apk_path.stat().st_size,
}
(Path(os.environ["METRICS_DIR"]) / "build-meta.json").write_text(json.dumps(meta, indent=2) + "\n")

caches = {
    "gradle": "/cache/gradle",
    "go": "/cache/go",
    "cargo_registry": "/opt/cargo/registry",
    "cargo_git": "/opt/cargo/git",
    "zig": "/root/.cache/zig",
    "core_build": "/src/rexling-core/.build",
    "android_dotgradle": "/src/rexling-android/.gradle",
    "android_kotlin": "/src/rexling-android/.kotlin",
    "android_app_build": "/src/rexling-android/app/build",
}
metrics = {
    "commit": os.environ["COMMIT"],
    "total_seconds": int(os.environ["BUILD_END"]) - int(os.environ["BUILD_START"]),
    "steps_seconds": timings,
    "cache_mb": {k: dir_mb(v) for k, v in caches.items()},
}
(Path(os.environ["METRICS_DIR"]) / "build-metrics.json").write_text(json.dumps(metrics, indent=2) + "\n")
print("==> build-metrics.json")
print(json.dumps(metrics, indent=2))
PY
rm -f "$TIMINGS_TSV"
