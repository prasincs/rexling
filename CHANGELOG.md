# Rexling changelog

<!-- Newest first; one `## <date>` section per release (the update page shows the newest).
One line per change: the fact, then the Rex feature it follows, if any:
- <what changed>. [Rex iOS <version>](https://www.superlogical.com/rex/changelog?platform=ios#ios-<version>)
No explanations, no adjectives. -->

## 2026-12-15

- Requires Android 10 (API 29) or newer.

## 2026-12-07

- Built-in Tailscale is nudged on resume only after ≥30 s away and only on a real network change.
- First dial to a host warms the Tailscale path with a disco ping (≤500 ms hold).
- A retry no longer starts a second connection while one is in flight.
- Symbols (R8 map, unstripped native libraries) are served per build.
