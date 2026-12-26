# <img src="rexling-android/app/src/main/res/drawable-nodpi/rexlink_dinosaur.png" alt="Rexling app icon" width="40" height="40" align="absmiddle"> Rexling, prasincs fork

An Android client for [Superlogical Rex](https://www.superlogical.com/rex), forked from
[shulhi/rexling](https://github.com/shulhi/rexling), tuned for Chromebooks and foldable phones
such as the Pixel 11 Pro Fold. This fork adds keyboard and mouse support, split panes that switch
fast on a big screen, faster connections, on-device diagnostics, and release builds you can
reproduce and verify yourself. Releases use the app id `io.imja.rexling`, so they install beside
upstream Rexling rather than replacing it.

<img src="docs/images/fork-hero.png" alt="Rexling, prasincs fork: keyboard and mouse input, faster reconnects, reproducible APK, pinned self-hosted updates" width="720">

## What this fork adds

- **Desktop terminal behavior on a Chromebook.** Ctrl and Alt shortcuts from hardware keyboards,
  modified Enter keys sent as real key events, Ctrl+Space as NUL, Ctrl+Shift+C and Ctrl+Shift+V.
  ChromeOS clipboard history (Launcher+V) pastes the item you pick.
- **Mouse and touchpad.** Drag to select, double click for a word, triple click for a line,
  Shift+click to extend, right click for Copy/Paste. Shift+drag selects in tmux or vim with mouse
  mode on. Touchpad and trackball scrolling move through scrollback.
- **Split panes.** A click focuses a pane when the button goes down. The pane shows its live
  mirror right away, without waiting for Rex. Keys typed during a switch go to the new pane.
- **Faster connections.** Cold first dial over built-in Tailscale: 5.5 s → under 0.4 s.
  Reconnects fire at their backoff deadline. Startup work moved off the main thread
  (Chromebook cold start to first frame: 353–444 ms → 289–298 ms).
- **Reproducible, verifiable releases.** One containerized build with pinned, checksummed
  toolchains. Two clean builds of a commit give a bit-identical signed APK, and CI blocks any
  release where they differ. Each release publishes a content digest that excludes the
  signature, so you can rebuild a tag and compare.
- **Screenshots checked in CI.** Every pull request renders the app on an emulator at Pixel Fold
  sizes and compares each screen with a baseline, so visual changes show up as diffs
  ([how it works](rexling-android/screenshots/README.md)).
- **Self-hosted updates.** A small Go update server, and a publisher that accepts only APKs
  signed with one pinned certificate and refuses rollbacks. Canary builds come with release notes
  and test results.
- **Profiling and diagnostics on the device.** Every build publishes symbols for Perfetto. Each
  request to Rex appears as a `Rexling.rpc.<method>` trace slice. Metrics store only durations,
  enums and counts, and nothing is uploaded.

Website: [nextdoorhacker.com/rexling](https://nextdoorhacker.com/rexling/). Full list, with measurements: [FORK.md](FORK.md). Changes by date: [CHANGELOG.md](CHANGELOG.md).

## Overview

Rexling is an unofficial native Android client for Superlogical Rex.
Access your terminal sessions from your phone, tablet or Chromebook, with touch controls
for everyday shell work, Neovim, Codex and Claude.

### Fold cover display

| Light · Keyboard open | Dark · Keyboard closed |
| :---: | :---: |
| <img src="docs/images/rexlink-android.png" alt="Codex in Rexling on the Fold cover display in light theme with the keyboard open" width="340"> | <img src="docs/images/rexlink-android-dark.png" alt="Codex in Rexling on the Fold cover display in dark theme with the keyboard closed" width="340"> |

### Unfolded portrait

The expanded sidebar shows sessions and tabs alongside the terminal.

| Light theme | Dark theme |
| :---: | :---: |
| <img src="docs/images/rexlink-android-unfolded-portrait-light.png" alt="Codex and the expanded sidebar on the unfolded Fold in portrait and light theme" width="340"> | <img src="docs/images/rexlink-android-unfolded-portrait-dark.png" alt="Codex and the expanded sidebar on the unfolded Fold in portrait and dark theme" width="340"> |

### Unfolded landscape

Three tiled panes with the sidebar collapsed to the icon rail.

| Light theme | Dark theme |
| :---: | :---: |
| <img src="docs/images/rexlink-android-unfolded-landscape-light.png" alt="Three terminal panes on the unfolded Fold in landscape and light theme" width="420"> | <img src="docs/images/rexlink-android-unfolded-landscape-dark.png" alt="Three terminal panes on the unfolded Fold in landscape and dark theme" width="420"> |

## Installation and build

Rexling supports **Android 10 or newer on 64-bit ARM devices**. You need a running
Rex server. Connect through your phone’s Tailscale VPN, optional built-in Tailscale,
or SSH.

### Install an APK

Download an APK from this fork's [GitHub Releases](https://github.com/prasincs/rexling/releases)
(tags `fork-*`), open it on your device, and allow installation when Android asks. Each release
includes a SHA-256 checksum, a build provenance attestation and a content digest
([verify a release](selfhost/README.md)). Open Rexling
and enter your Rex server’s private HTTPS URL or `ssh://user@host`. On Android 17+, allow local
network access when prompted.

### Build from source

Install Android Studio, the Android SDK/NDK, Rust, Go, Python and curl. Exact versions
and setup instructions are in [BUILDING.md](BUILDING.md).

```sh
git clone https://github.com/prasincs/rexling.git
cd rexling
./rexling-android/scripts/gradle.sh :app:shareRelease
```

To build the same container image that produces this fork's releases, and publish the APK to a
local update page, use `./selfhost/rebuild.sh` ([selfhost/README.md](selfhost/README.md)).

The build downloads the pinned native dependencies and produces an APK and
SHA-256 checksum in `rexling-android/dist/`. Open `rexling-android/` in Android
Studio to work on the app.

## Features (from upstream)

- **Connection options** — SSH with encrypted key storage or keyless Tailscale SSH,
  optional built-in Tailscale and custom Headscale control servers. [Connection setup](docs/connections.md)
- **Servers and sessions** — connect to multiple Rex servers, create and rename
  sessions, and restore your last session, tab and pane.
- **Tabs and panes** — put tabs at the bottom or in a sidebar. Create tabs with
  **+** in the sidebar or on medium and wide bottom layouts. Rename and reorder
  terminals, preview layouts, split right or below, and dock or float panes.
- **Foldables and tablets** — show up to four tiled panes at once on supported
  full-screen layouts. Floating panes can sit over tiled terminals on unfolded
  foldables.
- **Floating pane dock** — hold and drag the dock to move it. Tap it to open a
  pane or fan out a group. The dock shows the pane count and unread activity,
  and panes animate into and out of it.
- **Automatic pane takeover** — opening a pane takes control and resizes its
  terminal to fit your screen, letting terminal applications reflow their text.
- **Kitty graphics** — display terminal images through libghostty, including
  PNG/RGB/RGBA images, transparency and animation. Images restore with the
  terminal snapshot when reconnecting.
- **Keyboard and touch controls** — customize the keyboard toolbar and Ctrl
  shortcuts. Use the arrow joystick, navigation popup, function keys, and
  Neovim shortcuts in a wheel or grid.
- **File and image uploads** — attach files or paste images with upload progress
  and cancellation. Rex inserts the uploaded path into the destination terminal.
  Requires Rex API revision 11 or newer.
- **Port forwarding** — open remote TCP services in your phone’s browser, with
  automatic reconnection and background forwarding. Requires Rex API revision 14
  or newer.
- **Activity and notifications** — track working tasks, finished tasks and
  requests for attention. Unread dots identify tabs and floating panes with
  new activity, with optional background alerts.
- **Display options** — light, dark and system themes, a compact top bar that
  can follow the keyboard, immersive mode, program icons and frosted overlays.

See the [Android guide](rexling-android/README.md) for more details.

## Project status and license

Rexling is an independent, unofficial client maintained on a **best-effort basis**. This fork
is maintained separately from [shulhi/rexling](https://github.com/shulhi/rexling); report
problems with fork-only features here, not upstream.
Compatibility with future Rex versions and ongoing support are not guaranteed.
The app is provided **AS IS**, under the terms of the license.

Copyright 2026 Shulhi Sapli and contributors. Project code is licensed under
[Apache License 2.0](LICENSE). Third-party dependencies and assets retain their
own terms, listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
