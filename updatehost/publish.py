#!/usr/bin/env python3
"""updatehost publisher: lay out a static, self-hosted Android update channel.

The served tree (STATE) is plain files for any static server (updatehost/server serves exactly these):

  latest.json                         the current release (clients poll this)
  releases.json                       every published release, newest first
  index.html                          download page
  <apk>, <apk>.sha256                 the current APK at the root (stable short links)
  releases/<key>/<apk>[.sha256]       every release
  releases/<key>/release.json
  symbols/<key>/mapping.txt                     R8 mapping
  symbols/by-id/<pg_map_id>.txt                 same file, by the id R8 stores in the APK
  symbols/<key>/native-debug-symbols.zip        unstripped .so per ABI (Play Console layout)
  symbols/<key>/build-ids.txt                   "<abi> <lib> <elf-build-id>" for each library
  symbols/native/<elf-build-id>/<lib>.so        one unstripped library by ELF build ID
  traces/<key>/<name>.perfetto-trace            symbolized profiles of that release

<key> is the full 40-hex commit SHA for a clean build, or <commit>-dirty / -profileable / -preview
for a build of uncommitted edits, a profileable diagnostic build, or a build awaiting approval
(--variant). A clean key is
published once and served as immutable; a variant key may be republished, is served no-cache, and
becomes latest.json only with --make-current.

Publishing is bound to one signing certificate: `release` reads the certificates out of every v2,
v3 and v3.1 signature block in the APK and refuses it unless each names exactly the channel's pin.
(It does not check the signatures: Android does on install and refuses an update signed by any other
key.) Different bytes for a published clean commit need --replace; an older commit than the
current release needs --allow-rollback. Inputs are opened without following symlinks, and runs on
one channel are serialised with a lock on STATE/.lock.

  publish.py init    --state DIR --package PKG --cert-sha256 HEX [--title NAME]
  publish.py release --state DIR --apk FILE --release-json FILE [--symbols DIR]
                     [--variant clean|dirty|profileable] [--replace] [--allow-rollback]
  publish.py symbols --state DIR --key KEY --symbols DIR
  publish.py trace   --state DIR --key KEY --file TRACE [--name NAME]
  publish.py index   --state DIR

Stdlib only; every write goes through a temp file and an atomic rename.
"""
import argparse
import contextlib
import datetime
import fcntl
import hashlib
import html
import json
import os
import re
import stat
import struct
import sys
import tempfile
from pathlib import Path

HEX40 = re.compile(r"^[0-9a-f]{40}$")
KEY = re.compile(r"^[0-9a-f]{40}(-(dirty|profileable|preview))?$")
VARIANTS = ("clean", "dirty", "profileable", "preview")
MAX_NOTES = 32 << 10
HEX64 = re.compile(r"^[0-9a-f]{64}$")
BUILD_ID = re.compile(r"^[0-9a-f]{16,64}$")
SAFE_NAME = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._+-]{0,200}$")
CHANNEL = "channel.json"
SCHEMA = 1


def die(msg):
    print(f"publish.py: {msg}", file=sys.stderr)
    sys.exit(1)


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def fsync_dir(path):
    fd = os.open(path, os.O_RDONLY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


class Refused(Exception):
    """An input that is not a plain regular file reached without symlinks."""


def open_regular(path, root=None):
    """Open a regular file for reading without following symlinks, in the file or (below root) in
    any directory on the way to it. Build output is not trusted: a symlink planted there could
    otherwise publish any file the host user can read."""
    path = Path(path)
    if root is not None:
        root = Path(root)
        try:
            rel = path.relative_to(root)
        except ValueError:
            raise Refused(f"{path} is outside {root}") from None
        cur = root
        for part in rel.parts[:-1]:
            cur = cur / part
            if not stat.S_ISDIR(os.lstat(cur).st_mode):
                raise Refused(f"refusing {path}: {cur} is not a plain directory")
    try:
        fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW)
    except OSError as e:
        raise Refused(f"refusing {path}: {e.strerror} (symlinks are not followed)") from None
    if not stat.S_ISREG(os.fstat(fd).st_mode):
        os.close(fd)
        raise Refused(f"refusing {path}: not a regular file")
    return os.fdopen(fd, "rb")


def _commit_tmp(tmp, path):
    os.chmod(tmp, 0o644)
    os.replace(tmp, path)
    fsync_dir(path.parent)


def atomic_write(path, data):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp = tempfile.mkstemp(dir=path.parent, prefix=".tmp-")
    with os.fdopen(fd, "wb") as f:
        f.write(data if isinstance(data, bytes) else data.encode())
        f.flush()
        os.fsync(f.fileno())
    _commit_tmp(tmp, path)


def stage_copy(src, dst_dir, root=None):
    """Copy src (no symlinks followed) to a temp file in dst_dir; return its path."""
    dst_dir = Path(dst_dir)
    existed = dst_dir.exists()
    dst_dir.mkdir(parents=True, exist_ok=True)
    fd, tmp = tempfile.mkstemp(dir=dst_dir, prefix=".tmp-")
    try:
        with open_regular(src, root) as fin, os.fdopen(fd, "wb") as fout:
            while chunk := fin.read(1 << 20):
                fout.write(chunk)
            fout.flush()
            os.fsync(fout.fileno())
    except BaseException:
        os.unlink(tmp)
        if not existed and not any(dst_dir.iterdir()):
            dst_dir.rmdir()
        raise
    return Path(tmp)


def atomic_copy(src, dst, root=None):
    dst = Path(dst)
    _commit_tmp(stage_copy(src, dst.parent, root), dst)


@contextlib.contextmanager
def channel_lock(state):
    """Serialise publish.py runs on one channel. The lock file is never replaced (locking a file
    that a writer swaps out with os.replace would not exclude anything)."""
    Path(state).mkdir(parents=True, exist_ok=True)
    fd = os.open(Path(state) / ".lock", os.O_RDONLY | os.O_CREAT, 0o600)
    try:
        fcntl.flock(fd, fcntl.LOCK_EX)
        yield
    finally:
        os.close(fd)


def write_json(path, obj):
    atomic_write(path, json.dumps(obj, indent=2, sort_keys=False) + "\n")


# --- APK signing certificate -----------------------------------------------------------------

V2, V3, V31 = 0x7109871A, 0xF05368C0, 0x1B93AD61


def apk_signing_certs(path):
    """{scheme: [SHA-256 of each signer's first certificate]} for every v2/v3/v3.1 block present.

    Raises ValueError for anything malformed. This reads certificates; it does not verify
    signatures (Android does on install, and refuses an update signed by another key)."""
    try:
        return _apk_signing_certs(Path(path).read_bytes())
    except (struct.error, IndexError) as e:
        raise ValueError(f"malformed APK Signing Block ({e})") from None


def _apk_signing_certs(data):
    eocd = data.rfind(b"PK\x05\x06", max(0, len(data) - 65557))
    if eocd < 0:
        raise ValueError("not a zip file")
    cd_offset = struct.unpack_from("<I", data, eocd + 16)[0]
    if data[cd_offset - 16:cd_offset] != b"APK Sig Block 42":
        raise ValueError("no APK Signing Block (v1-only signature?)")
    size = struct.unpack_from("<Q", data, cd_offset - 24)[0]
    start = cd_offset - size - 8
    if start < 0 or struct.unpack_from("<Q", data, start)[0] != size:
        raise ValueError("malformed APK Signing Block")
    pairs, pos, end = {}, start + 8, cd_offset - 24
    while pos < end:
        n, ident = struct.unpack_from("<QI", data, pos)
        if n < 4 or pos + 8 + n > end:
            raise ValueError("malformed APK Signing Block pair")
        if ident in pairs:
            raise ValueError(f"duplicate block {ident:#x}")
        pairs[ident] = data[pos + 12:pos + 8 + n]
        pos += 8 + n

    def seq(buf):
        """A uint32-length-prefixed sequence of uint32-length-prefixed items, bounds-checked."""
        total = struct.unpack_from("<I", buf, 0)[0]
        if 4 + total > len(buf):
            raise ValueError("sequence longer than its buffer")
        out, i, end = [], 4, 4 + total
        while i < end:
            n = struct.unpack_from("<I", buf, i)[0]
            if i + 4 + n > end:
                raise ValueError("item longer than its sequence")
            out.append(buf[i + 4:i + 4 + n])
            i += 4 + n
        return out

    def certs_of(block):
        certs = []
        for signer in seq(block):
            n = struct.unpack_from("<I", signer, 0)[0]
            if 4 + n > len(signer):
                raise ValueError("signed data longer than its signer")
            signed_data = signer[4:4 + n]
            dn = struct.unpack_from("<I", signed_data, 0)[0]
            if 4 + dn > len(signed_data):
                raise ValueError("digests longer than signed data")
            first = seq(signed_data[4 + dn:])
            if not first or not first[0]:
                raise ValueError("signer without certificate")
            certs.append(hashlib.sha256(first[0]).hexdigest())
        if not certs:
            raise ValueError("signature block without signers")
        return certs

    found = {name: certs_of(pairs[ident]) for name, ident in (("v2", V2), ("v3", V3), ("v3.1", V31))
             if ident in pairs}
    if not found:
        raise ValueError("no v2/v3 signature in the APK Signing Block")
    return found


# --- state ----------------------------------------------------------------------------------

def load_channel(state):
    p = Path(state) / CHANNEL
    if not p.exists():
        die(f"{p} missing; run `publish.py init` first")
    ch = json.loads(p.read_text())
    if not HEX64.match(ch.get("cert_sha256", "")):
        die(f"{p}: cert_sha256 must be 64 lowercase hex")
    return ch


def load_releases(state):
    p = Path(state) / "releases.json"
    return json.loads(p.read_text())["releases"] if p.exists() else []


def cmd_init(a):
    state = Path(a.state)
    cert = a.cert_sha256.replace(":", "").lower()
    if not HEX64.match(cert):
        die("--cert-sha256 must be the 64-hex SHA-256 of the signing certificate")
    p = state / CHANNEL
    want = {"schema": SCHEMA, "package": a.package, "cert_sha256": cert, "title": a.title or a.package}
    with channel_lock(state):
        if p.exists():
            old = json.loads(p.read_text())
            if old.get("cert_sha256") != cert or old.get("package") != a.package:
                die(f"{p} already pins {old.get('package')} / {old.get('cert_sha256')}; "
                    "changing the pin is deliberate: edit or delete it by hand")
            if old == want:
                return
        write_json(p, want)
    print(f"channel {a.package} pinned to {cert}")


def add_symbols(state, key, src, replace=False):
    """Copy mapping.txt, native-debug-symbols.zip, build-ids.txt and native/<abi>/<lib> from src.

    Existing files are kept unless replace is set (a republished key). Symlinks in src are never
    followed: such a file is skipped with a warning."""
    state, src = Path(state), Path(src)
    if not KEY.match(key):
        die(f"key must be a full 40-hex commit SHA, optionally -dirty/-profileable/-preview, got {key!r}")
    commit = key  # symbols are stored by release key
    added = []

    def copy(source, dst, label):
        try:
            atomic_copy(source, dst, root=src)
            added.append(label)
        except Refused as e:
            print(f"publish.py: warning: skipped {label}: {e}", file=sys.stderr)

    def first(name):
        return next(iter(sorted(p for p in src.rglob(name) if not p.is_symlink())), None)

    def put(source, dst, label):
        if replace or not dst.exists():
            copy(source, dst, label)

    mapping = first("mapping.txt")
    if mapping:
        dst = state / "symbols" / commit / "mapping.txt"
        put(mapping, dst, "mapping.txt")
    if mapping and dst.exists():
        with open(dst, encoding="utf-8", errors="replace") as f:
            for _, line in zip(range(32), f):
                m = re.match(r"^# pg_map_id: *([0-9a-f]{64})\s*$", line)
                if m:
                    by_id = state / "symbols" / "by-id" / f"{m.group(1)}.txt"
                    if not by_id.exists():
                        by_id.parent.mkdir(parents=True, exist_ok=True)
                        os.link(dst, by_id)
                    break
    zipped = first("native-debug-symbols.zip")
    if zipped:
        put(zipped, state / "symbols" / commit / "native-debug-symbols.zip", "native-debug-symbols.zip")
    ids = first("build-ids.txt")
    if ids:
        put(ids, state / "symbols" / commit / "build-ids.txt", "build-ids.txt")
        try:
            with open_regular(ids, src) as f:
                lines = f.read().decode("utf-8", "replace").splitlines()
        except Refused as e:
            print(f"publish.py: warning: {e}", file=sys.stderr)
            lines = []
        for line in lines:
            parts = line.split()
            if len(parts) != 3:
                continue
            abi, lib, bid = parts
            if not (SAFE_NAME.match(abi) and SAFE_NAME.match(lib) and BUILD_ID.match(bid)):
                continue
            lib_src = ids.parent / abi / lib
            dst = state / "symbols" / "native" / bid / lib
            # Native files are keyed by build ID, so an existing one is already the right file.
            if not dst.exists() and (lib_src.exists() or lib_src.is_symlink()):
                copy(lib_src, dst, f"native/{bid}/{lib}")
    return added


def cmd_symbols(a):
    load_channel(a.state)
    with channel_lock(a.state):
        added = add_symbols(a.state, a.key, a.symbols)
        write_index(a.state)
    print(f"symbols {a.key}: {', '.join(added) if added else 'nothing new'}")


REQUIRED = ("package", "version_code", "version_name", "commit")


def parse_time(value):
    """An aware datetime, or None (unparseable, or no time zone to compare with)."""
    try:
        t = datetime.datetime.fromisoformat(str(value).replace("Z", "+00:00"))
    except ValueError:
        return None
    return t if t.tzinfo is not None else None


def entry_key(r):
    return r.get("key", r["commit"])


def is_current(r):
    """Whether an entry may be the channel's current release: clean builds always, variants only
    when published with --make-current (or as a channel's first release). Old entries have no
    flag and no variant, and count as clean."""
    return r.get("current", r.get("variant", "clean") == "clean")


def pick_head(releases):
    return next((r for r in releases if is_current(r)), releases[0])


def read_markdown(path):
    """A short Markdown file (notes, an eval), at most MAX_NOTES bytes; None if empty."""
    try:
        with open_regular(path) as f:
            raw = f.read(MAX_NOTES + 1)
    except Refused as e:
        die(str(e))
    if len(raw) > MAX_NOTES:
        die(f"{path} is larger than {MAX_NOTES} bytes")
    return raw.decode("utf-8", "replace").strip() or None


def utc_now():
    return datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z")


def save_releases(state, ch, releases):
    write_json(Path(state) / "releases.json", {"schema": SCHEMA, "package": ch["package"],
                                               "signing_cert_sha256": ch["cert_sha256"],
                                               "releases": releases})


def cmd_release(a):
    state = Path(a.state)
    ch = load_channel(state)
    apk = Path(a.apk)
    try:
        with open_regular(a.release_json) as f:
            meta = json.loads(f.read())
    except Refused as e:
        die(str(e))
    for k in REQUIRED:
        if k not in meta:
            die(f"{a.release_json}: missing {k}")
    commit = meta["commit"]
    if not HEX40.match(commit):
        die(f"release commit must be the full 40-hex SHA, got {commit!r}")
    if meta["package"] != ch["package"]:
        die(f"package {meta['package']} is not this channel's {ch['package']}")
    if not SAFE_NAME.match(apk.name) or not apk.name.endswith(".apk"):
        die(f"unsafe APK file name {apk.name!r}")
    key = commit if a.variant == "clean" else f"{commit}-{a.variant}"
    notes = read_markdown(a.notes) if a.notes else None

    with channel_lock(state):
        rel_dir = state / "releases" / key
        existed = rel_dir.exists()
        staged = None
        try:
            # Check the bytes that will be published: copy once, then verify the copy.
            try:
                staged = stage_copy(apk, rel_dir)
            except Refused as e:
                die(str(e))
            try:
                found = apk_signing_certs(staged)
            except ValueError as e:
                die(f"{apk.name}: {e}")
            wrong = {k: v for k, v in found.items() if v != [ch["cert_sha256"]]}
            if wrong:
                die(f"{apk.name}: signature blocks {wrong} are not exactly the pinned "
                    f"{ch['cert_sha256']}; refusing")
            digest = sha256_file(staged)
            if meta.get("sha256") and meta["sha256"] != digest:
                die(f"{apk.name}: SHA-256 {digest} does not match release.json {meta['sha256']}")

            releases = load_releases(state)
            same = next((r for r in releases if entry_key(r) == key), None)
            unchanged = bool(same) and same["sha256"] == digest
            if unchanged and same["apk"] != apk.name:
                die(f"{key} is already published as {same['apk']} with the same bytes; "
                    f"not renaming it to {apk.name}")
            if same and not unchanged and a.variant == "clean" and not a.replace:
                die(f"commit {commit} is already published with a different APK "
                    f"({same['sha256']}); its files are served as immutable. "
                    "Commit the change, or pass --replace for a local-only channel")
            # Variants are compared with the current release only when they would become current.
            others = [r for r in releases if entry_key(r) != key]
            current = a.variant == "clean" or a.make_current or not others
            if others and current and not a.allow_rollback:
                cur = pick_head(others)
                if int(meta["version_code"]) < int(cur["version_code"]):
                    die(f"version_code {meta['version_code']} is older than the current "
                        f"{cur['version_code']}; Android would refuse the downgrade")
                new_t, cur_t = parse_time(meta.get("commit_date")), parse_time(cur.get("commit_date"))
                if new_t is None or cur_t is None:
                    die(f"cannot tell whether {commit} is older than the current release {cur['commit']}: "
                        "commit_date missing or without a time zone; pass --allow-rollback to publish anyway")
                if new_t < cur_t:
                    die(f"commit {commit} ({meta.get('commit_date')}) is older than the current release "
                        f"{cur['commit']} ({cur.get('commit_date')}); pass --allow-rollback to publish it")

            published = datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0)
            info = {
                "schema": SCHEMA,
                "package": meta["package"],
                "version_code": int(meta["version_code"]),
                "version_name": str(meta["version_name"]),
                "commit": commit,
                "key": key,
                "variant": a.variant,
                "commit_date": meta.get("commit_date"),
                "built_at": meta.get("built_at"),
                "published_at": same["published_at"] if unchanged else published.isoformat().replace("+00:00", "Z"),
                "apk": apk.name,
                "url": f"releases/{key}/{apk.name}",
                "sha256": digest,
                "sha256_file": apk.name + ".sha256",
                "bytes": staged.stat().st_size,
                "signing_cert_sha256": ch["cert_sha256"],
                "signing": meta.get("signing", "release"),
                "abis": meta.get("abis", []),
                "min_sdk": meta.get("min_sdk"),
                "current": current,
                "notes": notes,
            }
            # Symbols before the release files: a problem there leaves the old release intact.
            if a.symbols:
                add_symbols(state, key, a.symbols, replace=bool(same) and not unchanged)
            if unchanged:
                os.unlink(staged)
            else:
                for old in rel_dir.iterdir():  # a republished key: drop the old APK name too
                    if old.name.endswith((".apk", ".apk.sha256")) and old.name not in (apk.name, apk.name + ".sha256"):
                        old.unlink()
                _commit_tmp(staged, rel_dir / apk.name)
                atomic_write(rel_dir / (apk.name + ".sha256"), f"{digest}  {apk.name}\n")
                write_json(rel_dir / "release.json", info)
            staged = None
        except BaseException:
            if staged is not None and staged.exists():
                os.unlink(staged)
            if not existed and rel_dir.exists() and not any(rel_dir.iterdir()):
                rel_dir.rmdir()
            raise

        # Newest first. The head (latest.json, root download) is the newest entry allowed to be
        # current, so a dirty/profileable build never becomes the download for every client unless
        # it was published with --make-current (or was the channel's first release).
        releases = [info] + [r for r in releases if entry_key(r) != key]
        head = pick_head(releases)
        # Root copies (stable short links) of the current release: write the pair, then the
        # pointers, then remove any other pair, so the page and latest.json never name a missing file.
        head_dir = state / "releases" / entry_key(head)
        atomic_copy(head_dir / head["apk"], state / head["apk"])
        atomic_copy(head_dir / (head["apk"] + ".sha256"), state / (head["apk"] + ".sha256"))
        save_releases(state, ch, releases)
        write_json(state / "latest.json", head)
        write_index(state)
        cur_apk = head["apk"]
        for old in state.glob("*.apk*"):
            if old.name not in (cur_apk, cur_apk + ".sha256"):
                old.unlink()
    print(f"released {apk.name} ({key}, versionCode {info['version_code']}, sha256 {digest})"
          + ("" if head is info else f"; not current, at {info['url']}"))


def cmd_trace(a):
    state = Path(a.state)
    load_channel(state)
    if not KEY.match(a.key):
        die("key must be a full 40-hex commit SHA, optionally -dirty/-profileable/-preview")
    src = Path(a.file)
    name = a.name or src.name
    if not name.endswith(".perfetto-trace"):
        name += ".perfetto-trace"
    if not SAFE_NAME.match(name):
        die(f"unsafe trace name {name!r}")
    dst = state / "traces" / a.key / name
    with channel_lock(state):
        try:
            atomic_copy(src, dst)
        except Refused as e:
            die(str(e))
        write_index(state)
    print(f"traces/{a.key}/{name}")


REVIEW_STATUS = ("awaiting", "approved", "declined")
RX_ID = re.compile(r"^RX-[0-9]{4}$")


def cmd_review(a):
    """Attach a canary review to a preview release: its RX entry, an eval (Markdown: what was
    measured, suggestions, a recommendation) and the decision status. The decision itself is
    made by a person; this only records it on the page."""
    state = Path(a.state)
    ch = load_channel(state)
    if not (KEY.match(a.key) and a.key.endswith("-preview")):
        die("review applies to preview releases only (<40-hex commit>-preview)")
    if a.rx and not RX_ID.match(a.rx):
        die("--rx must look like RX-0001")
    ev = read_markdown(a.eval) if a.eval else None
    with channel_lock(state):
        releases = load_releases(state)
        r = next((r for r in releases if entry_key(r) == a.key), None)
        if r is None:
            die(f"no release {a.key}")
        if is_current(r):
            die(f"{a.key} is the current release; a review is for a canary")
        rv = dict(r.get("review") or {})
        if a.rx:
            rv["rx"] = a.rx
        if ev is not None:
            rv["eval"] = ev
        rv["status"] = a.status or rv.get("status", "awaiting")
        rv["updated_at"] = utc_now()
        r["review"] = rv
        save_releases(state, ch, releases)
        write_index(state)
    print(f"review {a.key}: {rv.get('rx', '-')} {rv['status']}")


def cmd_index(a):
    load_channel(a.state)
    write_index(a.state)


# --- page -----------------------------------------------------------------------------------

LINK = re.compile(r"\[([^\]\n]{1,200})\]\((https://[A-Za-z0-9.\-]+/[^\s()<>\"']{0,500})\)")


def inline(text):
    """Escape text; turn [label](https://…) into a link (https only, no quotes or brackets)."""
    out, pos = [], 0
    for m in LINK.finditer(text):
        out.append(html.escape(text[pos:m.start()], quote=True))
        out.append(f'<a href="{html.escape(m.group(2), quote=True)}" rel="noreferrer">{html.escape(m.group(1), quote=True)}</a>')
        pos = m.end()
    out.append(html.escape(text[pos:], quote=True))
    return "".join(out)


def render_notes(text):
    """Minimal Markdown: "- " lines become a list, "#" lines headings, [label](https://…) links;
    everything else is escaped. HTML comments are dropped."""
    e = lambda v: html.escape(str(v), quote=True)
    text = re.sub(r"<!--.*?-->", "", text, flags=re.S)
    out, items = [], []

    def flush():
        if items:
            out.append("<ul>" + "".join(f"<li>{inline(i)}</li>" for i in items) + "</ul>")
            items.clear()
    for line in text.splitlines():
        line = line.rstrip()
        if line.startswith(("- ", "* ")):
            items.append(line[2:].strip())
            continue
        flush()
        if line.startswith("#"):
            out.append(f"<h3>{e(line.lstrip('#').strip())}</h3>")
        elif line:
            out.append(f"<p>{inline(line)}</p>")
    flush()
    return "\n".join(out)


def write_index(state):
    state = Path(state)
    ch = json.loads((state / CHANNEL).read_text())
    releases = load_releases(state)
    e = lambda v: html.escape(str(v), quote=True)
    cur = pick_head(releases) if releases else None
    sym = state / "symbols"
    traces = state / "traces"

    def links(commit):
        out = []
        if (sym / commit / "mapping.txt").exists():
            out.append(f'<a href="symbols/{commit}/mapping.txt">mapping</a>')
        if (sym / commit / "native-debug-symbols.zip").exists():
            out.append(f'<a href="symbols/{commit}/native-debug-symbols.zip">native symbols</a>')
        for t in sorted((traces / commit).glob("*.perfetto-trace")) if (traces / commit).exists() else []:
            out.append(f'<a href="traces/{commit}/{e(t.name)}">{e(t.stem)}</a>')
        return " · ".join(out)

    head = jump = ""
    if cur:
        rows = [("Version", f"{cur['version_name']} (build {cur['version_code']})"),
                ("Commit", cur["commit"] + ("" if cur.get("variant", "clean") == "clean" else f" ({cur['variant']} build)")),
                ("Committed", cur.get("commit_date") or ""),
                ("Published", cur["published_at"]),
                ("Target", " + ".join(cur.get("abis") or []) + (f" · API {cur['min_sdk']}+" if cur.get("min_sdk") else "")),
                ("Size", f"{cur['bytes'] / 1048576:.1f} MiB"), ("SHA-256", cur["sha256"])]
        table = "\n".join(f"<tr><th>{e(k)}</th><td>{e(v)}</td></tr>" for k, v in rows)
        head = (f'<a class="dl" href="{e(cur["apk"])}" download>Download APK<small>{e(cur["apk"])}</small></a>\n'
                f'<div class="card"><table>\n{table}\n</table>'
                f'<p class="note">{links(entry_key(cur))}</p></div>\n')
        if cur.get("notes"):
            head += f'<div class="card"><h2>What\'s new</h2>\n{render_notes(cur["notes"])}</div>\n'
    previews = [r for r in releases if r.get("variant") == "preview" and not is_current(r)]
    status = lambda r: (r.get("review") or {}).get("status", "awaiting")
    canary = next((r for r in previews if status(r) == "awaiting"), None)
    if canary:
        rv = canary.get("review") or {}
        title = " · ".join(x for x in ("Canary", rv.get("rx")) if x)
        switch = ""
        if cur and cur is not canary:
            if canary["version_code"] == cur["version_code"]:
                switch = (f"Same package and build number ({cur['version_code']}) as stable: install either APK "
                          "over the other to switch; app data stays.")
            elif canary["version_code"] > cur["version_code"]:
                switch = (f"Build {canary['version_code']} is newer than stable ({cur['version_code']}): going "
                          "back to stable needs an uninstall, which clears app data.")
            else:
                switch = (f"Build {canary['version_code']} is older than stable ({cur['version_code']}): "
                          "Android refuses it over stable without an uninstall.")
        jump = f'<p class="sub"><a href="#canary">{e(title)} awaiting decision ↓</a></p>\n'
        head += (f'<div class="card canary" id="canary"><h2>{e(title)} <span class="badge">awaiting decision</span></h2>\n'
                 f'<a class="dl alt" href="{e(canary["url"])}" download>Download canary'
                 f'<small>{e(entry_key(canary)[:12])} · {e(canary["published_at"])}</small></a>\n'
                 f'<p class="note">SHA-256 <code class="i">{e(canary["sha256"])}</code></p>'
                 + (f'<p class="note">{e(switch)}</p>' if switch else "")
                 + (f'<h3>Changes</h3>\n{render_notes(canary["notes"])}' if canary.get("notes") else "")
                 + (f'<h3>Eval</h3>\n{render_notes(rv["eval"])}' if rv.get("eval") else
                    '<p class="note">No eval posted yet.</p>')
                 + f'<p class="note">{links(entry_key(canary))}</p></div>\n')
        head = jump + head
    rest = [r for r in previews if r is not canary]
    if rest:
        head += '<div class="card"><h2>Earlier canaries</h2>\n' + "\n".join(
            f'<details><summary><a href="{e(r["url"])}">'
            f'{e(" · ".join(x for x in ((r.get("review") or {}).get("rx"), entry_key(r)[:12]) if x))}</a> '
            f'<span class="badge {e(status(r))}">{e(status(r))}</span> <small>{e(r["published_at"])}</small></summary>'
            f'{render_notes(r.get("notes") or "")}{render_notes((r.get("review") or {}).get("eval") or "")}</details>'
            for r in rest) + "</div>\n"
    history = "\n".join(
        f'<tr><td><a href="{e(r["url"])}">{e(entry_key(r))}</a><br><small>{e(r["version_name"])} · build '
        f'{e(r["version_code"])} · {e(r["published_at"])}</small><br><small>{links(entry_key(r))}</small></td></tr>'
        for r in releases)
    orphans = sorted(p.name for p in sym.iterdir() if KEY.match(p.name)) if sym.exists() else []
    known = {entry_key(r) for r in releases}
    older = "\n".join(f'<tr><td><code class="i">{e(c)}</code><br><small>{links(c)}</small></td></tr>'
                      for c in orphans if c not in known)
    page = f"""<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="referrer" content="no-referrer">
<title>{e(ch['title'])} updates</title>
<style>
:root {{ --bg:#f6f7f9; --fg:#14171c; --muted:#5b6472; --card:#fff; --line:#dde1e7; --accent:#1f6feb; --accent-fg:#fff; }}
@media (prefers-color-scheme: dark) {{
  :root {{ --bg:#0f1216; --fg:#e8ebef; --muted:#9aa4b2; --card:#171b21; --line:#2a313a; --accent:#4c8dff; --accent-fg:#0b0d10; }}
}}
* {{ box-sizing:border-box; }}
body {{ margin:0; background:var(--bg); color:var(--fg); font:16px/1.5 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif; }}
main {{ max-width:640px; margin:0 auto; padding:24px 16px 48px; }}
h1 {{ font-size:1.6rem; margin:0 0 4px; }} h2 {{ font-size:1rem; margin:0 0 8px; }}
.sub {{ color:var(--muted); margin:0 0 24px; }}
.dl {{ display:block; text-align:center; text-decoration:none; background:var(--accent); color:var(--accent-fg);
       font-weight:700; font-size:1.2rem; padding:18px 16px; border-radius:14px; }}
.dl small {{ display:block; font-weight:500; font-size:.85rem; opacity:.85; overflow-wrap:anywhere; }}
.dl.alt {{ background:transparent; color:var(--accent); border:2px solid var(--accent); font-size:1.05rem; padding:14px 16px; margin:4px 0 8px; }}
.badge {{ font-size:.75rem; font-weight:600; border:1px solid var(--line); border-radius:999px; padding:1px 8px; color:var(--muted); vertical-align:middle; }}
.badge.approved {{ color:#1a7f37; border-color:#1a7f37; }} .badge.declined {{ color:#cf222e; border-color:#cf222e; }}
.card.canary {{ border-color:var(--accent); }} h3 {{ font-size:.95rem; margin:14px 0 4px; }}
.card {{ background:var(--card); border:1px solid var(--line); border-radius:14px; padding:16px; margin-top:20px; }}
table {{ width:100%; border-collapse:collapse; }}
th {{ text-align:left; color:var(--muted); font-weight:500; padding:6px 12px 6px 0; vertical-align:top; white-space:nowrap; }}
td {{ padding:6px 0; overflow-wrap:anywhere; vertical-align:top; }}
code {{ display:block; font:14px/1.45 ui-monospace,SFMono-Regular,Menlo,monospace; overflow-wrap:anywhere;
        background:var(--bg); border:1px solid var(--line); border-radius:8px; padding:10px; user-select:all; }}
code.i {{ display:inline; padding:1px 4px; }}
small, p.note {{ color:var(--muted); font-size:.85rem; }} p.note {{ margin:8px 0 0; }}
a {{ color:var(--accent); }}
</style>
</head>
<body>
<main>
<h1>{e(ch['title'])}</h1>
<p class="sub">Self-hosted update channel for <code class="i">{e(ch['package'])}</code></p>
{head}<div class="card">
<h2>Signing certificate SHA-256</h2>
<code>{e(ch['cert_sha256'])}</code>
<p class="note">Every release here carries this certificate; the publisher refuses any other, and Android
refuses an update signed by a different key. Clients: <a href="latest.json">latest.json</a> ·
<a href="releases.json">releases.json</a></p>
</div>
<div class="card"><h2>Releases</h2><table>
{history}
</table></div>
{f'<div class="card"><h2>Symbols of earlier builds</h2><table>{older}</table></div>' if older else ''}
<div class="card"><h2>Symbol lookup</h2>
<p class="note"><code class="i">symbols/&lt;commit&gt;/mapping.txt</code>, <code class="i">symbols/by-id/&lt;pg_map_id&gt;.txt</code>,
<code class="i">symbols/&lt;commit&gt;/native-debug-symbols.zip</code>,
<code class="i">symbols/native/&lt;elf-build-id&gt;/&lt;lib&gt;.so</code></p></div>
</main>
</body>
</html>
"""
    atomic_write(state / "index.html", page)


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="cmd", required=True)
    s = sub.add_parser("init"); s.add_argument("--state", required=True); s.add_argument("--package", required=True)
    s.add_argument("--cert-sha256", required=True); s.add_argument("--title"); s.set_defaults(fn=cmd_init)
    s = sub.add_parser("release"); s.add_argument("--state", required=True); s.add_argument("--apk", required=True)
    s.add_argument("--release-json", required=True); s.add_argument("--symbols")
    s.add_argument("--variant", choices=VARIANTS, default="clean",
                   help="dirty/profileable builds get their own key (<commit>-<variant>), served no-cache")
    s.add_argument("--replace", action="store_true",
                   help="republish a clean commit with different bytes (local channels only: clients may cache the old ones)")
    s.add_argument("--allow-rollback", action="store_true", help="publish a commit older than the current release")
    s.add_argument("--notes", help="release notes (Markdown text, shown on the page and in release.json)")
    s.add_argument("--make-current", action="store_true",
                   help="make a dirty/profileable build latest.json and the root download (clean builds always are)")
    s.set_defaults(fn=cmd_release)
    s = sub.add_parser("symbols"); s.add_argument("--state", required=True); s.add_argument("--key", required=True)
    s.add_argument("--symbols", required=True); s.set_defaults(fn=cmd_symbols)
    s = sub.add_parser("trace"); s.add_argument("--state", required=True); s.add_argument("--key", required=True)
    s.add_argument("--file", required=True); s.add_argument("--name"); s.set_defaults(fn=cmd_trace)
    s = sub.add_parser("review", help="record a canary's RX entry, eval and decision on the page")
    s.add_argument("--state", required=True); s.add_argument("--key", required=True)
    s.add_argument("--rx"); s.add_argument("--eval", help="Markdown: measured, suggestions, recommendation")
    s.add_argument("--status", choices=REVIEW_STATUS); s.set_defaults(fn=cmd_review)
    s = sub.add_parser("index"); s.add_argument("--state", required=True); s.set_defaults(fn=cmd_index)
    a = p.parse_args()
    a.fn(a)


if __name__ == "__main__":
    main()
