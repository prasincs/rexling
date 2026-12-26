#!/bin/sh
# Install the debug app and its test APK on a running emulator, run WorkspaceScreenshotTest and
# pull the PNGs. usage: run_screenshots.sh APK_DIR OUT_DIR
# Used by .github/workflows/screenshots.yml; works on any x86_64 emulator with `adb root`.
set -eu
APKS=$1; OUT=$2
mkdir -p "$OUT"
adb root >/dev/null 2>&1 || true
adb wait-for-device
# A fixed density makes the capture scale the same on every run (1.25 px per dp).
adb shell wm density 200
adb shell settings put system screen_off_timeout 1800000
adb install -r -t "$APKS/app.apk"
adb install -r -t "$APKS/test.apk"
line=$(adb shell pm list instrumentation | tr -d '\r' | grep -m1 'target=dev\.\|target=io\.' || true)
[ -n "$line" ] || { echo "no instrumentation found" >&2; adb shell pm list instrumentation; exit 1; }
runner=$(echo "$line" | sed -n 's/^instrumentation:\([^ ]*\) (target=.*/\1/p')
target=$(echo "$line" | sed -n 's/.*(target=\([^)]*\)).*/\1/p')
echo "runner=$runner target=$target"
adb shell am instrument -w -r -e class dev.shulhi.rex.WorkspaceScreenshotTest "$runner" | tr -d '\r' | tee "$OUT/instrument.txt"
adb pull "/sdcard/Android/data/$target/files/screenshots/." "$OUT/" || true
adb logcat -d -t 2000 > "$OUT/logcat.txt" 2>/dev/null || true
if grep -q 'FAILURES!!!\|INSTRUMENTATION_FAILED\|Process crashed\|INSTRUMENTATION_CODE: 0' "$OUT/instrument.txt"; then
  echo "screenshot test failed; see instrument.txt and logcat.txt" >&2
  exit 1
fi
ls "$OUT"/*.png
