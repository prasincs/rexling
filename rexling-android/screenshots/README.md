# Emulator screenshots

`.github/workflows/screenshots.yml` renders the workspace on an x86_64 Android emulator from fixed
sample frames (no Rex server) and compares the PNGs with `baseline/`.

- Test: `app/src/androidTest/java/dev/shulhi/rex/WorkspaceScreenshotTest.kt`. Sizes follow a
  Pixel Fold: unfolded inner display in landscape, and the cover display.
- Emulator: API 34 `google_apis` x86_64, `pixel_tablet` profile, density 200, animations off.
  Baselines are only comparable with that setup.
- A run uploads `screenshots-<sha>`: the PNGs, `diff/` (baseline | new | changes in red) and
  `new/` for shots without a baseline.
- To adopt new or intended changes: download the artifact and copy its PNGs into `baseline/`.
- Tolerance: a pixel counts as changed if a channel differs by more than 16; a shot fails if more
  than 0.1% of its pixels change (`scripts/compare_screenshots.py`).
