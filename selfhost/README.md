# Self-hosted Rexling release pipeline

Builds, tests, verifies and signs the arm64 release APK in a container, publishes it with its
symbols into an [updatehost](../updatehost/README.md) channel (`selfhost/out/channel`, pinned to the
release certificate), and serves that with updatehost's Go server (a scratch image holding only the binary) bound to loopback or your
Tailscale address.

```sh
./selfhost/scripts/init-keystore.sh   # once: selfhost/keystore/ + selfhost/.env (0600)
./selfhost/rebuild.sh                 # pull, build, sign, restart, verify, print URL + SHA-256
```

`rebuild.sh` uses Docker/Podman Compose (`selfhost/compose.yml`) when available and Apple's
`container` CLI otherwise. Options: `NO_PULL=1`, `SYNC_UPSTREAM=1` (merges `shulhi/rexling` main),
`ALLOW_DIRTY=1`, `RUNTIME=compose|container`, `BUILDER_CPUS`, `BUILDER_MEMORY_GIB`.

## Pinned toolchain

All taken from upstream files, not guessed:

| Component | Version | Source |
| --- | --- | --- |
| JDK | Temurin 25.0.5.1+2 | BUILDING.md (JDK 25) |
| Android platform | `platforms;android-37` | `compileSdk = 37` |
| Build tools | 36.0.0 | BUILDING.md, `verify_apk.py` |
| NDK | 30.0.16248370 | `ndkVersion`, `ghostty-source.json` |
| Command-line tools | 23.0 (`apkanalyzer` for `verify_apk.py`) | latest stable |
| Rust | 1.93.0 + `aarch64-linux-android`, clippy | `rust-version = "1.93"` |
| Go | 1.27.1, `GOTOOLCHAIN=local` | `rexling-network/go.mod` |
| Zig 0.17.0, Ghostty source | sha256-pinned by upstream helper | `ghostty-source.json` |
| Gradle | 9.3.1 (wrapper, sha256-pinned) | `gradle-wrapper.properties` |
| Python | 3 (Debian trixie), stdlib only | no requirements files upstream |

The builder stage is `linux/amd64` because the Linux NDK is x86_64-only (on Apple Silicon it runs
under Rosetta). The hosting stage is the native architecture.

## Pipeline

1. `builder` (no secrets): `:app:testDebugUnitTest :app:lintRelease`, `test_jni.py`,
   `:app:assembleRelease`, `verify_apk.py --require-release` on `app-release.apk`, `:app:shareRelease`.
2. `signer`: the keystore and a minimal alias/password file (written to a private temp dir by
   `rebuild.sh`, removed on exit) arrive only as BuildKit secrets. `zipalign -P 16` +
   `apksigner` re-sign the shareRelease APK in a tmpfs, the certificate is checked against
   `SIGNING_CERT_SHA256`, `verify_apk.py --require-release` runs again on the final APK, the
   `.sha256` is rewritten in shareRelease's format, and `index.html` + `latest.json` are generated.
   Signing happens after Gradle, so passwords never reach Gradle intermediates or caches.
3. `symbols`: the R8 mapping and the unstripped native libraries (by ELF build ID) of the build.
4. On the host, `updatehost/publish.py release` checks the APK's signing certificate against the pin
   and the SHA-256 against the signer's metadata, then writes `latest.json`, `releases.json`,
   `releases/<commit>/` and `symbols/`. The server (`updatehost serve`, built by
   `updatehost/Containerfile`, separately and without secrets; uid 65534, read-only root, no capabilities)
   mounts that tree read-only; `selfhost/out/bin/` also gets macOS and Linux binaries; see updatehost's README for every path.

Profiling: build with `PROFILEABLE=1`, record with `updatehost/profile/capture.sh`, and name the
frames with `updatehost/profile/symbolize.py` against this server.

`SOURCE_DATE_EPOCH` defaults to the commit timestamp, so the version name is the commit's UTC date.

## Package ID and signing

`APP_ID` in `.env` defaults to `dev.shulhi.rex`. Android only upgrades an installed app if the new
APK has the same signing certificate, so an install of upstream's build (signed with its developer
key) cannot be upgraded by this one; uninstall it first, or set `APP_ID=dev.shulhi.rex.selfhosted`
to install side by side. The override is applied through `selfhost/gradle/selfhost.init.gradle`
without editing upstream build files.

The release key is a software PKCS#12 key (RSA 2048: RSA signatures are deterministic, so the signed
APK stays reproducible, and the store fits Apple `container` 1.5's ~4.4 KB limit on build secrets): apksigner needs a private key it can use, and
Secure Enclave keys never leave the enclave. se-sign is used for what it can do: signing the fork's
commits and, when the Mac is unlocked, an SSHSIG attestation of each served checksum
(`selfhost/out/<apk>.sha256.sig`):

```sh
# allowed_signers restricts the key to namespace "git", so verify against a one-line list:
printf 'rexling namespaces="rexling-apk" %s\n' "$(cat ~/.config/se-sign/git.pub)" > /tmp/rexling.signers
ssh-keygen -Y verify -f /tmp/rexling.signers -I rexling -n rexling-apk \
  -s <apk>.sha256.sig < <apk>.sha256
```

Back up `selfhost/keystore/` and `selfhost/.env` together. They are gitignored and kept out of the
build context by `.dockerignore`. `git clean -fdx` deletes them.

## Release and dev channels

| Channel | App | Built by | Key | Served at |
|---|---|---|---|---|
| release | `io.imja.rexling` | GitHub Actions (`.github/workflows/release.yml`, on a `fork-*` tag, after the reproducibility gate) | CI-only key (`init-ci-keystore.sh`) | `127.0.0.1:8089` |
| dev | `dev.shulhi.rex` | this Mac (`rebuild.sh`; `PREVIEW=1` canaries) | `selfhost/keystore` | `127.0.0.1:8088` |

The two apps install side by side; neither updates the other. Devices run the release app;
the dev app is for canaries and profiling.

`scripts/fetch-release.sh` publishes the newest GitHub release to the release channel after
checking its SHA-256, its build provenance attestation (`gh attestation verify`) and, through
`publish.py`, that it is signed by the certificate committed in `.github/release-signing-cert.pem`.
A LaunchAgent runs it daily at 07:20 (`launchd/io.imja.rexling.fetch-release.plist`; install and
run-now commands are in the file; log: `out/fetch-release.log`).

To check that CI built what the source says, rebuild a release locally and compare everything but
the signature: `scripts/verify-release.sh <tag>`.

## Reaching it from the phone

Leave `BIND_ADDR=127.0.0.1` and run `tailscale serve --bg --https=443 http://127.0.0.1:8080` on the
host, or set `BIND_ADDR` to the host's `100.x.y.z` address. With Compose,
`docker compose --profile tailscale up -d` runs a Tailscale sidecar instead (needs `TS_AUTHKEY`).

## Security audit

`./selfhost/scripts/security-audit.sh` runs a read-only audit with the Antigravity CLI on
Gemini 4 Argon and writes `selfhost/out/security-audit-<date>-<commit>.md`.
