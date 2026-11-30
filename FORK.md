# Rexling — prasincs fork

A fork of [shulhi/rexling](https://github.com/shulhi/rexling) with hardware-keyboard fixes,
faster startup and reconnects, on-device diagnostics and a reproducible, containerized release
build. Releases use the app id `io.imja.rexling`, so they install beside upstream Rexling rather
than updating it. Everything else (servers, Rex protocol, features) is upstream's.

## What's different

**Hardware keyboards** (Chromebooks, Bluetooth keyboards)
- Ctrl and Alt shortcuts are sent from hardware keyboards, including on ChromeOS, where the
  keyboard reports no character while Ctrl is held.
- Ctrl+Enter, Ctrl+Shift+Enter and other modified Enters reach the program as real key events,
  encoded for its keyboard mode (kitty protocol or `CSI 27;…~`), as Rex.app sends them.
- Ctrl+Space sends NUL (Emacs set-mark, tmux and readline bindings).
- Paste with Ctrl+Shift+V, Shift+Insert or a Paste key.

**Startup and connections**
- Network setup, font loading and the 2 MB program-tile catalog load off the main thread;
  native libraries preload together.
- Sessions waiting on built-in Tailscale reconnect as soon as it is running.
- Leaving and returning to the app no longer logs a spurious connect and drop: the paused state
  is published before panes are released.

**Diagnostics, local only**
- On-device metrics (`docs/metrics-design.md`): startup phases, typing and output latency by
  phase, frame timing and throttling, connection attempts and the cause of each disconnect.
  Durations, enums and counts only (no hosts, addresses, keys or terminal content) written to
  the app's own storage. Nothing is uploaded.
- `rexling-android/tools/metrics/chart.py` charts a pulled metrics file.

**Builds**
- `selfhost/`: a containerized build (pinned, checksummed toolchains) that runs the unit, lint
  and JNI tests, builds an arm64 + x86_64 APK, verifies it and signs it through BuildKit secret
  mounts, so the keystore never reaches an image layer. A bottom-up reproducibility check is
  included.
- libghostty-vt is built from its official release tarball with explicit version flags, so the
  build doesn't depend on (or panic over) the enclosing Git checkout's tags.
- Releases are built by GitHub Actions from a signed tag, with a build provenance attestation.
