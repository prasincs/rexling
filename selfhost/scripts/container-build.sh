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

dirty=$(git -C /src status --porcelain --untracked-files=no)
if [ -n "$dirty" ]; then
  echo "warning: tracked files differ from the commit; the APK name will say -modified:" >&2
  echo "$dirty" >&2
fi

# Lint and unit tests read the app's resources only; jniLibs are rebuilt by Gradle's buildRust.
gradle() {
  ./scripts/gradle.sh --no-daemon --console=plain --stacktrace \
    --init-script /src/selfhost/gradle/selfhost.init.gradle -Prexling.abis="$ABIS" "$@"
}

echo "==> unit tests and release lint"
gradle :app:testDebugUnitTest :app:lintRelease

echo "==> JNI smoke test (host Ghostty, Rust workspace tests, real JNI on the JVM)"
python3 scripts/test_jni.py

echo "==> release build"
gradle :app:assembleRelease

echo "==> verify_apk.py on Gradle's release output"
python3 scripts/verify_apk.py --apk app/build/outputs/apk/release/app-release.apk \
  --require-release --package "$APP_ID" --abis "$ABIS"

echo "==> shareRelease"
rm -rf dist
gradle :app:shareRelease

set -- dist/Rexling-*-release.apk
[ "$#" -eq 1 ] && [ -f "$1" ] || { echo "expected exactly one shareRelease APK, got: $*" >&2; exit 1; }
echo "built $1"

# Keep this build's R8 mapping outside the cache so obfuscated names in traces and crash
# reports can be decoded later (exported by the `symbols` target; rebuild.sh serves a copy under /symbols).
mkdir -p /out/symbols
cp app/build/outputs/mapping/release/mapping.txt /out/symbols/mapping.txt
git -C /src rev-parse HEAD > /out/symbols/commit.txt

# Unstripped native libraries (the APK carries stripped copies), in the per-ABI layout of
# native-debug-symbols.zip (Play Console, ndk-stack -sym, simpleperf --symfs), plus their ELF
# build IDs so a library can be fetched by the ID a trace records.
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
