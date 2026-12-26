#!/usr/bin/env python3
"""Compare emulator screenshots against committed baselines.

usage: compare_screenshots.py BASELINE_DIR ACTUAL_DIR OUT_DIR

For each PNG in ACTUAL_DIR:
  - no baseline     -> "new" (copied to OUT_DIR/new/; commit it to adopt it)
  - same size, at most MAX_CHANGED of pixels differ by more than CHANNEL_TOLERANCE -> "same"
  - otherwise       -> "changed" (OUT_DIR/diff/<name>.png: baseline | actual | changes in red)
Baselines with no matching screenshot are reported as "missing".

Writes OUT_DIR/summary.md and exits 1 if any screenshot changed or went missing.
Needs Pillow.
"""
import shutil
import sys
from pathlib import Path

from PIL import Image, ImageChops

CHANNEL_TOLERANCE = 16      # per-channel difference ignored (antialiasing, GPU rounding)
MAX_CHANGED = 0.001         # fraction of pixels allowed to differ beyond the tolerance


def changed_mask(a: Image.Image, b: Image.Image) -> Image.Image:
    diff = ImageChops.difference(a, b).convert("L")
    return diff.point(lambda v: 255 if v > CHANNEL_TOLERANCE else 0)


def diff_image(base: Image.Image, actual: Image.Image, mask: Image.Image) -> Image.Image:
    w, h = actual.size
    out = Image.new("RGB", (w * 3, h), "white")
    out.paste(base, (0, 0))
    out.paste(actual, (w, 0))
    faded = Image.blend(actual, Image.new("RGB", actual.size, "white"), 0.7)
    faded.paste(Image.new("RGB", actual.size, (220, 0, 0)), (0, 0), mask)
    out.paste(faded, (w * 2, 0))
    return out


def main(baseline_dir: Path, actual_dir: Path, out_dir: Path) -> int:
    out_dir.mkdir(parents=True, exist_ok=True)
    rows, failed = [], False
    actual_names = sorted(p.name for p in actual_dir.glob("*.png"))
    if not actual_names:
        print("::error::no screenshots were produced")
        return 1
    for name in actual_names:
        actual = Image.open(actual_dir / name).convert("RGB")
        base_path = baseline_dir / name
        if not base_path.exists():
            (out_dir / "new").mkdir(exist_ok=True)
            shutil.copy(actual_dir / name, out_dir / "new" / name)
            rows.append((name, "new", "no baseline yet"))
            continue
        base = Image.open(base_path).convert("RGB")
        if base.size != actual.size:
            failed = True
            rows.append((name, "changed", f"size {base.size} -> {actual.size}"))
            continue
        mask = changed_mask(base, actual)
        changed = sum(1 for v in mask.getdata() if v)
        fraction = changed / (actual.size[0] * actual.size[1])
        if fraction <= MAX_CHANGED:
            rows.append((name, "same", f"{fraction:.4%} of pixels differ"))
        else:
            failed = True
            (out_dir / "diff").mkdir(exist_ok=True)
            diff_image(base, actual, mask).save(out_dir / "diff" / name)
            rows.append((name, "changed", f"{fraction:.2%} of pixels differ"))
    for base_path in sorted(baseline_dir.glob("*.png")):
        if base_path.name not in actual_names:
            failed = True
            rows.append((base_path.name, "missing", "baseline has no screenshot"))

    lines = ["## Emulator screenshots", "", "| Screenshot | Result | Detail |", "| --- | --- | --- |"]
    lines += [f"| `{n}` | {r} | {d} |" for n, r, d in rows]
    if any(r == "changed" for _, r, _ in rows):
        lines += ["", "Changed screenshots: see `diff/` in the artifact (baseline | new | changes in red).",
                  "If the change is intended, copy the new PNGs into `rexling-android/screenshots/baseline/`."]
    if any(r == "new" for _, r, _ in rows):
        lines += ["", "New screenshots: review them in the artifact and commit them to "
                      "`rexling-android/screenshots/baseline/` to start comparing."]
    (out_dir / "summary.md").write_text("\n".join(lines) + "\n")
    print("\n".join(lines))
    return 1 if failed else 0


if __name__ == "__main__":
    if len(sys.argv) != 4:
        sys.exit(__doc__)
    sys.exit(main(Path(sys.argv[1]), Path(sys.argv[2]), Path(sys.argv[3])))
