#!/usr/bin/env python3
"""Write a self-contained download page (index.html) and latest.json for the served APK."""
import argparse
import datetime
import html
import json
from pathlib import Path


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--out", required=True)
    p.add_argument("--apk-name", required=True)
    p.add_argument("--sha256", required=True)
    p.add_argument("--commit", required=True)
    p.add_argument("--commit-date", required=True)
    p.add_argument("--package", required=True)
    p.add_argument("--signing", choices=["release", "development"], required=True)
    p.add_argument("--cert-sha256", required=True)
    p.add_argument("--verify-json", required=True)
    p.add_argument("--abis", default="arm64-v8a")
    p.add_argument("--mapping", help="R8 mapping.txt of this build (linked from the page)")
    a = p.parse_args()

    verify = json.loads(Path(a.verify_json).read_text())
    out = Path(a.out)
    apk = out / a.apk_name
    built = datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0)
    info = {
        "apk": a.apk_name,
        "sha256": a.sha256,
        "sha256_file": a.apk_name + ".sha256",
        "bytes": apk.stat().st_size,
        "package": a.package,
        "version_name": verify["version_name"],
        "version_code": verify["version_code"],
        "commit": a.commit,
        "commit_date": a.commit_date,
        "built_at": built.isoformat().replace("+00:00", "Z"),
        "signing": a.signing,
        "signing_cert_sha256": a.cert_sha256,
        "abis": [x for x in a.abis.split(",") if x],
        "min_sdk": 28,
    }
    (out / "latest.json").write_text(json.dumps(info, indent=2) + "\n")

    e = lambda v: html.escape(str(v), quote=True)
    mib = f"{info['bytes'] / 1048576:.1f} MiB"
    signing_note = (
        "Signed with your self-hosted release key."
        if a.signing == "release"
        else "Signed with the development identity (no release keystore was provided)."
    )
    rows = [
        ("Version", f"{info['version_name']} (build {info['version_code']})"),
        ("Package", info["package"]),
        ("Commit", info["commit"][:12]),
        ("Commit date", info["commit_date"]),
        ("Built", info["built_at"]),
        ("Target", " + ".join(info["abis"]) + " · Android 9 (API 28)+"),
        ("Size", mib),
    ]
    table = "\n".join(f"<tr><th>{e(k)}</th><td>{e(v)}</td></tr>" for k, v in rows)
    symbols = ""
    if a.mapping:
        map_id = ""
        with open(a.mapping, encoding="utf-8") as f:
            for _, line in zip(range(32), f):
                if line.startswith("# pg_map_id:"):
                    map_id = line.split(":", 1)[1].strip()
        path = f"symbols/{a.commit[:10]}/mapping.txt"
        native = f"symbols/{a.commit[:10]}/native-debug-symbols.zip"
        symbols = (f'<div class="card">\n<h2>R8 mapping (symbols)</h2>\n<code>{e(map_id)}</code>\n'
                   f'<p class="note">pg_map_id. Mapping: <a href="{e(path)}">{e(path)}</a>; earlier builds: '
                   f'<code style="display:inline;padding:2px 4px">symbols/&lt;commit&gt;/mapping.txt</code> or '
                   f'<code style="display:inline;padding:2px 4px">symbols/by-id/&lt;pg_map_id&gt;.txt</code></p>\n'
                   f'<p class="note">Native (unstripped .so per ABI; Play Console, ndk-stack, simpleperf, Perfetto): '
                   f'<a href="{e(native)}">{e(native)}</a>, or by ELF build ID: '
                   f'<code style="display:inline;padding:2px 4px">symbols/native/&lt;build-id&gt;/&lt;lib&gt;.so</code></p>\n</div>\n')
    page = f"""<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="referrer" content="no-referrer">
<title>Rexling build {e(info['version_code'])}</title>
<style>
:root {{ --bg:#f6f7f9; --fg:#14171c; --muted:#5b6472; --card:#fff; --line:#dde1e7; --accent:#1f6feb; --accent-fg:#fff; }}
@media (prefers-color-scheme: dark) {{
  :root {{ --bg:#0f1216; --fg:#e8ebef; --muted:#9aa4b2; --card:#171b21; --line:#2a313a; --accent:#4c8dff; --accent-fg:#0b0d10; }}
}}
* {{ box-sizing:border-box; }}
body {{ margin:0; background:var(--bg); color:var(--fg); font:16px/1.5 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif; }}
main {{ max-width:560px; margin:0 auto; padding:24px 16px 48px; }}
h1 {{ font-size:1.6rem; margin:0 0 4px; }}
.sub {{ color:var(--muted); margin:0 0 24px; }}
.dl {{ display:block; text-align:center; text-decoration:none; background:var(--accent); color:var(--accent-fg);
       font-weight:700; font-size:1.2rem; padding:18px 16px; border-radius:14px; }}
.dl small {{ display:block; font-weight:500; font-size:.85rem; opacity:.85; }}
.card {{ background:var(--card); border:1px solid var(--line); border-radius:14px; padding:16px; margin-top:20px; }}
table {{ width:100%; border-collapse:collapse; }}
th {{ text-align:left; color:var(--muted); font-weight:500; padding:6px 12px 6px 0; vertical-align:top; white-space:nowrap; }}
td {{ padding:6px 0; overflow-wrap:anywhere; }}
h2 {{ font-size:1rem; margin:0 0 8px; }}
code {{ display:block; font:14px/1.45 ui-monospace,SFMono-Regular,Menlo,monospace; overflow-wrap:anywhere;
        background:var(--bg); border:1px solid var(--line); border-radius:8px; padding:10px; user-select:all; }}
p.note {{ color:var(--muted); font-size:.9rem; margin:8px 0 0; }}
a {{ color:var(--accent); }}
</style>
</head>
<body>
<main>
<h1>Rexling</h1>
<p class="sub">Self-hosted release build · {e(signing_note)}</p>
<a class="dl" href="{e(a.apk_name)}" download>Download APK<small>{e(a.apk_name)}</small></a>
<div class="card"><table>
{table}
</table></div>
<div class="card">
<h2>SHA-256</h2>
<code>{e(info['sha256'])}</code>
<p class="note">Checksum file: <a href="{e(info['sha256_file'])}">{e(info['sha256_file'])}</a></p>
</div>
<div class="card">
<h2>Signing certificate SHA-256</h2>
<code>{e(info['signing_cert_sha256'])}</code>
<p class="note">Every update must carry this certificate for Android to upgrade in place.</p>
</div>
{symbols}</main>
</body>
</html>
"""
    (out / "index.html").write_text(page)


if __name__ == "__main__":
    main()
