#!/usr/bin/env python3
"""Build the pinned Ghostty + Rust JNI library; no adb/device operations."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import sys
import tarfile

ROOT = Path(__file__).resolve().parents[1]
ANDROID = ROOT.parent / "rexling-android"
# Android ABIs this helper can build. arm64-v8a keeps its historical .build paths.
ABIS = {
    "arm64-v8a": {"rust": "aarch64-linux-android", "zig": "aarch64-linux-android.29", "clang": "aarch64-linux-android29-clang",
                  "goarch": "arm64", "sysroot": "aarch64-linux-android", "suffix": "arm64"},
    "x86_64": {"rust": "x86_64-linux-android", "zig": "x86_64-linux-android.29", "clang": "x86_64-linux-android29-clang",
               "goarch": "amd64", "sysroot": "x86_64-linux-android", "suffix": "x86_64"},
}


def run(command, **kwargs):
    subprocess.run([str(v) for v in command], check=True, **kwargs)


def run_zig(command, attempts=3, **kwargs):
    """Zig 0.17.0 intermittently segfaults (at 0xaaaaaaaaaaaaaaaa, its undefined-memory pattern)
    building libghostty-vt from a cold cache on aarch64 Linux. Its output is deterministic, so a
    build that died from a signal or abort is retried; compile errors (exit 1) are not."""
    # Reproducibility: Zig 0.17 names anonymous symbols (__anon_<n>) by the compiler thread that
    # interned them, so the names, and lld's --build-id hash over the debug info, change with
    # scheduling. Zig sizes its thread pool from sched_getaffinity and `zig build -j` does not
    # reach the compiler, so pin the build to one CPU on Linux (release builds); slower, but
    # deterministic. REXLING_ZIG_PARALLEL=1 opts out for local iteration.
    if hasattr(os, "sched_setaffinity") and os.environ.get("REXLING_ZIG_PARALLEL") != "1":
        cpu = min(os.sched_getaffinity(0))
        kwargs.setdefault("preexec_fn", lambda: os.sched_setaffinity(0, {cpu}))
    for attempt in range(1, attempts + 1):
        result = subprocess.run([str(v) for v in command], **kwargs)
        if result.returncode == 0:
            return
        crashed = result.returncode < 0 or result.returncode in (134, 139)
        if not crashed or attempt == attempts:
            raise subprocess.CalledProcessError(result.returncode, [str(v) for v in command])
        print(f"zig crashed (exit {result.returncode}); retrying ({attempt + 1}/{attempts})", file=sys.stderr, flush=True)


def download(url, expected, path):
    if path.exists() and hashlib.sha256(path.read_bytes()).hexdigest() == expected:
        return
    temporary = path.with_suffix(path.suffix + ".part")
    run(["curl", "-fL", "--retry", "2", url, "-o", temporary])
    if hashlib.sha256(temporary.read_bytes()).hexdigest() != expected:
        raise RuntimeError(f"Checksum mismatch: {url}")
    temporary.replace(path)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host-test", action="store_true")
    args = parser.parse_args()
    manifest = json.loads((ROOT / "native/ghostty-source.json").read_text())
    arch = {"arm64": "aarch64", "aarch64": "aarch64", "x86_64": "x86_64"}[platform.machine()]
    host = {"Darwin": "macos", "Linux": "linux"}[platform.system()]
    cache = ROOT / ".build/cache"
    cache.mkdir(parents=True, exist_ok=True)
    tool = manifest["zig"][f"{arch}-{host}"]
    zig_archive = cache / Path(tool["tarball"]).name
    source_archive = cache / "ghostty-source.tar.gz"
    # Optional cache seed within this repository; no sibling checkout is needed.
    old_cache = ROOT / "target/ghostty-build"
    for destination, old_name in [(zig_archive, zig_archive.name), (source_archive, "ghostty-source.tar.gz")]:
        if not destination.exists() and (old_cache / old_name).exists():
            shutil.copyfile(old_cache / old_name, destination)
    download(tool["tarball"], tool["shasum"], zig_archive)
    download(manifest["source_url"], manifest["source_sha256"], source_archive)
    zig_root = cache / zig_archive.name.removesuffix(".tar.xz")
    source_root = cache / manifest.get("source_dir", "ghostty-" + manifest["revision"])
    for archive, extracted in [(zig_archive, zig_root), (source_archive, source_root)]:
        if not extracted.exists():
            with tarfile.open(archive) as tar:
                # macOS may provide Python 3.9, before tarfile's data filter.
                for member in tar.getmembers():
                    (cache / member.name).resolve().relative_to(cache.resolve())
                    if member.issym() or member.islnk():
                        parent = (cache / member.name).parent if member.issym() else cache
                        (parent / member.linkname).resolve().relative_to(cache.resolve())
                    if not (member.isfile() or member.isdir() or member.issym() or member.islnk()):
                        raise RuntimeError("Unsupported archive member")
                tar.extractall(cache)
    env = os.environ.copy()
    cargo = shutil.which("cargo") or str(Path.home() / ".cargo/bin/cargo")
    rustup = shutil.which("rustup") or str(Path.home() / ".cargo/bin/rustup")
    env["CARGO_TARGET_DIR"] = str(ROOT / ".build/rust")
    # Give Ghostty its versions explicitly so it never derives them from git: the library from the
    # manifest (the official tarball's LIB_VERSION), the app version from the source's build.zig.zon.
    lib_version_file = source_root / "LIB_VERSION"
    if lib_version_file.exists() and lib_version_file.read_text().strip() != manifest["lib_version"]:
        raise RuntimeError(f"{lib_version_file} does not match lib_version {manifest['lib_version']} in ghostty-source.json")
    app_version = re.search(r'^\s*\.version\s*=\s*"([^"]+)"', (source_root / "build.zig.zon").read_text(), re.M).group(1)
    zig_build = [zig_root / "zig", "build", "-Demit-lib-vt", "-Demit-macos-app=false", "-Demit-xcframework=false", "-Doptimize=ReleaseFast",
                 f"-Dversion-string={app_version}", f"-Dlib-version-string={manifest['lib_version']}"]
    # Backstop for the explicit versions above: Ghostty's source is unpacked inside this checkout,
    # and any git lookup would otherwise read Rexling's branch/hash/tags (release tags make
    # Ghostty's build.zig panic). Stop git's search at the cache.
    zig_env = {"GIT_CEILING_DIRECTORIES": str(cache.resolve())}

    if args.host_test:
        prefix = ROOT / ".build/ghostty-host"
        run_zig([*zig_build, "--prefix", prefix], cwd=source_root, env={**env, **zig_env})
        env["GHOSTTY_PREFIX"] = str(prefix)
        run([cargo, "test", "--locked", "--workspace", "--all-features", "--manifest-path", ROOT / "Cargo.toml"], cwd=ROOT, env=env)
        return

    abis = [a.strip() for a in os.environ.get("REXLING_ABIS", "arm64-v8a").split(",") if a.strip()]
    unknown = [a for a in abis if a not in ABIS]
    if not abis or unknown:
        raise RuntimeError(f"REXLING_ABIS must list ABIs from {sorted(ABIS)}; got {abis}")
    sdk = Path(env.get("ANDROID_HOME") or env.get("ANDROID_SDK_ROOT") or Path.home() / "Library/Android/sdk")
    ndk = Path(env["ANDROID_NDK_HOME"]) if env.get("ANDROID_NDK_HOME") else sdk / "ndk" / manifest["android_ndk_version"]
    env["ANDROID_HOME"] = str(sdk)
    env["ANDROID_NDK_HOME"] = str(ndk)
    compiler_root = ndk / "toolchains/llvm/prebuilt" / ("darwin-x86_64" if host == "macos" else "linux-x86_64")
    # Panic locations embed source paths in .rodata. Remap the Cargo home and this checkout so
    # the shipped library does not depend on (or reveal) where it was built.
    cargo_home = Path(env.get("CARGO_HOME") or Path.home() / ".cargo").resolve()
    remap = f"--remap-path-prefix={cargo_home}=/cargo --remap-path-prefix={ROOT.parent.resolve()}=/rexling"
    jni_libs = ANDROID / "app/src/main/jniLibs"
    for stale in set(ABIS) - set(abis):
        shutil.rmtree(jni_libs / stale, ignore_errors=True)

    for abi in abis:
        spec = ABIS[abi]
        target = spec["rust"]
        compiler = compiler_root / "bin" / spec["clang"]
        upper = target.upper().replace("-", "_")
        lower = target.replace("-", "_")
        abi_env = env.copy()
        abi_env[f"CC_{lower}"] = str(compiler)
        abi_env[f"CXX_{lower}"] = str(compiler) + "++"
        abi_env[f"AR_{lower}"] = str(compiler_root / "bin/llvm-ar")
        abi_env[f"CARGO_TARGET_{upper}_LINKER"] = str(compiler)
        # --build-id: an ELF build ID so symbolizers and /symbols/native/<id>/ can match this library.
        abi_env[f"CARGO_TARGET_{upper}_RUSTFLAGS"] = "-C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,--build-id=sha1 " + remap

        network_prefix = ROOT / f".build/network-{spec['suffix']}"
        network_prefix.mkdir(parents=True, exist_ok=True)
        network_env = abi_env.copy()
        network_env.update({"GOOS": "android", "GOARCH": spec["goarch"], "CGO_ENABLED": "1", "CC": str(compiler), "CGO_LDFLAGS": "-Wl,-z,max-page-size=16384"})
        # -w drops DWARF but keeps the symbol table for native symbolization (simpleperf, ndk-stack,
        # Perfetto); the release build strips the copy that goes into the APK.
        run(["go", "build", "-mod=readonly", "-trimpath", "-buildmode=c-shared", "-ldflags=-w", "-o", network_prefix / "librex_network.so", "."],
            cwd=ROOT.parent / "rexling-network", env=network_env)
        abi_env["REXLING_NETWORK_PREFIX"] = str(network_prefix)

        prefix = ROOT / f".build/ghostty-{spec['suffix']}"
        run_zig([*zig_build, f"-Dtarget={spec['zig']}", "--prefix", prefix], cwd=source_root, env={**abi_env, **zig_env})
        abi_env["GHOSTTY_PREFIX"] = str(prefix)

        run([rustup, "target", "add", target], env=abi_env)
        run([cargo, "build", "--locked", "--release", "--target", target, "--manifest-path", ROOT / "Cargo.toml", "-p", "rexling-jni"], cwd=ROOT, env=abi_env)
        destination = jni_libs / abi
        destination.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(ROOT / f".build/rust/{target}/release/librex_android.so", destination / "librex_android.so")
        shutil.copyfile(network_prefix / "librex_network.so", destination / "librex_network.so")
        shutil.copyfile(compiler_root / f"sysroot/usr/lib/{spec['sysroot']}/libc++_shared.so", destination / "libc++_shared.so")
        print(f"Android {abi} JNI libraries built in {destination}")

if __name__ == "__main__":
    main()
