#!/bin/sh
# Record a Perfetto trace of one app over adb and note which build it ran.
#
#   capture.sh -p dev.shulhi.rex [-d 20] [-s SERIAL] [--launch] [-o out.perfetto-trace]
#
#   -p PACKAGE   app to profile (atrace + CPU call stacks for its processes)
#   -d SECONDS   trace length (default 20)
#   -s SERIAL    adb device (default: the only one)
#   --launch     force-stop the app, start tracing, then cold-launch it (startup profile)
#   -o FILE      output (default PACKAGE-<UTC time>.perfetto-trace)
#
# Writes FILE plus FILE.json: package, the installed APK's SHA-256 (symbolize.py finds the release
# and its symbols from it), versionName/versionCode, device model, Android release and whether the
# build allows CPU sampling. No serial numbers, hostnames or addresses.
#
# CPU call stacks need a profileable build (rexling: PROFILEABLE=1 ./selfhost/rebuild.sh); without
# one the trace still has scheduling, frames, atrace slices and logcat.
set -eu
HERE=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
pkg= dur=20 serial= launch=0 out=
while [ $# -gt 0 ]; do
  case "$1" in
    -p) pkg=$2; shift 2;; -d) dur=$2; shift 2;; -s) serial=$2; shift 2;; -o) out=$2; shift 2;;
    --launch) launch=1; shift;;
    -h|--help) sed -n '2,20p' "$0"; exit 0;;
    *) echo "unknown argument: $1" >&2; exit 2;;
  esac
done
[ -n "$pkg" ] || { echo "need -p PACKAGE" >&2; exit 2; }
case "$pkg" in *[!A-Za-z0-9._]*) echo "bad package name" >&2; exit 2;; esac
case "$dur" in ''|*[!0-9]*) echo "bad duration" >&2; exit 2;; esac
dur=$(printf '%s' "$dur" | sed 's/^0*//')   # no octal surprises from leading zeros
# duration_ms: 0 means "no limit" to perfetto; insist on 1..600 seconds.
[ -n "$dur" ] && [ "$dur" -ge 1 ] && [ "$dur" -le 600 ] || { echo "duration must be 1..600 seconds" >&2; exit 2; }
adb() { if [ -n "$serial" ]; then command adb -s "$serial" "$@"; else command adb "$@"; fi; }
out=${out:-$pkg-$(date -u +%Y%m%dT%H%M%SZ).perfetto-trace}

apk=$(adb shell pm path "$pkg" | sed -n 's/^package://p' | grep -m1 'base\.apk$' | tr -d '\r')
[ -n "$apk" ] || { echo "$pkg is not installed" >&2; exit 1; }
apk_sha=$(adb shell sha256sum "$apk" | cut -d' ' -f1 | tr -d '\r')
dump=$(adb shell dumpsys package "$pkg" | tr -d '\r')
vname=$(printf '%s\n' "$dump" | sed -n 's/^ *versionName=//p' | head -1)
vcode=$(printf '%s\n' "$dump" | sed -n 's/^ *versionCode=\([0-9]*\).*/\1/p' | head -1)
flags=$(printf '%s\n' "$dump" | sed -n 's/^ *pkgFlags=//p' | head -1)
profileable=false
printf '%s\n' "$dump" | grep -q 'PROFILEABLE_BY_SHELL\|isProfileableByShell=true' && profileable=true
case "$flags" in *DEBUGGABLE*) profileable=true;; esac
model=$(adb shell getprop ro.product.model | tr -d '\r')
release=$(adb shell getprop ro.build.version.release | tr -d '\r')
[ "$profileable" = true ] || echo "note: $pkg is not profileable; no CPU call stacks will be recorded" >&2

remote=/data/misc/perfetto-traces/updatehost-$$.perfetto-trace
sed -e "s/@PACKAGE@/$pkg/g" -e "s/@DURATION_MS@/$((dur * 1000))/" "$HERE/config.pbtx" > "$out.cfg"
echo "==> tracing $pkg for ${dur}s"
if [ "$launch" = 1 ]; then
  adb shell am force-stop "$pkg"
  adb shell perfetto --background --txt -c - -o "$remote" < "$out.cfg" >/dev/null
  sleep 2
  adb shell monkey -p "$pkg" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
  sleep $((dur + 3))
else
  adb shell perfetto --txt -c - -o "$remote" < "$out.cfg"
fi
adb pull "$remote" "$out" >/dev/null
adb shell rm -f "$remote"
rm -f "$out.cfg"
python3 - "$out.json" "$pkg" "$apk_sha" "$vname" "$vcode" "$model" "$release" "$profileable" "$dur" "$launch" <<'PY'
import json, sys, datetime
o, pkg, sha, vn, vc, model, rel, prof, dur, launch = sys.argv[1:]
json.dump({"package": pkg, "apk_sha256": sha, "version_name": vn, "version_code": int(vc or 0),
           "device_model": model, "android_release": rel, "profileable": prof == "true",
           "duration_s": int(dur), "cold_launch": launch == "1",
           "captured_at": datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z")},
          open(o, "w"), indent=2)
PY
echo "$out ($(wc -c < "$out" | tr -d ' ') bytes); next: symbolize.py --trace $out --server URL"
