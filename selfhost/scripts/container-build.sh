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
