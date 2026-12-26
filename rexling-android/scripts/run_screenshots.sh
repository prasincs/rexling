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
# System UI demo mode: fixed clock and status icons for full-screen captures.
adb shell settings put global sysui_demo_allowed 1
demo() { adb shell am broadcast -a com.android.systemui.demo -e command "$@" >/dev/null; }
demo enter
demo clock -e hhmm 1010
demo battery -e level 100 -e plugged false
demo network -e wifi show -e level 4 -e mobile hide
demo notifications -e visible false
TEST=dev.shulhi.rex.WorkspaceScreenshotTest
# Pass 1: composed scenes on the large display (the quick actions tests skip themselves here).
adb shell am instrument -w -r -e class "$TEST" "$runner" | tr -d '\r' | tee "$OUT/instrument.txt"
# Pass 2: full-screen scenes on a display resized to the Fold cover: 412 x 820 dp at density 200.
adb shell wm size 515x1025
sleep 3
adb shell am instrument -w -r -e class "$TEST#coverQuickActionsLight,$TEST#coverQuickActionsDark" "$runner" \
  | tr -d '\r' | tee -a "$OUT/instrument.txt"
adb shell wm size reset
demo exit
adb pull "/sdcard/Android/data/$target/files/screenshots/." "$OUT/" || true
adb logcat -d -t 2000 > "$OUT/logcat.txt" 2>/dev/null || true
if grep -q 'FAILURES!!!\|INSTRUMENTATION_FAILED\|Process crashed\|INSTRUMENTATION_CODE: 0' "$OUT/instrument.txt"; then
  echo "screenshot test failed; see instrument.txt and logcat.txt" >&2
  exit 1
fi
ls "$OUT"/*.png
