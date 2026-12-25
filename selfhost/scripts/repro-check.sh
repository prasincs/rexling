#!/bin/sh
# Bottom-up reproducibility check (runs in the `repro` stage, no secrets, no cache mounts).
#
# Two clean builds of the same commit at the same path, each with its own fresh HOME, Gradle, Cargo,
# Go and Zig caches (so dependencies are downloaded twice). Round 2 varies timezone, umask, locale
# and parallelism. Every build target is collected per level, from inputs to the signed APK:
#
#   L0 inputs     toolchain trees, dpkg set, pinned archives, Maven/crate/Go-module downloads
#   L1 leaves     librex_network.so (Go), libghostty-vt prefix (Zig)
#   L2 link       librex_android.so (Rust, links Ghostty)
#   L3 gradle     stripped .so, R8 dex + mapping, linked resources, merged manifest, ART profiles
#   L4 apk        app-release.apk (fixed throwaway debug key) and its per-entry manifest
#   L5 signed     zipalign + apksigner with a fixed throwaway key (same path as the release signer)
#
# repro_compare.py then reports the lowest level that differs and diffs those artifacts first.
set -eu

R=/repro
REPORT=$R/report
mkdir -p "$REPORT"
cd /src
export SOURCE_DATE_EPOCH=$(git log -1 --format=%ct)
export REXLING_APPLICATION_ID="$APP_ID"
NDK_BIN=$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin

# Fixed throwaway keys shared by both rounds; the release key is never used here.
keytool -genkeypair -noprompt -keystore "$R/debug.keystore" -storetype PKCS12 \
  -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 \
  -validity 10000 -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
keytool -genkeypair -noprompt -keystore "$R/test-release.p12" -storetype PKCS12 \
  -storepass reprotest -alias rexling -keyalg RSA -keysize 4096 -sigalg SHA256withRSA \
  -validity 10000 -dname "CN=Rexling repro test" >/dev/null 2>&1

tree_hash() { (cd "$1" && find . -type f -print0 | LC_ALL=C sort -z | xargs -0 sha256sum) | sha256sum | cut -c1-64; }
hash_files() { # ROOT [find args...] -> "sha  relative/path" sorted
  root=$1; shift
  [ -d "$root" ] || return 0
  (cd "$root" && find . -type f "$@" -print0 | LC_ALL=C sort -z | xargs -0 -r sha256sum)
}

clean_tree() {
  rm -rf rexling-core/.build rexling-core/target \
    rexling-android/.gradle rexling-android/.kotlin rexling-android/.build rexling-android/build \
    rexling-android/app/build rexling-android/benchmark/build rexling-android/dist \
    rexling-android/app/src/main/jniLibs
}

collect() { # ROUND_DIR
  a=$1/art
  put() { # LEVEL SRC NAME
    [ -f "$2" ] || return 0
    mkdir -p "$a/$1"; cp "$2" "$a/$1/$3"
  }
  # L0 inputs
  {
    echo "# toolchain trees"
    for d in /opt/jdk /opt/android-sdk/cmdline-tools/latest "/opt/android-sdk/platforms/android-37" \
             "$BUILD_TOOLS" "$ANDROID_NDK_HOME" /opt/rustup/toolchains /usr/local/go; do
      printf '%s  %s\n' "$(tree_hash "$d")" "$d"
    done
    grep -h '^Pkg.Revision' /opt/android-sdk/platforms/android-37/source.properties "$BUILD_TOOLS/source.properties" "$ANDROID_NDK_HOME/source.properties" | sed 's/^/# /'
    echo "# pinned archives"; hash_files rexling-core/.build/cache -maxdepth 1 -name '*.tar*'
    echo "# maven"; hash_files "$GRADLE_USER_HOME/caches/modules-2/files-2.1" \( -name '*.jar' -o -name '*.aar' -o -name '*.pom' -o -name '*.module' \)
    echo "# crates"; hash_files "$CARGO_HOME/registry/cache" -name '*.crate'
    echo "# go modules"; hash_files "$GOMODCACHE/cache/download" \( -name '*.zip' -o -name '*.mod' \)
  } > "$1/L0-inputs.txt"
  dpkg-query -W -f '${Package}=${Version}\n' | LC_ALL=C sort > "$1/L0-dpkg.txt"
  # L1 leaves
  for pair in arm64:aarch64-linux-android x86_64:x86_64-linux-android; do
    sfx=${pair%%:*}; triple=${pair#*:}
    put L1-go "rexling-core/.build/network-$sfx/librex_network.so" "${sfx}_librex_network.so"
    put L1-go "rexling-core/.build/network-$sfx/librex_network.h" "${sfx}_librex_network.h"
    if [ -d "rexling-core/.build/ghostty-$sfx" ]; then
      (cd "rexling-core/.build/ghostty-$sfx" && find . -type f) | while read -r f; do
        put L1-ghostty "rexling-core/.build/ghostty-$sfx/$f" "${sfx}_$(echo "${f#./}" | tr / _)"
      done
    fi
    put L2-rust "rexling-core/.build/rust/$triple/release/librex_android.so" "${sfx}_librex_android.so"
  done
  # Debug-stripped copies separate debug-info-only differences (e.g. cache paths) from code/data.
  for lvl in L1-go L1-ghostty L2-rust; do
    [ -d "$a/$lvl" ] || continue
    for f in "$a/$lvl"/*.so* "$a/$lvl"/*.a; do
      [ -f "$f" ] || continue
      mkdir -p "$a/$lvl-nodebug"
      "$NDK_BIN/llvm-strip" --strip-debug -o "$a/$lvl-nodebug/$(basename "$f")" "$f" 2>/dev/null || true
    done
  done
  # L3 gradle intermediates
  find rexling-android/app/build/intermediates -type f \( \
      -path '*stripped_native_libs*' -name '*.so' -o \
      -path '*dex*' -name 'classes*.dex' -o \
      -name '*.ap_' -o -name 'resources.arsc' -o \
      -path '*merged_manifest*' -name 'AndroidManifest.xml' -o \
      -name 'baseline.prof' -o -name 'baseline.profm' \) 2>/dev/null | while read -r f; do
    rel=${f#rexling-android/app/build/intermediates/}
    put L3-gradle "$f" "$(echo "$rel" | tr / _)"
  done
  put L3-gradle rexling-android/app/build/outputs/mapping/release/mapping.txt mapping.txt
  # L4 apk + entry manifest (separates content changes from signature changes)
  apk=rexling-android/app/build/outputs/apk/release/app-release.apk
  put L4-apk "$apk" app-release.apk
  [ -f "$apk" ] && python3 - "$apk" > "$1/L4-apk-entries.txt" <<'EOF'
import sys, zipfile, hashlib
with zipfile.ZipFile(sys.argv[1]) as z:
    for i in z.infolist():
        print(hashlib.sha256(z.read(i)).hexdigest(), i.compress_type, i.date_time, i.external_attr, i.filename)
EOF
  # L5 signed exactly like container-sign.sh, with the throwaway key
  if [ -f "$apk" ]; then
    zipalign -f -P 16 4 "$apk" "$1/aligned.apk"
    apksigner sign --ks "$R/test-release.p12" --ks-key-alias rexling --ks-pass pass:reprotest \
      --min-sdk-version 28 --alignment-preserved --out "$1/signed.apk" "$1/aligned.apk"
    put L5-signed "$1/signed.apk" signed.apk
  fi
}

round() { # N
  n=$1; d=$R/round$n
  # Both rounds build with the same HOME and cache paths, as two real builds would; the caches
  # are wiped between rounds so every dependency is downloaded and every object rebuilt again.
  # (Per-round paths ended up in debug info and so in lld's build ID.)
  w=$R/work
  rm -rf "$w"; mkdir -p "$d" "$w/home/.android"
  cp "$R/debug.keystore" "$w/home/.android/debug.keystore"
  clean_tree
  (
    export HOME=$w/home GRADLE_USER_HOME=$w/gradle
    export GOMODCACHE=$w/go/mod GOCACHE=$w/go/build ZIG_GLOBAL_CACHE_DIR=$w/zig
    # Cargo's registry lives under CARGO_HOME; keep the toolchain proxies on PATH from /opt/cargo.
    export CARGO_HOME=$w/cargo
    if [ "$n" = 1 ]; then
      umask 022; export TZ=UTC LC_ALL=C.UTF-8; workers=""
    else
      umask 002; export TZ=Pacific/Kiritimati LC_ALL=C.UTF-8 CARGO_BUILD_JOBS=3 GOMAXPROCS=3; workers="--max-workers=3"
    fi
    cd rexling-android
    echo "==> round $n: TZ=$TZ umask=$(umask) ${workers:-all workers} ($(date -u +%H:%M:%SZ))"
    ./scripts/gradle.sh --no-daemon --console=plain $workers \
      --init-script /src/selfhost/gradle/selfhost.init.gradle -Prexling.abis="$ABIS" :app:assembleRelease > "$d/build.log" 2>&1 \
      || { echo "round $n build failed; tail:"; tail -n 60 "$d/build.log"; echo failed > "$d/FAILED"; }
    cd ..
    collect "$d"   # partial artifacts still show which levels were reached
  ) || echo "failed" > "$d/FAILED"
  echo "==> round $n done ($(date -u +%H:%M:%SZ))"
}

round 1
round 2

python3 /src/selfhost/scripts/repro_compare.py "$R/round1" "$R/round2" "$REPORT" \
  || echo "comparator failed; raw artifacts are in rounds/" > "$REPORT/summary.md"
# Keep the raw artifacts and manifests so the comparison can be re-run on the host.
for n in 1 2; do
  mkdir -p "$REPORT/rounds/round$n"
  cp -R "$R/round$n/art" "$R/round$n"/L*.txt "$REPORT/rounds/round$n/" 2>/dev/null || true
done
cp "$R/round1/L0-inputs.txt" "$REPORT/inputs-round1.txt" 2>/dev/null || true
cp "$R/round1/L0-dpkg.txt" "$REPORT/dpkg.txt" 2>/dev/null || true
echo "host $(uname -m), NDK tools $(file -b "$NDK_BIN/clang" 2>/dev/null | cut -d, -f1-2)" > "$REPORT/host.txt"
for n in 1 2; do [ -f "$R/round$n/build.log" ] && tail -n 200 "$R/round$n/build.log" > "$REPORT/build-round$n.tail.log"; done
cat "$REPORT/summary.md"
