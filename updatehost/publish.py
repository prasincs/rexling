#!/usr/bin/env python3
"""updatehost publisher: lay out a static, self-hosted Android update channel.

The served tree (STATE) is plain files for any static server (updatehost/server is a hardened nginx):

  latest.json                         the current release (clients poll this)
  releases.json                       every published release, newest first
  index.html                          download page
  <apk>, <apk>.sha256                 the current APK at the root (stable short links)
  releases/<commit>/<apk>[.sha256]    every release, keyed by the full 40-hex commit SHA
  releases/<commit>/release.json
  symbols/<commit>/mapping.txt                  R8 mapping
  symbols/by-id/<pg_map_id>.txt                 same file, by the id R8 stores in the APK
  symbols/<commit>/native-debug-symbols.zip     unstripped .so per ABI (Play Console layout)
  symbols/<commit>/build-ids.txt                "<abi> <lib> <elf-build-id>" for each library
  symbols/native/<elf-build-id>/<lib>.so        one unstripped library by ELF build ID
  traces/<commit>/<name>.perfetto-trace         symbolized profiles of that release

Publishing is bound to one signing certificate: `release` reads the certificate out of the APK's
v2/v3 signature block itself and refuses the APK unless it matches the channel's pin. (It does not
check the signature: Android does that on install and refuses an update signed by any other key.)

  publish.py init    --state DIR --package PKG --cert-sha256 HEX [--title NAME]
  publish.py release --state DIR --apk FILE --release-json FILE [--symbols DIR]
  publish.py symbols --state DIR --commit SHA --symbols DIR
  publish.py trace   --state DIR --commit SHA --file TRACE [--name NAME]
  publish.py index   --state DIR

Stdlib only; every write goes through a temp file and an atomic rename.
"""
import argparse
import datetime
import hashlib
import html
import json
import os
import re
import shutil
import struct
import sys
import tempfile
from pathlib import Path

HEX40 = re.compile(r"^[0-9a-f]{40}$")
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


def atomic_write(path, data):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp = tempfile.mkstemp(dir=path.parent, prefix=".tmp-")
    with os.fdopen(fd, "wb") as f:
        f.write(data if isinstance(data, bytes) else data.encode())
    os.chmod(tmp, 0o644)
    os.replace(tmp, path)


def atomic_copy(src, dst):
    dst = Path(dst)
    dst.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp = tempfile.mkstemp(dir=dst.parent, prefix=".tmp-")
    os.close(fd)
    shutil.copyfile(src, tmp)
    os.chmod(tmp, 0o644)
    os.replace(tmp, dst)


def write_json(path, obj):
    atomic_write(path, json.dumps(obj, indent=2, sort_keys=False) + "\n")


# --- APK signing certificate -----------------------------------------------------------------

def apk_signing_certs(path):
    """SHA-256 of each signer's first certificate in the APK Signature Scheme v3 (else v2) block."""
    data = Path(path).read_bytes()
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
        pairs[ident] = data[pos + 12:pos + 8 + n]
        pos += 8 + n
    block = pairs.get(0xF05368C0) or pairs.get(0x7109871A)  # v3, then v2
    if block is None:
        raise ValueError("no v2/v3 signature in the APK Signing Block")

    def seq(buf):
        out, i = [], 4
        total = struct.unpack_from("<I", buf, 0)[0] + 4
        while i < total:
            n = struct.unpack_from("<I", buf, i)[0]
            out.append(buf[i + 4:i + 4 + n])
            i += 4 + n
        return out

    certs = []
    for signer in seq(block):
        n = struct.unpack_from("<I", signer, 0)[0]
        signed_data = signer[4:4 + n]
        dn = struct.unpack_from("<I", signed_data, 0)[0]
        certificates = signed_data[4 + dn:]
        first = seq(certificates)
        if not first:
            raise ValueError("signer without certificate")
        certs.append(hashlib.sha256(first[0]).hexdigest())
    return certs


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
    if p.exists():
        old = json.loads(p.read_text())
        if old.get("cert_sha256") != cert or old.get("package") != a.package:
            die(f"{p} already pins {old.get('package')} / {old.get('cert_sha256')}; "
                "changing the pin is deliberate: edit or delete it by hand")
    state.mkdir(parents=True, exist_ok=True)
    write_json(p, {"schema": SCHEMA, "package": a.package, "cert_sha256": cert,
                   "title": a.title or a.package})
    print(f"channel {a.package} pinned to {cert}")


def add_symbols(state, commit, src):
    """Copy mapping.txt, native-debug-symbols.zip and native/<abi>/<lib> (+ build-ids.txt) from src."""
    state, src = Path(state), Path(src)
    if not HEX40.match(commit):
        die(f"commit must be the full 40-hex SHA, got {commit!r}")
    added = []
    mapping = next(iter(sorted(src.rglob("mapping.txt"))), None)
    if mapping:
        dst = state / "symbols" / commit / "mapping.txt"
        if not dst.exists():
            atomic_copy(mapping, dst)
            added.append("mapping.txt")
        with open(dst, encoding="utf-8", errors="replace") as f:
            for _, line in zip(range(32), f):
                m = re.match(r"^# pg_map_id: *([0-9a-f]{64})\s*$", line)
                if m:
                    by_id = state / "symbols" / "by-id" / f"{m.group(1)}.txt"
                    if not by_id.exists():
                        by_id.parent.mkdir(parents=True, exist_ok=True)
                        os.link(dst, by_id)
                    break
    zipped = next(iter(sorted(src.rglob("native-debug-symbols.zip"))), None)
    if zipped:
        dst = state / "symbols" / commit / "native-debug-symbols.zip"
        if not dst.exists():
            atomic_copy(zipped, dst)
            added.append("native-debug-symbols.zip")
    ids = next(iter(sorted(src.rglob("build-ids.txt"))), None)
    if ids:
        listing = state / "symbols" / commit / "build-ids.txt"
        if not listing.exists():
            atomic_copy(ids, listing)
            added.append("build-ids.txt")
        for line in ids.read_text().splitlines():
            parts = line.split()
            if len(parts) != 3:
                continue
            abi, lib, bid = parts
            if not (SAFE_NAME.match(abi) and SAFE_NAME.match(lib) and BUILD_ID.match(bid)):
                continue
            dst = state / "symbols" / "native" / bid / lib
            if not dst.exists() and (ids.parent / abi / lib).is_file():
                atomic_copy(ids.parent / abi / lib, dst)
                added.append(f"native/{bid}/{lib}")
    return added


def cmd_symbols(a):
    load_channel(a.state)
    added = add_symbols(a.state, a.commit, a.symbols)
    print(f"symbols {a.commit}: {', '.join(added) if added else 'nothing new'}")
    write_index(a.state)


REQUIRED = ("package", "version_code", "version_name", "commit")


def cmd_release(a):
    state = Path(a.state)
    ch = load_channel(state)
    apk = Path(a.apk)
    meta = json.loads(Path(a.release_json).read_text())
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
    try:
        certs = apk_signing_certs(apk)
    except ValueError as e:
        die(f"{apk.name}: {e}")
    if certs != [ch["cert_sha256"]]:
        die(f"{apk.name} is signed by {certs}, not the pinned {ch['cert_sha256']}; refusing")
    digest = sha256_file(apk)
    if meta.get("sha256") and meta["sha256"] != digest:
        die(f"{apk.name}: SHA-256 {digest} does not match release.json {meta['sha256']}")
    releases = load_releases(state)
    if releases and int(meta["version_code"]) < int(releases[0]["version_code"]):
        die(f"version_code {meta['version_code']} is older than the current "
            f"{releases[0]['version_code']}; Android would refuse the downgrade")

    rel_dir = state / "releases" / commit
    published = datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0)
    info = {
        "schema": SCHEMA,
        "package": meta["package"],
        "version_code": int(meta["version_code"]),
        "version_name": str(meta["version_name"]),
        "commit": commit,
        "commit_date": meta.get("commit_date"),
        "built_at": meta.get("built_at"),
        "published_at": published.isoformat().replace("+00:00", "Z"),
        "apk": apk.name,
        "url": f"releases/{commit}/{apk.name}",
        "sha256": digest,
        "sha256_file": apk.name + ".sha256",
        "bytes": apk.stat().st_size,
        "signing_cert_sha256": ch["cert_sha256"],
        "signing": meta.get("signing", "release"),
        "abis": meta.get("abis", []),
        "min_sdk": meta.get("min_sdk"),
    }
    atomic_copy(apk, rel_dir / apk.name)
    atomic_write(rel_dir / (apk.name + ".sha256"), f"{digest}  {apk.name}\n")
    write_json(rel_dir / "release.json", info)
    if a.symbols:
        add_symbols(state, commit, a.symbols)
    # Root copies: the stable short links older clients and scripts use.
    for old in state.glob("*.apk*"):
        if old.name not in (apk.name, apk.name + ".sha256"):
            old.unlink()
    atomic_copy(rel_dir / apk.name, state / apk.name)
    atomic_copy(rel_dir / (apk.name + ".sha256"), state / (apk.name + ".sha256"))

    releases = [r for r in releases if r["commit"] != commit]
    releases.insert(0, info)
    write_json(state / "releases.json", {"schema": SCHEMA, "package": ch["package"],
                                         "signing_cert_sha256": ch["cert_sha256"],
                                         "releases": releases})
    write_json(state / "latest.json", info)
    write_index(state)
    print(f"released {apk.name} ({commit}, versionCode {info['version_code']}, sha256 {digest})")


def cmd_trace(a):
    state = Path(a.state)
    load_channel(state)
    if not HEX40.match(a.commit):
        die("commit must be the full 40-hex SHA")
    src = Path(a.file)
    name = a.name or src.name
    if not name.endswith(".perfetto-trace"):
        name += ".perfetto-trace"
    if not SAFE_NAME.match(name):
        die(f"unsafe trace name {name!r}")
    dst = state / "traces" / a.commit / name
    atomic_copy(src, dst)
    write_index(state)
    print(f"traces/{a.commit}/{name}")


def cmd_index(a):
    load_channel(a.state)
    write_index(a.state)


# --- page -----------------------------------------------------------------------------------

def write_index(state):
    state = Path(state)
    ch = json.loads((state / CHANNEL).read_text())
    releases = load_releases(state)
    e = lambda v: html.escape(str(v), quote=True)
    cur = releases[0] if releases else None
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

    head = ""
    if cur:
        rows = [("Version", f"{cur['version_name']} (build {cur['version_code']})"),
                ("Commit", cur["commit"]), ("Committed", cur.get("commit_date") or ""),
                ("Published", cur["published_at"]),
                ("Target", " + ".join(cur.get("abis") or []) + (f" · API {cur['min_sdk']}+" if cur.get("min_sdk") else "")),
                ("Size", f"{cur['bytes'] / 1048576:.1f} MiB"), ("SHA-256", cur["sha256"])]
        table = "\n".join(f"<tr><th>{e(k)}</th><td>{e(v)}</td></tr>" for k, v in rows)
        head = (f'<a class="dl" href="{e(cur["apk"])}" download>Download APK<small>{e(cur["apk"])}</small></a>\n'
                f'<div class="card"><table>\n{table}\n</table>'
                f'<p class="note">{links(cur["commit"])}</p></div>\n')
    history = "\n".join(
        f'<tr><td><a href="{e(r["url"])}">{e(r["commit"])}</a><br><small>{e(r["version_name"])} · build '
        f'{e(r["version_code"])} · {e(r["published_at"])}</small><br><small>{links(r["commit"])}</small></td></tr>'
        for r in releases)
    orphans = sorted(p.name for p in sym.iterdir() if HEX40.match(p.name)) if sym.exists() else []
    known = {r["commit"] for r in releases}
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
    s.add_argument("--release-json", required=True); s.add_argument("--symbols"); s.set_defaults(fn=cmd_release)
    s = sub.add_parser("symbols"); s.add_argument("--state", required=True); s.add_argument("--commit", required=True)
    s.add_argument("--symbols", required=True); s.set_defaults(fn=cmd_symbols)
    s = sub.add_parser("trace"); s.add_argument("--state", required=True); s.add_argument("--commit", required=True)
    s.add_argument("--file", required=True); s.add_argument("--name"); s.set_defaults(fn=cmd_trace)
    s = sub.add_parser("index"); s.add_argument("--state", required=True); s.set_defaults(fn=cmd_index)
    a = p.parse_args()
    a.fn(a)


if __name__ == "__main__":
    main()
