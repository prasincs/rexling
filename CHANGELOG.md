# Rexling changelog

<!-- Newest first; one `## <date>` section per release (the update page shows the newest).
One line per change: the fact, then the Rex feature it follows, if any:
- <what changed>. [Rex iOS <version>](https://www.superlogical.com/rex/changelog?platform=ios#ios-<version>)
No explanations, no adjectives. -->

## 2026-12-26

- Merged upstream builds 180–193.
- Background keep-alive keeps the connection when the app pauses while connected.
- CI renders the workspace on an emulator at Pixel Fold sizes and compares the screenshots with baselines.

## 2026-12-22

- Touchpad two-finger scrolling and trackball scrolling move through scrollback in shells and other programs without mouse reporting, instead of selecting text.
- Slow wheel, trackball and touchpad scrolling adds up partial steps instead of dropping them.

## 2026-12-15

- Requires Android 10 (API 29) or newer.
- ChromeOS clipboard history (Launcher+V) pastes the chosen item instead of sending Ctrl+V.

## 2026-12-13

- Mouse and touchpad: drag selects text, double click selects a word, triple click a line, Shift+click extends, right click opens Copy/Paste.
- Ctrl+Shift+C, Ctrl+Insert and the Copy key copy the selection; Esc clears it.
- In programs with mouse reporting on (tmux, vim), Shift+drag selects; the first plain drag says so.
- Split panes: the focused pane selects and copies at once, without waiting for Rex to switch to it.
- Split panes: a mouse click focuses on press; the switch shows from the pane's live mirror before Rex's round trips; keys typed during a switch go to the new pane.
- Built-in Tailscale pings every server once it is running; the first connection to each still waits up to 500 ms for its ping.
- Perfetto traces show each request to Rex as a `Rexling.rpc.<method>` slice.

## 2026-12-07

- Built-in Tailscale is nudged on resume only after ≥30 s away and only on a real network change.
- First dial to a host warms the Tailscale path with a disco ping (≤500 ms hold).
- A retry no longer starts a second connection while one is in flight.
- Symbols (R8 map, unstripped native libraries) are served per build.
