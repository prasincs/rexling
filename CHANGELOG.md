# Rexling changelog

Newest first. Each `## ` section is one release; the self-hosted update page shows the newest one
as "What's new". Write for people using the app, in Rexling's own words.

## 2026-12-07 — Faster reconnects

- Reconnecting after the Chromebook or phone wakes is quicker: Rexling nudges its built-in
  Tailscale only after you have been away for at least 30 seconds, and only when the network
  actually changed, so a quick app switch no longer restarts the connection.
- The first connection to a host warms the Tailscale path with a short ping, so the first dial
  no longer waits several seconds for a relay handshake.
- A retry that races an in-flight connection no longer starts a second one.
- Self-hosted builds serve their symbols, so crash reports and profiles can be named frame by
  frame.
