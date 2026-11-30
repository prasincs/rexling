# /// script
# requires-python = ">=3.10"
# dependencies = ["matplotlib>=3.8"]
# ///
"""Charts and a text summary from Rexling's on-device metrics (docs/metrics-design.md, section 7.1).

    adb pull /sdcard/Android/data/dev.shulhi.rex/files/rexstats/ ./rexstats/
    uv run rexling-android/tools/metrics/chart.py ./rexstats/ --out ./rexstats-charts/

Reads metrics*.jsonl (schema v1) from one or more directories (one per device is fine) and writes
PNG charts plus summary.txt. Legacy stats*.jsonl lines (no "v") are ignored. Unknown names, keys
and enum values are kept as they are.
"""
import argparse
import collections
import json
import pathlib
import statistics
import sys

LAYOUTS = {
    "ms_fine_v1": [1, 2, 4, 6, 8, 12, 16, 20, 24, 33, 50, 67, 100, 150, 250, 400, 700, 1000, 1500, 2500, 5000],
    "ms_coarse_v1": [50, 100, 200, 350, 500, 750, 1000, 1500, 2000, 3000, 5000, 7500, 10000, 15000, 20000, 30000, 60000],
    "s_long_v1": [1, 5, 15, 60, 300, 900, 3600, 14400, 43200],
}


class Hist:
    """Histogram series merged by plain addition (same layout only)."""

    def __init__(self, layout):
        self.layout = layout
        self.counts = [0] * (len(LAYOUTS[layout]) + 1)
        self.n = self.sum = 0
        self.min = None
        self.max = None

    def add(self, rec):
        if rec["layout"] != self.layout:
            raise ValueError(f"cannot merge {rec['layout']} into {self.layout}")
        for i, c in rec.get("b", []):
            self.counts[i] += c
        self.n += rec["n"]
        self.sum += rec["sum"]
        self.min = rec["min"] if self.min is None else min(self.min, rec["min"])
        self.max = rec["max"] if self.max is None else max(self.max, rec["max"])

    def pct(self, q):
        """Linear interpolation inside the bucket holding rank q*n, clamped to min/max."""
        if not self.n:
            return None
        bounds = LAYOUTS[self.layout]
        target, cum = q * self.n, 0
        for i, c in enumerate(self.counts):
            if c and cum + c >= target:
                lo = 0 if i == 0 else bounds[i - 1]
                hi = bounds[i] if i < len(bounds) else self.max
                v = lo + (hi - lo) * (target - cum) / c
                return max(self.min, min(self.max, v))
            cum += c
        return self.max

    def frac_above(self, bound):
        bounds = LAYOUTS[self.layout]
        idx = next((i + 1 for i, b in enumerate(bounds) if b == bound), None)
        if idx is None or not self.n:
            return None
        return sum(self.counts[idx:]) / self.n


def load(dirs):
    records = []
    for d in dirs:
        for path in sorted(pathlib.Path(d).glob("metrics*.jsonl")) + sorted(pathlib.Path(d).glob("session.partial.jsonl")):
            for line in path.read_text(errors="replace").splitlines():
                try:
                    rec = json.loads(line)
                except json.JSONDecodeError:
                    continue
                if rec.get("v") == 1:
                    records.append(rec)
    # The same record can appear twice (checkpoint copied by hand plus the recovered copy).
    seen, unique = set(), []
    for r in records:
        key = (r.get("proc"), r.get("sess"), r.get("rt"), r.get("name"), r.get("t"), json.dumps(r.get("a"), sort_keys=True))
        if key not in seen:
            seen.add(key)
            unique.append(r)
    return unique


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("dirs", nargs="+")
    ap.add_argument("--out", default="rexstats-charts")
    ap.add_argument("--no-charts", action="store_true", help="only write summary.txt")
    args = ap.parse_args()
    recs = load(args.dirs)
    if not recs:
        sys.exit("no schema-v1 records found (expected metrics*.jsonl)")
    out = pathlib.Path(args.out)
    out.mkdir(parents=True, exist_ok=True)

    res = {r["proc"]: r["res"] for r in recs if r["rt"] == "resource"}
    def rattr(r, key):
        return res.get(r.get("proc"), {}).get(key, "unknown")

    # Builds in first-seen order.
    builds = []
    for r in sorted(recs, key=lambda r: r["t"]):
        b = rattr(r, "rex.build")
        if b not in builds:
            builds.append(b)

    events = [r for r in recs if r["rt"] == "event"]
    sessions = [r for r in recs if r["rt"] == "session"]
    hists = [r for r in recs if r["rt"] == "hist"]

    def merged(name, group, where=lambda r: True):
        acc = {}
        for r in hists:
            if r["name"] == name and where(r):
                k = group(r)
                acc.setdefault(k, Hist(r["layout"])).add(r)
        return acc

    lines = []
    say = lines.append
    say(f"records: {len(recs)}  processes: {len(res)}  sessions: {len(sessions)}  builds: {', '.join(builds)}")
    forms = collections.Counter(v.get("rex.device.form") for v in res.values())
    say(f"devices: {dict(forms)}")

    def fmt(v):
        return "-" if v is None else f"{v:.0f}"

    # 1. Typing latency.
    say("\n# Typing latency (input to next paint), ms")
    echo = merged("rex.input.echo.latency", lambda r: (rattr(r, "rex.build"), rattr(r, "rex.device.form"), r["a"].get("rex.route"), r["a"].get("rex.input.quiet")))
    for k, h in sorted(echo.items(), key=lambda kv: (builds.index(kv[0][0]), kv[0][1:])):
        say(f"  build={k[0]} form={k[1]} route={k[2]} quiet={k[3]}: n={h.n} p50={fmt(h.pct(.5))} p95={fmt(h.pct(.95))} max={h.max}")

    # 3. Output latency by phase.
    say("\n# Output to screen, ms (mean / p95)")
    out_h = merged("rex.output.latency", lambda r: (rattr(r, "rex.build"), rattr(r, "rex.device.form"), r["a"].get("rex.latency.phase")))
    for k, h in sorted(out_h.items(), key=lambda kv: (builds.index(kv[0][0]), kv[0][1:])):
        say(f"  build={k[0]} form={k[1]} {k[2]}: n={h.n} mean={h.sum / h.n:.1f} p95={fmt(h.pct(.95))}")

    # 4/5. Frames.
    say("\n# Frames by screen and window state")
    fd = merged("rex.frame.duration", lambda r: (rattr(r, "rex.device.form"), r["a"].get("rex.screen"), r["a"].get("rex.window.state")))
    for k, h in sorted(fd.items()):
        say(f"  form={k[0]} screen={k[1]} state={k[2]}: frames={h.n} >16ms={100 * (h.frac_above(16) or 0):.1f}% >700ms={100 * (h.frac_above(700) or 0):.2f}% p95={fmt(h.pct(.95))}")
    fw = merged("rex.frame.wait", lambda r: (rattr(r, "rex.device.form"), r["a"].get("rex.window.state")))
    for k, h in sorted(fw.items()):
        say(f"  wait form={k[0]} state={k[1]}: n={h.n} p50={fmt(h.pct(.5))} p95={fmt(h.pct(.95))} >700ms={100 * (h.frac_above(700) or 0):.1f}%")
    throttled = sum(s.get("c", {}).get("rex.frame.throttled", 0) for s in sessions)
    state_time = collections.Counter()
    for s in sessions:
        for key, ms in s.get("d", {}).items():
            if key.startswith("rex.window.time."):
                state_time[key.removeprefix("rex.window.time.")] += ms
    say(f"  throttled frames: {throttled}; time per window state (min): " + ", ".join(f"{k}={v / 60000:.1f}" for k, v in state_time.items()))

    # 6. Connects.
    say("\n# Connection attempts")
    outcomes = collections.Counter((rattr(e, "rex.device.form"), e["a"].get("rex.route"), e["a"].get("rex.connect.type"), e["a"].get("rex.connect.outcome"))
                                   for e in events if e["name"] == "rex.connection.attempt")
    for k, n in sorted(outcomes.items(), key=str):
        say(f"  form={k[0]} route={k[1]} type={k[2]} outcome={k[3]}: {n}")
    ct = merged("rex.connection.attempt.duration", lambda r: (rattr(r, "rex.device.form"), r["a"].get("rex.route"), r["a"].get("rex.connect.type")),
                lambda r: r["a"].get("rex.connect.outcome") == "ok")
    for k, h in sorted(ct.items(), key=str):
        say(f"  ok time form={k[0]} route={k[1]} type={k[2]}: n={h.n} p50={fmt(h.pct(.5))} p95={fmt(h.pct(.95))} ms")

    # 7. Disconnects.
    say("\n# Disconnects per connected hour, by cause")
    connected_h = sum(s.get("d", {}).get("rex.connection.connected_time", 0) for s in sessions) / 3.6e6
    causes = collections.Counter((rattr(e, "rex.device.form"), e["a"].get("rex.disconnect.cause"), e["a"].get("error.type"))
                                 for e in events if e["name"] == "rex.connection.close")
    for k, n in causes.most_common():
        rate = f"{n / connected_h:.2f}/h" if connected_h else "-"
        say(f"  form={k[0]} cause={k[1]} error={k[2]}: {n} ({rate})")
    short = [e for e in events if e["name"] == "rex.connection.close" and e.get("m", {}).get("lifetime", 99) < 1]
    say(f"  closes within 1 s of connecting: {len(short)}")

    # 8. Launch.
    say("\n# Launch milestones, ms after process start (median / p90)")
    launches = [e for e in events if e["name"] == "rex.app.launch"]
    by = collections.defaultdict(list)
    for e in launches:
        by[(rattr(e, "rex.build"), rattr(e, "rex.device.form"), e["a"].get("rex.launch.type"))].append(e.get("m", {}))
    for k, ms in sorted(by.items(), key=str):
        parts = []
        for key in ["first_frame", "network_ready", "tailscale_running", "connect_requested", "first_connected", "stall_total"]:
            vals = sorted(m[key] for m in ms if key in m)
            if vals:
                parts.append(f"{key}={statistics.median(vals):.0f}/{vals[min(len(vals) - 1, int(.9 * len(vals)))]:.0f}")
        say(f"  build={k[0]} form={k[1]} {k[2]} (n={len(ms)}): " + " ".join(parts))

    # 10. Exits. 11. Pending.
    say("\n# Previous process exit")
    exits = collections.Counter((rattr(e, "rex.device.form"), e["a"].get("rex.exit.reason"), e["a"].get("rex.exit.importance")) for e in events if e["name"] == "rex.process.exit")
    for k, n in exits.most_common():
        say(f"  form={k[0]} reason={k[1]} importance={k[2]}: {n}")
    say("\n# Pending connects (not finished by session end or the 20 s launch window)")
    pend = collections.Counter((rattr(e, "rex.device.form"), e["a"].get("rex.device.interactive"), e["a"].get("rex.device.doze"), e["a"].get("rex.app.foreground"))
                               for e in events if e["name"] == "rex.connection.attempt" and e["a"].get("rex.connect.outcome") == "pending")
    for k, n in pend.most_common():
        say(f"  form={k[0]} interactive={k[1]} doze={k[2]} foreground={k[3]}: {n}")
    dropped = sum(s.get("c", {}).get("rex.metrics.dropped", 0) for s in sessions)
    say(f"\nmetrics dropped: {dropped}")

    (out / "summary.txt").write_text("\n".join(lines) + "\n")
    print("\n".join(lines))
    if args.no_charts:
        return

    import matplotlib
    matplotlib.use("Agg")
    import matplotlib.pyplot as plt

    def save(fig, name):
        fig.tight_layout()
        fig.savefig(out / name, dpi=150)
        plt.close(fig)

    # Typing latency per build.
    if echo:
        fig, ax = plt.subplots(figsize=(8, 4))
        series = collections.defaultdict(dict)
        for (b, form, route, quiet), h in echo.items():
            merged_h = series[(form, route)].setdefault(b, Hist(h.layout))
            merged_h.counts = [x + y for x, y in zip(merged_h.counts, h.counts)]
            merged_h.n += h.n; merged_h.sum += h.sum
            merged_h.min = h.min if merged_h.min is None else min(merged_h.min, h.min)
            merged_h.max = h.max if merged_h.max is None else max(merged_h.max, h.max)
        for (form, route), per in series.items():
            xs = [b for b in builds if b in per]
            ax.plot(xs, [per[b].pct(.5) for b in xs], marker="o", label=f"{form}/{route} p50")
            ax.plot(xs, [per[b].pct(.95) for b in xs], marker="o", linestyle="--", label=f"{form}/{route} p95")
        ax.set_ylabel("ms"); ax.set_title("Typing latency (input to next paint)"); ax.legend(fontsize=7)
        save(fig, "01_typing_latency.png")

    # Frame wait by window state (the ChromeOS throttling question).
    if fw:
        fig, ax = plt.subplots(figsize=(9, 3 + 0.4 * len(fw)))
        keys = sorted(fw)
        bounds = LAYOUTS["ms_fine_v1"]
        grid = [[c / max(1, fw[k].n) for c in fw[k].counts] for k in keys]
        im = ax.imshow(grid, aspect="auto", cmap="viridis")
        ax.set_yticks(range(len(keys)), [f"{f}/{s}" for f, s in keys])
        ax.set_xticks(range(len(bounds) + 1), [f"≤{b}" for b in bounds] + [">5000"], rotation=60, fontsize=7)
        ax.set_title("Frame wait by window state (fraction of samples per bucket, ms)")
        fig.colorbar(im, ax=ax)
        save(fig, "05_frame_wait_by_state.png")

    # Jank per screen.
    if fd:
        fig, ax = plt.subplots(figsize=(8, 4))
        keys = [k for k in sorted(fd) if k[2] == "top_focused"] or sorted(fd)
        ax.bar([f"{f}/{s}" for f, s, _ in keys], [100 * (fd[k].frac_above(16) or 0) for k in keys])
        ax.set_ylabel("% frames > 16 ms"); ax.set_title("Slow frames per screen (focused window)")
        plt.setp(ax.get_xticklabels(), rotation=30, ha="right", fontsize=8)
        save(fig, "04_jank_per_screen.png")

    # Output latency phases.
    if out_h:
        fig, ax = plt.subplots(figsize=(8, 4))
        groups = sorted({(b, f) for b, f, _ in out_h}, key=lambda g: (builds.index(g[0]), g[1]))
        bottom = [0.0] * len(groups)
        for phase in ["decode", "queue", "draw", "present"]:
            vals = [(out_h[(b, f, phase)].sum / out_h[(b, f, phase)].n) if (b, f, phase) in out_h else 0 for b, f in groups]
            ax.bar([f"{b}\n{f}" for b, f in groups], vals, bottom=bottom, label=phase)
            bottom = [x + y for x, y in zip(bottom, vals)]
        ax.plot([f"{b}\n{f}" for b, f in groups], [out_h[(b, f, "total")].pct(.95) if (b, f, "total") in out_h else None for b, f in groups],
                "k^", label="total p95")
        ax.set_ylabel("ms"); ax.set_title("Output to screen (mean per phase)"); ax.legend(fontsize=8)
        save(fig, "03_output_latency.png")

    # Disconnect causes.
    if causes:
        fig, ax = plt.subplots(figsize=(8, 4))
        items = causes.most_common()
        ax.barh([f"{f}/{c}/{e}" for (f, c, e), _ in items], [n for _, n in items])
        ax.set_xlabel("closes"); ax.set_title(f"Disconnects by cause ({connected_h:.1f} connected hours)")
        save(fig, "07_disconnect_causes.png")

    print(f"\ncharts and summary written to {out}/")


if __name__ == "__main__":
    main()
