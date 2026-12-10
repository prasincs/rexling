# Rex iOS → Rexling parity backlog

Each entry is one behaviour from a Rex for iOS release, in Rexling's own words. The loop
(`parity/LOOP.md`) adds entries for untriaged items from `python3 parity/rex_ios.py pending`,
newest first, and works through `todo` entries in priority order.

Entry format (keep it; `rex_ios.py pending` finds triaged items by their `item <id>` tokens):

```
### RX-0001 · Short title in our words
- Rex: [iOS 1.0.1](https://www.superlogical.com/rex/changelog?platform=ios#ios-1.0.1) · item 0123456789ab (also item 9876543210fe)
- Area: connection | terminal | tabs/sessions | input | settings | tailscale | rendering | other
- Android: what the equivalent is here, or why it doesn't apply
- Value: high | medium | low (UX and speed rank higher) · Effort: S | M | L
- Status: todo | in-progress (branch) | preview (<key>, awaiting approval) | shipped (<commit>) | have (<where>) | skip (<reason>)
```

Statuses: `have` means Rexling already does this (say where); `skip` covers iOS-only items
(iPad taskbar, ProMotion, Quick Look, App Store pairing QR…), server-side changes, and anything
Rexling deliberately does differently.

<!-- entries below, newest Rex release first -->
