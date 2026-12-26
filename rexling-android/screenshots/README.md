# Emulator screenshots

CI renders the app's workspace on an Android emulator and compares each screenshot with a
committed baseline. A visual change, intended or not, shows up in the PR as a side-by-side diff.

The screens are drawn from fixed sample terminal content in the test, so no Rex server is
involved, and the same commit gives the same pixels on every run.

## What is captured

Sizes follow a Pixel Fold. Each screen comes in light and dark.

| Screenshot | Screen | Size (dp) |
| --- | --- | --- |
| `unfolded-three-panes-*` | Unfolded, landscape: tab bar and three split panes, left pane focused | 840 × 700 |
| `unfolded-portrait-sidebar-*` | Unfolded, portrait: sidebar with tab titles beside two stacked panes | 700 × 840 |
| `cover-single-pane-*` | Cover display: one terminal pane | 412 × 780 |
| `cover-quick-actions-*` | Cover display: the quick actions drawer open over the terminal | app area of a 412 × 820 screen |

Baselines live in [`baseline/`](baseline/).

The quick actions drawer opens in its own dialog window, which a capture of the test's view
can't include. `run_screenshots.sh` therefore runs those two tests in a second pass, with the
display resized to the cover's size (`wm size 515x1025`), and captures the screen, cropped to the
app's area so the status bar and the emulator's taskbar are left out. System UI demo mode is on
as well, so nothing on screen depends on the time. On the large display the two tests skip themselves.

The sidebar and quick actions scenes render with glass effects off (the app's Appearance >
Glass effects setting): their lens and blur shaders crashed the CI emulator's software renderer
in about half the runs.

## How it works

| Piece | Path | Role |
| --- | --- | --- |
| Test | `app/src/androidTest/java/dev/shulhi/rex/WorkspaceScreenshotTest.kt` | Composes each screen from sample frames and saves `<name>.png` to the app's external files dir |
| Test hook | `RexConnection.showPaneFramesForTest` | Feeds fixed frames to split panes without a server |
| APK build | `selfhost/Dockerfile`, target `uitest` | Debug app and test APKs, built with the release toolchain; no secrets |
| Runner | `scripts/run_screenshots.sh` | Installs both APKs on a running emulator, runs the test, pulls the PNGs |
| Compare | `scripts/compare_screenshots.py` | Compares PNGs with `baseline/` and writes diffs and a summary |
| Workflow | `.github/workflows/screenshots.yml` | Runs all of the above on GitHub Actions |

The workflow runs on pull requests that touch `rexling-android/`, `rexling-core/`,
`rexling-network/`, `selfhost/Dockerfile` or the workflow itself, and on manual dispatch
(Actions → Emulator screenshots → Run workflow). A run takes about 15 minutes.

Emulator setup:
- API 34, `google_apis`, x86_64, with the `pixel_tablet` profile.
- Software rendering (`swangle_indirect`: ANGLE on SwiftShader), animations off. The older
  `swiftshader_indirect` renderer crashed the emulator during the sidebar scene in about half the runs.
- Density forced to 200, so captures are 1.25 px per dp.
- Baselines are only comparable with this exact setup.

## Reading a result

The job summary has a table with one row per screenshot:

- **same**: matches its baseline within tolerance.
- **changed**: differs. `diff/<name>.png` in the artifact shows the baseline, the new shot and
  the changed pixels in red. The job fails.
- **new**: no baseline yet. The shot is in `new/`. The job passes.
- **missing**: a baseline has no matching screenshot, for example after renaming a test. The
  job fails.

Tolerance: a pixel counts as changed when any color channel differs by more than 16. A shot fails
when more than 0.1% of its pixels change. Back-to-back runs have matched their baselines exactly,
so the tolerance only absorbs rounding.

Everything is uploaded as the artifact `screenshots-<commit>`: the PNGs, `instrument.txt` (test
output), `logcat.txt`, and `compare/` (summary, `diff/`, `new/`).

## Updating baselines

When a change to the UI is intended:

1. Open the failed run, download `screenshots-<commit>`, and check every shot in `diff/`.
2. Copy the new PNGs from `screenshots/` in the artifact into `rexling-android/screenshots/baseline/`.
3. Commit them in the same PR. The next run should report `same` for every screenshot.

Take baselines only from CI runs, never from a local emulator: a different GPU, image or density
renders different pixels.

## Adding a screen

1. In `WorkspaceScreenshotTest`, write a scene function. Build frames with `frame(...)` and the
   sample content helpers, compose the screen inside a node tagged `"Screenshot"` at a fixed
   `Modifier.size(...)`, advance the clock, then call `save(name)`.
2. Add `@Test` functions for the light and dark variants.
3. Push. The first run reports the new shots as `new`. Check them in the artifact, then commit
   them to `baseline/`.

Guidelines:
- Keep sample content short enough to fit the pane. The cover display fits about 44 columns.
- Use explicit ARGB colors for cells. `-1` is white, not "default".
- Use no real hosts, addresses, keys or personal data in sample content.
- Anything time-based must come from the test's clock (`ui.mainClock`), so shots stay deterministic.

## Running it locally

You need Docker and an Android emulator.

```sh
# x86_64 emulator (Linux/Intel); on Apple Silicon add --build-arg UITEST_ABIS=arm64-v8a
docker buildx build -f selfhost/Dockerfile --target uitest --output type=local,dest=out/uitest .
# start an emulator (API 34 recommended), then:
sh rexling-android/scripts/run_screenshots.sh out/uitest out/screenshots
pip install pillow
python3 rexling-android/scripts/compare_screenshots.py rexling-android/screenshots/baseline out/screenshots out/compare
```

Local shots are for checking layout only. Expect them to differ from the CI baselines.
