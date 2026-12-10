#!/usr/bin/env python3
"""Symbolize and deobfuscate a Perfetto trace with the symbols an updatehost channel serves.

  symbolize.py --trace T.perfetto-trace (--server URL | --state DIR) [--commit SHA] [--out FILE]
               [--traceconv PATH] [--publish-state DIR]

Finds the release the trace was recorded on (from --commit, or from the installed APK's SHA-256 that
capture.sh wrote to T.perfetto-trace.json, matched against releases.json), fetches that release's
R8 mapping and unstripped native libraries by ELF build ID, and appends Perfetto's symbol and
deobfuscation packets to the trace. The result opens in ui.perfetto.dev with native frames named
and Java/Kotlin frames de-obfuscated.

--publish-state also files the result under traces/<key>/ of that channel (publish.py trace).

Needs Perfetto's `traceconv` (--traceconv, $TRACECONV, or on PATH). Fetched symbols are cached in
~/.cache/updatehost/symbols/; downloads are size-capped and file names are validated.
"""
import argparse
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import urllib.parse
import urllib.request
from pathlib import Path

HEX40 = re.compile(r"^[0-9a-f]{40}$")
KEY = re.compile(r"^[0-9a-f]{40}(-(dirty|profileable|preview))?$")
HEX64 = re.compile(r"^[0-9a-f]{64}$")
BUILD_ID = re.compile(r"^[0-9a-f]{16,64}$")
SAFE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._+-]{0,200}$")
MAX_BYTES = 512 << 20
CACHE = Path(os.environ.get("XDG_CACHE_HOME", Path.home() / ".cache")) / "updatehost" / "symbols"


def die(msg):
    print(f"symbolize.py: {msg}", file=sys.stderr)
    sys.exit(1)


class Source:
    """Read files from a channel, either a local state dir or a server URL."""

    def __init__(self, server=None, state=None):
        self.server = server.rstrip("/") + "/" if server else None
        self.state = Path(state) if state else None

    def get(self, rel, dst=None, check=None):
        if self.state:
            p = self.state / rel
            if not p.is_file():
                return None
            if dst is None:
                return p.read_bytes()
            if check:
                check(p)
            return p
        url = urllib.parse.urljoin(self.server, rel)
        tmp = None
        try:
            with urllib.request.urlopen(url, timeout=60) as r:
                if dst is None:
                    data = r.read(MAX_BYTES + 1)
                    if len(data) > MAX_BYTES:
                        die(f"{rel} is larger than {MAX_BYTES} bytes")
                    return data
                dst.parent.mkdir(parents=True, exist_ok=True)
                fd, tmp = tempfile.mkstemp(dir=dst.parent, prefix=".part-")
                n = 0
                with os.fdopen(fd, "wb") as f:
                    while chunk := r.read(1 << 20):
                        n += len(chunk)
                        if n > MAX_BYTES:
                            die(f"{rel} is larger than {MAX_BYTES} bytes")
                        f.write(chunk)
                if check:
                    check(Path(tmp))
                os.replace(tmp, dst)
                tmp = None
                return dst
        except urllib.error.HTTPError as e:
            if e.code == 404:
                return None
            die(f"{url}: HTTP {e.code}")
        except (urllib.error.URLError, OSError) as e:
            die(f"{url}: {getattr(e, 'reason', e)}")
        finally:
            if tmp:
                os.unlink(tmp)


def find_commit(src, trace, commit):
    if commit:
        if not KEY.match(commit):
            die("--commit must be a release key: the full 40-hex SHA, optionally -dirty/-profileable/-preview")
        return commit
    side = Path(str(trace) + ".json")
    if not side.exists():
        die(f"no --commit and no {side.name} (written by capture.sh)")
    sha = json.loads(side.read_text()).get("apk_sha256", "")
    if not HEX64.match(sha):
        die(f"{side.name} has no apk_sha256")
    raw = src.get("releases.json")
    if raw is None:
        die("the channel has no releases.json")
    for r in json.loads(raw)["releases"]:
        if r.get("sha256") == sha:
            key = str(r.get("key", r.get("commit", "")))
            if not KEY.match(key):
                die("releases.json names a malformed release key for this APK")
            return key
    die(f"the installed APK ({sha}) is not a release of this channel; pass --commit")


class Unreadable(Exception):
    pass


def elf_build_id(path):
    """The NT_GNU_BUILD_ID of a 64-bit little-endian ELF file, as hex, or None if it has none or
    cannot be read (truncated, 32-bit, not ELF)."""
    try:
        return _elf_build_id(path)
    except (struct.error, ValueError, OSError):
        return None


def _elf_build_id(path):
    with open(path, "rb") as f:
        head = f.read(64)
        if len(head) < 64 or head[:4] != b"\x7fELF" or head[4] != 2 or head[5] != 1:
            return None
        shoff, = struct.unpack_from("<Q", head, 0x28)
        shentsize, shnum = struct.unpack_from("<HH", head, 0x3A)
        if shentsize < 64 or shnum > 4096:
            return None
        f.seek(shoff)
        table = f.read(shentsize * shnum)
        for i in range(shnum):
            sh_type, = struct.unpack_from("<I", table, i * shentsize + 4)
            if sh_type != 7:  # SHT_NOTE
                continue
            off, size = struct.unpack_from("<QQ", table, i * shentsize + 0x18)
            if size > 1 << 16:
                continue
            f.seek(off)
            notes, pos = f.read(size), 0
            while pos + 12 <= len(notes):
                namesz, descsz, ntype = struct.unpack_from("<III", notes, pos)
                name_end = pos + 12 + ((namesz + 3) & ~3)
                desc = notes[name_end:name_end + descsz]
                if ntype == 3 and notes[pos + 12:pos + 12 + namesz].rstrip(b"\0") == b"GNU":
                    return desc.hex()
                pos = name_end + ((descsz + 3) & ~3)
    return None


def fetch_symbols(src, commit, work):
    """Lay out <work>/bin/.build-id/xx/rest.debug (Perfetto's lookup) and return the mapping path."""
    mapping = None
    m = src.get(f"symbols/{commit}/mapping.txt", CACHE / commit / "mapping.txt")
    if m:
        mapping = Path(m)
    listing = src.get(f"symbols/{commit}/build-ids.txt")
    libs = 0
    if listing:
        for line in listing.decode().splitlines():
            parts = line.split()
            if len(parts) != 3:
                continue
            abi, lib, bid = parts
            if not (SAFE.match(abi) and SAFE.match(lib) and BUILD_ID.match(bid)):
                continue
            def matches(p, bid=bid, lib=lib):
                got = elf_build_id(p)
                if got is None:
                    raise Unreadable(f"{abi}/{lib}: no readable 64-bit ELF build ID")
                if got != bid:
                    die(f"{lib}: the served file's ELF build ID is {got}, not {bid}")
            cached = CACHE / "native" / bid / lib
            if cached.is_file() and elf_build_id(cached) != bid:
                cached.unlink()  # a bad earlier download
            try:
                path = cached if cached.is_file() else src.get(f"symbols/native/{bid}/{lib}", cached, matches)
            except Unreadable as e:
                print(f"note: skipped {e}", file=sys.stderr)
                continue
            if not path:
                print(f"note: no symbols for {abi}/{lib} ({bid})", file=sys.stderr)
                continue
            link = work / "bin" / ".build-id" / bid[:2] / f"{bid[2:]}.debug"
            link.parent.mkdir(parents=True, exist_ok=True)
            if not link.exists():
                os.symlink(Path(path).resolve(), link)
            libs += 1
    return mapping, libs


def traceconv_path(arg):
    t = arg or os.environ.get("TRACECONV") or shutil.which("traceconv")
    if not t or not Path(t).exists():
        die("Perfetto's traceconv not found (--traceconv, $TRACECONV or PATH)")
    return t


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--trace", required=True)
    g = p.add_mutually_exclusive_group(required=True)
    g.add_argument("--server", help="channel base URL, e.g. http://127.0.0.1:8088/")
    g.add_argument("--state", help="channel state directory (publish.py --state)")
    p.add_argument("--commit")
    p.add_argument("--out")
    p.add_argument("--traceconv")
    p.add_argument("--package", help="app package for the R8 map (default: from the .json sidecar)")
    p.add_argument("--publish-state", help="also file the result under traces/<commit>/ of this channel")
    a = p.parse_args()

    trace = Path(a.trace)
    src = Source(a.server, a.state)
    commit = find_commit(src, trace, a.commit)
    tc = traceconv_path(a.traceconv)
    side = Path(str(trace) + ".json")
    package = a.package or (json.loads(side.read_text()).get("package") if side.exists() else None)
    out = Path(a.out) if a.out else trace.with_name(trace.name.replace(".perfetto-trace", "") + "-symbolized.perfetto-trace")

    with tempfile.TemporaryDirectory() as tmp:
        work = Path(tmp)
        mapping, libs = fetch_symbols(src, commit, work)
        print(f"release {commit}: {libs} native libraries, R8 map {'yes' if mapping else 'no'}")
        parts = [trace.read_bytes()]
        env = dict(os.environ, PERFETTO_BINARY_PATH=str(work / "bin"))
        if libs:
            r = subprocess.run([tc, "symbolize", str(trace)], env=env, capture_output=True)
            if r.returncode != 0:
                die(f"traceconv symbolize failed: {r.stderr.decode(errors='replace')[-2000:]}")
            parts.append(r.stdout)
        if mapping and package:
            env["PERFETTO_PROGUARD_MAP"] = f"{package}={mapping}"
            r = subprocess.run([tc, "deobfuscate", str(trace)], env=env, capture_output=True)
            if r.returncode != 0:
                die(f"traceconv deobfuscate failed: {r.stderr.decode(errors='replace')[-2000:]}")
            parts.append(r.stdout)
        elif mapping:
            print("note: no package known; skipped deobfuscation (pass --package)", file=sys.stderr)
        out.write_bytes(b"".join(parts))
    print(f"{out} ({out.stat().st_size} bytes); open in https://ui.perfetto.dev")

    if a.publish_state:
        pub = Path(__file__).resolve().parent.parent / "publish.py"
        subprocess.run([sys.executable, str(pub), "trace", "--state", a.publish_state,
                        "--key", commit, "--file", str(out)], check=True)


if __name__ == "__main__":
    main()
