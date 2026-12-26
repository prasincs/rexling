# Rexling — prasincs fork

A fork of [shulhi/rexling](https://github.com/shulhi/rexling) with hardware-keyboard fixes,
faster startup and reconnects, on-device diagnostics and a reproducible, containerized release
build. Releases use the app id `io.imja.rexling`, so they install beside upstream Rexling rather
than updating it. Everything else (servers, Rex protocol, features) is upstream's.

## Highlights

- **Works like a desktop terminal on a Chromebook.** Ctrl/Alt shortcuts, modified Enters, mouse and
  touchpad selection, right-click Copy/Paste, Ctrl+Shift+C / Ctrl+Shift+V.
- **Faster to connect and reconnect** over built-in Tailscale: the path is warmed on first dial,
  resume only nudges the network after a real change, and retries never race each other.
- **A build you can check.** One containerized build with pinned, checksummed toolchains; the
  signing key only enters through BuildKit secret mounts; two clean builds of one commit produce
  a bit-identical signed APK, checked layer by layer, and CI gates every release on it.
- **Self-hosted updates with a pinned certificate.** A small Go server and a publisher that refuses
  any APK not signed by the pinned key, keeps every release by full commit SHA, and blocks rollbacks.
- **Canary builds with evals.** Preview builds get their own download next to stable, install over
  it and back without losing data, and carry their test results and a merge recommendation.
- **Profiling without guesswork.** Every build publishes its R8 map and unstripped native libraries
  by ELF build ID, so a Perfetto trace from a device symbolizes against the exact build.
- **Diagnostics stay on the device.** Durations, enums and counts only; nothing is uploaded.

## What's different

**Hardware keyboards** (Chromebooks, Bluetooth keyboards)
- Ctrl and Alt shortcuts are sent from hardware keyboards, including on ChromeOS, where the
  keyboard reports no character while Ctrl is held.
- Ctrl+Enter, Ctrl+Shift+Enter and other modified Enters reach the program as real key events,
  encoded for its keyboard mode (kitty protocol or `CSI 27;…~`), as Rex.app sends them.
- Ctrl+Space sends NUL (Emacs set-mark, tmux and readline bindings).
- Paste with Ctrl+Shift+V, Shift+Insert or a Paste key.
- Copy the selection with Ctrl+Shift+C, Ctrl+Insert or a Copy key; Esc clears it. Ctrl+Shift+C is
  never sent to the program, so it cannot send ^C by accident.
- ChromeOS clipboard history (Launcher+V) pastes the item you pick. ChromeOS sends that paste as
  a synthetic Ctrl+V, which used to reach the program as ^V (Claude Code reads it as "paste an
  image"). A Ctrl+V typed on a real keyboard still sends ^V.

**Mouse and touchpad** (Chromebooks, external mice)
- Drag to select. Double click selects a word, triple click a line, Shift+click extends the
  selection. Copy/Paste appears when the drag ends.
- Right click inside a selection opens Copy/Paste; elsewhere it selects the word under the pointer.
- Programs with mouse reporting on (tmux `mouse on`, vim `mouse=a`) get the clicks; hold Shift
  and drag to select in Rexling instead (the first plain drag shows this hint).
- In split panes, the first click on another pane focuses it; select from the next press. The
  focused pane selects at once, before Rex has switched its stream to it.
- A mouse drag with a button held selects rather than scrolling or swiping panes: scroll with the
  wheel, the touchpad's two-finger scroll or a trackball, swipe panes by touch. Buttonless drags
  (two-finger touchpad scrolls, trackball scroll emulation) scroll scrollback, and partial wheel
  steps add up.
- Selection covers the visible screen; scroll first to select older output.
- Touch is unchanged: long press selects a word, then drag the handles.

**Split-pane switching**
- A mouse click focuses a pane when the button goes down, not when it comes up.
- A pane that split view already mirrors is shown and acknowledged right away. The view and focus
  round trips to Rex follow afterwards, and focus-in is sent without waiting for its reply.
  Confirm to first frame went from ~230 ms to ~11 ms (p50) on a Chromebook.
- Keys typed during a switch are held and sent to the new pane, not dropped.
- Built-in Tailscale pings every server once it is running, so switching to a pane on another
  server for the first time no longer waits for a cold path.

**Startup and connections**
- Network setup, font loading and the 2 MB program-tile catalog load off the main thread;
  native libraries preload together. Chromebook cold start to first frame: 353–444 ms → 289–298 ms.
- Sessions waiting on built-in Tailscale reconnect as soon as it is running (status polled every
  300 ms while it starts): first server connected ~1.4 s → ~0.2 s in half of Pixel cold starts.
- First dial to a host warms the Tailscale path with a disco ping (held at most 500 ms): a cold
  first dial that lost its handshake to a still-connecting DERP region took 5.5 s; now ≤ 0.39 s.
- On resume, built-in Tailscale is nudged only after 30 s or more away and only on a real network
  change.
- A retry no longer starts a second connection while one is in flight, and reconnects fire at the
  backoff deadline instead of the next 1 s tick (a 1 s backoff used to redial after ~2.1 s).
- Leaving and returning to the app no longer logs a spurious connect and drop: the paused state
  is published before panes are released.

**Diagnostics, local only**
- On-device metrics (`docs/metrics-design.md`): startup phases, typing and output latency by
  phase, frame timing and throttling, connection attempts and the cause of each disconnect.
  Durations, enums and counts only (no hosts, addresses, keys or terminal content) written to
  the app's own storage. Nothing is uploaded.
- `rexling-android/tools/metrics/chart.py` charts a pulled metrics file.
- Perfetto traces show each request to Rex as a `Rexling.rpc.<method>` async slice next to the
  app's frames. `logcat -s RexPane` times each pane switch: border, confirmation and first frame
  from the click, each engine step, and each request's send and answer times.
- Requires Android 10 (API 29), for those trace APIs, the font fallback chain and the framework
  timing APIs used by the metrics.

**Development loop**
- `NO_PULL=1 ./selfhost/rebuild.sh`: one command builds a clean snapshot, runs the tests, signs,
  and publishes the APK and its symbols to the local update page. `PREVIEW=1` makes it a canary
  with notes and an eval; `PROFILEABLE=1` a CPU-traceable release.
- Canaries share the package and build number with stable, so `adb install -r` switches a test
  device either way without losing data.
- `parity/`: a daily loop that triages Rex for iOS release notes, implements one item as a canary
  and waits for approval before anything is merged.
- Emulator screenshots in CI (`.github/workflows/screenshots.yml`): every pull request that
  touches the app renders the workspace on an x86_64 emulator at Pixel Fold sizes (unfolded with
  split panes or the sidebar, and the cover display with and without the quick actions drawer),
  light and dark, from fixed sample frames with no Rex server. Each PNG is compared with a
  committed baseline; changes fail the job and come with side-by-side diffs. Fresh emulator
  boots reproduce the baselines pixel for pixel. Details: `rexling-android/screenshots/README.md`.
- Weekly upstream sync: a scheduled job merges shulhi/rexling into a `sync/upstream-<date>`
  branch, builds and tests it on an AWS spot instance, reports where upstream overlaps fork work
  and what to re-measure, and opens a pull request. It never pushes `main`.

**Builds and supply chain**
- `selfhost/`: a containerized build (pinned, checksummed JDK, SDK, NDK, Go, Rust, Zig) that runs
  the unit, lint and JNI tests, builds an arm64 + x86_64 APK, verifies it, and signs it through
  BuildKit secret mounts, so the keystore never reaches an image layer or the image history.
- Builds come from a clean snapshot of the commit, not the working tree; uncommitted builds are
  labelled `-modified` and published under their own key. `SOURCE_DATE_EPOCH` is the commit time.
- Reproducibility check (`selfhost/scripts/repro-check.sh`): two clean builds of one commit, the
  second with a different timezone, umask, locale and parallelism and every dependency
  re-downloaded, compared level by level from inputs to the signed APK. Last run (2026-12-13):
  the signed APK is bit-identical, and so is every level below it: the Go, Zig and Rust libraries
  with and without debug info, R8 output, resources and ART profiles. The only difference is the
  unsigned APK's encrypted dependency block, which the Android Gradle plugin adds and apksigner
  drops. Zig is pinned to one CPU on Linux for this: it numbers anonymous symbols by compiler
  thread, and lld's build ID hashes them.
- Builds on different machines are compared without the signature: `apk_content_digest.py`
  hashes every file in the APK (name, compression, bytes, order) and leaves out the signing block,
  so CI's release (release key, x86_64) and a local rebuild (development key, arm64) of the same
  commit and app id must give the same digest. Releases publish it as `<apk>.content-sha256`;
  `selfhost/scripts/verify-release.sh <tag>` downloads a release, rebuilds the tag and compares.
- CI runs the same check (`.github/workflows/repro.yml`) on an x86_64 runner before every release,
  weekly and when the build changes; a release is not published unless the signed APK is identical.
- libghostty-vt is built from its official release tarball with explicit version flags, so the
  build doesn't depend on (or panic over) the enclosing Git checkout's tags. Intermittent Zig
  compiler crashes on cold caches are retried.
- Commits are signed; each APK's checksum can be signed too. The GitHub Actions release workflow
  builds from a signed tag with a build provenance attestation.

**Updates, canaries and profiling** (`updatehost/`)
- `publish.py` checks every v2/v3 signature block against the pinned certificate, refuses older
  versions and commit dates, keeps each release at `releases/<full commit SHA>/`, and writes the
  page, `latest.json` and `releases.json` atomically under a lock.
- `updatehost serve`: a Go server with no dependencies beyond the standard library (tailnet HTTPS
  comes from the host's `tailscale serve`) that serves an allowlist of paths, GET/HEAD only, through
  `os.Root`, refuses wildcard listen addresses and logs no client addresses.
- Canary: a preview build gets its own card on the page with notes, an eval (tests, measurements,
  suggestions, recommendation) and a decision status. Same package and build number as stable,
  so switching either way keeps app data.
- Symbols per build: R8 mapping (also by `pg_map_id`) and unstripped `.so` by ELF build ID.
  `profile/capture.sh` records a Perfetto trace over adb; `profile/symbolize.py` finds the build
  by APK SHA-256, fetches its symbols and runs `traceconv` (pinned by checksum).
