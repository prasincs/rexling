# updatehost

A self-hosted update channel for one Android app: static files, a small Go server that serves only
an allowlist of paths read-only (standard library only, no third-party modules), and a
publisher that refuses any APK not signed with the channel's pinned certificate. It also serves the
build's symbols (R8 mapping, unstripped native libraries by ELF build ID) and symbolized Perfetto
profiles, so a trace recorded on a device can be named frame by frame without uploading anything
from the app.

Nothing here is specific to Rexling; `selfhost/rebuild.sh` is one caller.

```
updatehost/
  publish.py          init | release | symbols | trace | index   (Python 3 stdlib)
  go.mod, Containerfile   Go module (no requirements) and its build
  server/             `updatehost serve`: allowlisted paths, GET/HEAD only, files opened via os.Root
  profile/
    capture.sh        adb + on-device perfetto: record a trace, note the installed APK's SHA-256
    config.pbtx       sched, frames, atrace, logcat, CPU call stacks of the app
    symbolize.py      fetch that release's symbols by build ID, run traceconv, file the result
```

## Channel

```sh
python3 publish.py init    --state STATE --package com.example.app --cert-sha256 <64 hex> --title Example
python3 publish.py release --state STATE --apk app-release.apk --release-json release.json [--symbols DIR]
updatehost serve --dir STATE --listen 127.0.0.1:8088
tailscale serve --bg --https=443 http://127.0.0.1:8088      # optional: HTTPS on your tailnet, via the host
```

`release.json` needs `package`, `version_code`, `version_name` and the full 40-hex `commit`; it may
carry `sha256` (checked), `commit_date`, `built_at`, `abis`, `min_sdk`, `signing`.

`release` checks, in order, and changes nothing if any fails:

1. the package is the channel's;
2. the APK's v3 (else v2) signature block names exactly one signer, whose certificate SHA-256 is the
   pinned one (parsed from the APK itself, not taken from the metadata);
3. the SHA-256 matches `release.json` when it gives one;
4. `version_code` is not lower, and `commit_date` not older, than the current release's
   (`--allow-rollback` to override); a clean key already published with other bytes needs `--replace`.

Changing the pin is deliberate: `init` refuses to overwrite a different one.

### Canary

A `--variant preview` release is the canary: the page shows the newest one awaiting a decision in its
own card with a separate download, its notes and its eval, and whether it can be installed over
stable and back (same build number: yes, app data kept). `review` records that on the page:

```sh
python3 publish.py review --state STATE --key <commit>-preview --rx RX-0001 --eval eval.md
python3 publish.py review --state STATE --key <commit>-preview --status approved   # or declined
```

The eval is short Markdown (≤ 32 KB, same subset as notes). The decision is a person's; `review` only
records it. Decided canaries move to "Earlier canaries". Republishing a preview key drops its review.

### Server

`updatehost serve` refuses wildcard listen addresses (use loopback or one interface address; inside a
container, `--any-interface` with the port published on loopback). It speaks plain HTTP; for HTTPS
on a tailnet, the host's `tailscale serve` terminates TLS with a Tailscale certificate and proxies to
the loopback port, so the server needs no Tailscale code or node key of its own. The log has method,
path and status only, no client addresses.

In a container (`--any-interface`), the server listens on every interface of the container's own
network. With Apple `container` that network is a host-only vmnet: the LAN cannot reach it, but
other processes on the Mac and other containers can, whatever the published port says. Run the
binary directly with `--listen 127.0.0.1:PORT` if that matters.

`Containerfile` (context: this directory) runs `go vet` and the tests, then builds static binaries for
macOS and Linux (`--target bin`) and a scratch image holding only the binary (`--target image`). Go is
pinned by version and checksum. The build, and Rexling's `selfhost/rebuild.sh`, refuse a `go.mod`
with requirements: the server stays standard library only.

### Served tree

`<key>` is the full 40-hex commit SHA of a clean build, or `<commit>-dirty` / `-profileable` / `-preview`
(`release --variant`). A clean key is published once and served `immutable`; a variant key can be
republished and is served `no-cache`, and never touches the clean release of that commit.

| Path | Contents | Cache |
|---|---|---|
| `latest.json` | the current release | no-cache |
| `releases.json` | every release, newest first, plus the pinned certificate | no-cache |
| `<apk>`, `<apk>.sha256` | current APK at the root | no-cache |
| `releases/<key>/<apk>`, `.sha256`, `release.json` | every release by full commit SHA | immutable |
| `symbols/<key>/mapping.txt` | R8 mapping | immutable |
| `symbols/by-id/<pg_map_id>.txt` | the same mapping, by the id R8 writes into the APK | immutable |
| `symbols/<key>/native-debug-symbols.zip` | unstripped `.so` per ABI (Play Console layout) | immutable |
| `symbols/<key>/build-ids.txt` | `<abi> <lib> <elf-build-id>` | immutable |
| `symbols/native/<build-id>/<lib>.so` | one unstripped library by ELF build ID | immutable |
| `traces/<key>/<name>.perfetto-trace` | symbolized traces of that release | no-cache |

Everything else is 404, including `channel.json` and directory listings.

### `latest.json` (schema 1)

```json
{ "schema": 1, "package": "com.example.app", "version_code": 179, "version_name": "2026.12.02",
  "commit": "<40 hex>", "url": "releases/<key>/<apk>", "apk": "<apk>",
  "sha256": "<64 hex>", "bytes": 68020149, "signing_cert_sha256": "<64 hex>",
  "abis": ["arm64-v8a"], "min_sdk": 28, "published_at": "…Z" }
```

A client updates when `commit` differs from its own and `version_code` is not lower, then before
installing checks: the download's SHA-256 equals `sha256`; `signing_cert_sha256` equals the
certificate of the running app; and the downloaded APK's signer
(`PackageManager.getPackageArchiveInfo(..., GET_SIGNING_CERTIFICATES)`) is that same certificate.
Android's installer enforces the last one too.

## Profiles

```sh
# on the machine with adb (needs a profileable build for CPU call stacks)
profile/capture.sh -p com.example.app -d 20 --launch -o startup.perfetto-trace
# anywhere with Perfetto's traceconv and access to the channel
profile/symbolize.py --trace startup.perfetto-trace --server http://127.0.0.1:8088/
# on the channel host: file it under traces/<key>/
profile/symbolize.py --trace startup.perfetto-trace --state STATE --publish-state STATE
```

`traceconv` is pinned to Perfetto v59.1 from github.com/google/perfetto/releases (SHA-256 of the
release zips: mac-arm64 `91b2cb63c706526a2c067c219115f9f044fa8467459868757bae15c97906037f`,
linux-amd64 `7deb8c2572c6ae7ec80cd719d388041079827b0c44a1659694d5d88faa4f501e`, linux-arm64
`8f59e2cf7197c8de388ab4765a650eaf1774a405b1753c54a9741910b6f11350`). Rexling keeps it in
`selfhost/out/tools/perfetto-v59.1/bin/`; point `--traceconv` or `$TRACECONV` there.

`capture.sh` writes `T.perfetto-trace.json` next to the trace: package, installed APK SHA-256,
version, device model, Android release, profileable or not. No serials, hostnames or addresses.
`symbolize.py` matches the APK SHA-256 against `releases.json` to find the commit, fetches its R8
map and each native library by build ID into `~/.cache/updatehost/symbols/`, then appends
`traceconv symbolize` and `traceconv deobfuscate` output to the trace.

The server has no upload path. Traces reach the channel host by whatever you already use between
your machines (for example `tailscale file cp`), and `--publish-state` files them there.
