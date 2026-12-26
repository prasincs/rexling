#!/bin/sh
# Install the debug app and its test APK on a running emulator, run WorkspaceScreenshotTest and
# pull the PNGs. usage: run_screenshots.sh APK_DIR OUT_DIR
# Used by .github/workflows/screenshots.yml; works on any emulator (no root needed).
set -eu
APKS=$1; OUT=$2
# macOS has no timeout(1) unless coreutils is installed; run without limits there.
command -v timeout >/dev/null 2>&1 || timeout() { shift; "$@"; }
mkdir -p "$OUT"
# Waits, at most about 3 minutes, until the device is connected and fully booted.
ready() {
  timeout 60 adb wait-for-device || { echo "device not connected" >&2; return 1; }
  for _ in $(seq 1 60); do
    [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && return 0
    sleep 2
  done
  echo "device not ready" >&2; return 1
}
ready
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
# Runs one instrumentation pass; if adb drops mid-run (seen on CI emulators), reconnects and
# retries the pass once.
pass_() {
  for attempt in 1 2; do
    timeout 900 adb shell am instrument -w -r -e class "$1" "$runner" | tr -d '\r' > "$OUT/pass.txt" || true
    cat "$OUT/pass.txt" >> "$OUT/instrument.txt"
    grep -q 'INSTRUMENTATION_CODE' "$OUT/pass.txt" && return 0
    echo "instrumentation cut off (attempt $attempt); reconnecting" | tee -a "$OUT/instrument.txt" >&2
    adb reconnect offline >/dev/null 2>&1 || true
    ready || return 1
  done
  return 1
}
: > "$OUT/instrument.txt"
# Stream the device log to the host as it happens, so it survives the device going away.
adb logcat -v threadtime > "$OUT/logcat-live.txt" 2>&1 &
logcat_pid=$!
# Pass 1: composed scenes on the large display (the quick actions tests skip themselves here).
pass_ "$TEST" || echo "pass 1 failed" >&2
# Pass 2: full-screen scenes on a display resized to the Fold cover: 412 x 820 dp at density 200.
# The launcher re-lays out after the resize and, on a software-rendered emulator, can trip an
# "isn't responding" dialog over the capture: hide error dialogs and give it time to settle.
adb shell settings put global hide_error_dialogs 1 || true
adb shell wm size 515x1025 || true
sleep 15
adb shell input keyevent KEYCODE_HOME || true
sleep 5
pass_ "$TEST#coverQuickActionsLight,$TEST#coverQuickActionsDark" || echo "pass 2 failed" >&2
adb shell wm size reset || true
demo exit || true
timeout 120 adb pull "/sdcard/Android/data/$target/files/screenshots/." "$OUT/" || true
timeout 120 adb logcat -d -t 2000 > "$OUT/logcat.txt" 2>/dev/null || true
rm -f "$OUT/pass.txt"
kill "$logcat_pid" 2>/dev/null || true
cat "$OUT/instrument.txt"
if [ "$(grep -c 'INSTRUMENTATION_CODE: -1' "$OUT/instrument.txt")" -lt 2 ] || \
   grep -q 'FAILURES!!!\|INSTRUMENTATION_FAILED\|Process crashed' "$OUT/instrument.txt"; then
  echo "screenshot test failed; see instrument.txt and logcat.txt" >&2
  exit 1
fi
ls "$OUT"/*.png
