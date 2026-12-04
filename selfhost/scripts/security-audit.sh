#!/bin/sh
# Read-only security audit of this fork by the Antigravity CLI (agy) on Gemini 4 Argon.
# Needs a signed-in agy (run `agy` once interactively). Writes selfhost/out/security-audit-<date>.md.
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
OUT="$ROOT/selfhost/out"
MODEL=${AUDIT_MODEL:-gemini-4-argon-high}
mkdir -p "$OUT"
report="$OUT/security-audit-$(date -u +%Y%m%d)-$(git -C "$ROOT" rev-parse --short=10 HEAD).md"

PROMPT=$(cat <<'EOF'
You are performing a security audit of this repository: Rexling, an unofficial Android client for
the Rex terminal server (Kotlin/Compose app in rexling-android/, Rust JNI core in rexling-core/,
Go SSH + embedded Tailscale module in rexling-network/), plus a self-hosted build/hosting pipeline
in selfhost/. This is read-only: do not modify, create or delete any file, and do not run builds,
network requests or the app. Reading files and running read-only commands (grep, git log) is fine.

Cover at least:
1. Network trust: TLS certificate validation, hostname checks, any trust-all managers, SSH host key
   verification and known-hosts handling, Tailscale auth key / state storage, reconnect logic that
   could resend input.
2. Secrets on device: where server URLs, tokens, passwords, SSH private keys and Tailscale state are
   stored (SharedPreferences, files, Keystore), backup/extraction rules (allowBackup,
   dataExtractionRules), logging of secrets, clipboard exposure.
3. Android surface: exported activities/services/receivers/providers, intent filters and deep links,
   PendingIntent mutability, file upload paths and content URIs, notification contents.
4. Native code: JNI boundary (lifetimes, handle validation, panics across FFI, unsafe blocks),
   parsing of server-controlled data (VT streams, OSC 8 links, kitty graphics, upload responses,
   protocol frames) for memory safety, unbounded allocation and path traversal.
5. Terminal-specific risks: escape sequences that can open links, write the clipboard (OSC 52),
   spoof UI, or trigger actions without user confirmation.
6. Supply chain: pinned/verified downloads in rexling-core/scripts/build_native.py and
   rexling-core/native/ghostty-source.json, Gradle wrapper checksum, Cargo.lock/go.sum use,
   tarball extraction safety.
7. selfhost/: whether the keystore or passwords can end up in an image layer, build cache or log;
   BuildKit secret handling in selfhost/Dockerfile and selfhost/scripts/container-sign.sh;
   init-keystore.sh file permissions and password handling; server routes, headers and exposure in
   updatehost/server/*.go, updatehost/publish.py, selfhost/compose.yml and selfhost/rebuild.sh.

Output Markdown only. Start with a short summary table (severity, title, location). Then, for each
finding: severity (critical/high/medium/low/info), confidence (confirmed/likely/speculative),
file:line references you actually opened, the concrete attack scenario (who controls what input),
and a specific fix. Do not report a finding you cannot tie to code you read; say "not found" for
areas you checked and found clean, and list anything you could not assess.
EOF
)

echo "Auditing $(git -C "$ROOT" rev-parse --short=10 HEAD) with agy --model $MODEL -> $report"
cd "$ROOT"
agy --print "$PROMPT" --model "$MODEL" --mode plan --output-format text --print-timeout 0 > "$report"
echo "Report: $report"
