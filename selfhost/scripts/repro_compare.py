#!/usr/bin/env python3
"""Compare two repro-check rounds level by level; diff the lowest differing artifacts first."""
import difflib
import hashlib
import os
import shutil
import subprocess
import json
import sys
from pathlib import Path

LEVELS = [
    ("L0", "inputs (toolchain, archives, Maven, crates, Go modules)"),
    ("L1-go", "librex_network.so (Go c-shared)"),
    ("L1-ghostty", "libghostty-vt (Zig)"),
    ("L1-go-nodebug", "librex_network.so without debug info"),
    ("L1-ghostty-nodebug", "libghostty-vt without debug info"),
    ("L2-rust", "librex_android.so (Rust + Ghostty)"),
    ("L2-rust-nodebug", "librex_android.so without debug info"),
    ("L3-gradle", "stripped .so, R8 dex/mapping, resources, manifest, ART profiles"),
    ("L4-apk", "app-release.apk (fixed debug key) + entry manifest"),
    ("L5-signed", "zipalign + apksigner (fixed test key)"),
]
NDK_BIN = Path(os.environ.get("ANDROID_NDK_HOME", "")) / "toolchains/llvm/prebuilt/linux-x86_64/bin"
BUILD_TOOLS = Path(os.environ.get("BUILD_TOOLS", ""))
MAX_DIFF_LINES = 400


def sha(p):
    return hashlib.sha256(p.read_bytes()).hexdigest()


def text_lines(p):
    return p.read_text(errors="replace").splitlines()


def run(cmd):
    try:
        return subprocess.run(cmd, capture_output=True, text=True, timeout=600).stdout.splitlines()
    except Exception as e:  # tool missing or timed out
        return [f"<{cmd[0]} failed: {e}>"]


def views(p):
    """Readable views of an artifact, most informative first."""
    name = p.name
    if ".so" in name or name.endswith(".a"):
        out = [("readelf", run([str(NDK_BIN / "llvm-readelf"), "-hlSW", "--notes", str(p)]))]
        out.append(("symbols", run([str(NDK_BIN / "llvm-nm"), "-D", "--defined-only", str(p)])))
        out.append(("sections", run([str(NDK_BIN / "llvm-objdump"), "-h", str(p)])))
        return out
    if name.endswith(".dex"):
        return [("dexdump", run([str(BUILD_TOOLS / "dexdump"), "-d", str(p)]))]
    if name.endswith((".txt", ".xml", ".h", ".pc")):
        return [("text", text_lines(p))]
    if name.endswith((".apk", ".ap_")):
        import zipfile
        with zipfile.ZipFile(p) as z:
            return [("entries", [f"{hashlib.sha256(z.read(i)).hexdigest()} {i.compress_type} {i.date_time} {i.filename}" for i in z.infolist()])]
    return []


def diff_artifact(a, b, out):
    lines = [f"# {a.name}", f"round1 {sha(a)}", f"round2 {sha(b)}", ""]
    for (label, va), (_, vb) in zip(views(a), views(b)):
        d = list(difflib.unified_diff(va, vb, f"round1/{label}", f"round2/{label}", lineterm="", n=2))
        lines += [f"## {label}: {'identical' if not d else f'{len(d)} diff lines'}"] + d[:MAX_DIFF_LINES] + [""]
    if shutil.which("diffoscope"):
        r = subprocess.run(["diffoscope", "--text", "-", "--max-report-size", "2000000", "--exclude-directory-metadata=yes", str(a), str(b)],
                           capture_output=True, text=True, timeout=1800)
        lines += ["## diffoscope", *r.stdout.splitlines()[:MAX_DIFF_LINES * 3]]
    else:
        n = 0
        with a.open("rb") as fa, b.open("rb") as fb:
            for i, (x, y) in enumerate(zip(fa.read(), fb.read())):
                if x != y:
                    lines.append(f"byte {i}: {x:02x} != {y:02x}"); n += 1
                    if n >= 50: break
    out.write_text("\n".join(lines) + "\n")


def compare_lists(f1, f2):
    if not f1.exists() or not f2.exists():
        return None, ["missing in one round"]
    a, b = text_lines(f1), text_lines(f2)
    d = list(difflib.unified_diff(a, b, "round1", "round2", lineterm="", n=0))
    return (not d), d


def main():
    r1, r2, report = map(Path, sys.argv[1:4])
    diffs = report / "diffs"
    diffs.mkdir(parents=True, exist_ok=True)
    rows, first_bad, notes = [], None, []
    for n in (1, 2):
        if (Path(sys.argv[n]) / "FAILED").exists():
            notes.append(f"Round {n} build FAILED; see build-round{n}.tail.log. Levels it did not reach are missing.")

    # L0: compare the input manifests (time/download stability, not build determinism)
    ok, d = compare_lists(r1 / "L0-inputs.txt", r2 / "L0-inputs.txt")
    (diffs / "L0-inputs.diff").write_text("\n".join(d) + "\n")
    rows.append(("L0", LEVELS[0][1], "same" if ok else "DIFFERENT", len(text_lines(r1 / "L0-inputs.txt")) if (r1 / "L0-inputs.txt").exists() else 0))
    if not ok:
        first_bad = first_bad or "L0"

    for level, desc in LEVELS[1:]:
        d1, d2 = r1 / "art" / level, r2 / "art" / level
        names = sorted({p.name for d in (d1, d2) if d.exists() for p in d.iterdir()})
        if not names:
            rows.append((level, desc, "not built", 0)); continue
        bad = []
        for name in names:
            a, b = d1 / name, d2 / name
            if not a.exists() or not b.exists():
                bad.append((name, "missing in one round")); continue
            if sha(a) != sha(b):
                bad.append((name, "differs"))
        if level == "L4-apk":
            ok, d = compare_lists(r1 / "L4-apk-entries.txt", r2 / "L4-apk-entries.txt")
            (diffs / "L4-apk-entries.diff").write_text("\n".join(d) + "\n")
            if ok is False:
                bad.append(("entry manifest", "entries differ (see L4-apk-entries.diff)"))
        rows.append((level, desc, "identical" if not bad else f"{len(bad)}/{len(names)} differ", len(names)))
        if bad:
            first_bad = first_bad or level
            for name, why in bad:
                if why == "differs":
                    try:
                        diff_artifact(d1 / name, d2 / name, diffs / f"{level}__{name}.txt")
                    except Exception as e:  # never lose the report over one diff
                        (diffs / f"{level}__{name}.txt").write_text(f"diff failed: {e!r}\n")
            (diffs / f"{level}.list").write_text("\n".join(f"{n}: {w}" for n, w in bad) + "\n")

    # The verdict is the signed APK (L5): what a user installs. Lower levels are diagnostics.
    signed = {r[0]: r[2] for r in rows}.get("L5-signed", "not built")
    hashes = [sha(d / "signed.apk") if (d / "signed.apk").exists() else None
              for d in (r1 / "art" / "L5-signed", r2 / "art" / "L5-signed")]
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    from apk_content_digest import digest as content_digest
    contents = [content_digest(d / "signed.apk") if (d / "signed.apk").exists() else None
                for d in (r1 / "art" / "L5-signed", r2 / "art" / "L5-signed")]
    verdict = {"signed_apk": "identical" if signed == "identical" else ("not built" if signed == "not built" else "different"),
               "signed_apk_sha256": hashes, "content_sha256": contents,
               "content": "identical" if contents[0] and contents[0] == contents[1] else "different",
               "lowest_differing_level": first_bad, "notes": notes,
               "levels": [{"level": l, "result": r, "artifacts": c} for l, _, r, c in rows]}
    (report / "verdict.json").write_text(json.dumps(verdict, indent=2) + "\n")
    with (report / "summary.md").open("w") as f:
        f.write("# Rexling reproducibility check (bottom-up)\n\n")
        f.write(f"**Signed APK: {verdict['signed_apk']}**"
                + (f" (`{hashes[0]}`)" if verdict["signed_apk"] == "identical" else "") + "\n\n")
        f.write(f"APK content without the signature: **{verdict['content']}**"
                + (f" (`{contents[0]}`, compare with CI or any other build of this commit using "
                   "`selfhost/scripts/apk_content_digest.py`)" if verdict["content"] == "identical" else "") + "\n\n")
        f.write("Two clean builds of one commit; round 2 varies TZ, umask, locale and parallelism and re-downloads every dependency.\n\n")
        for note in notes: f.write(f"**{note}**\n\n")
        f.write("| Level | Targets | Result | Artifacts |\n|---|---|---|---|\n")
        for level, desc, result, count in rows:
            f.write(f"| {level} | {desc} | {result} | {count} |\n")
        f.write("\n")
        if first_bad:
            f.write(f"Lowest differing level: **{first_bad}**"
                    + (" (intermediates only; they do not reach the signed APK)" if verdict["signed_apk"] == "identical" else
                       ". Fix that first; higher levels inherit it") + ". Diffs: `diffs/`.\n")
        elif not notes:
            f.write("All levels identical.\n")


if __name__ == "__main__":
    main()
