# syntax=docker/dockerfile:1.7
#
# Rexling self-hosted release pipeline.
#
#   toolchain  pinned JDK, Android SDK/NDK, Rust, Go (native arch; x86_64-only NDK tools via Rosetta on arm64)
#   builder    unit tests, lint, JNI smoke test, release build, verify_apk.py, shareRelease
#   signer     re-signs the APK with the release keystore from BuildKit secrets, verifies, writes the page
#   dist       just the served files (for `--output type=local`)
#   symbols    R8 mapping and unstripped native libraries (for `--output type=local`)
#
# rebuild.sh publishes dist + symbols into an updatehost channel (updatehost/publish.py) and serves
# it with the updatehost server (updatehost/Containerfile, built separately and without secrets).
#
# Keep this file small: Apple container 1.5 sends the Dockerfile and the build secrets in one
# request and drops the build ("Stream unexpectedly closed") above roughly 14 KB together.
#
# Every version below comes from BUILDING.md, rexling-android/app/build.gradle.kts,
# rexling-core/Cargo.toml (rust-version), rexling-network/go.mod and the Gradle wrapper.
# Build context is the repository root; see selfhost/README.md.

ARG BUILDER_IMAGE=debian:trixie-slim@sha256:8aa5a7bf5a1955bddbe7d74fcdd0b91ab30e74362a8b73af672b0481b35b44a0

############################################################################################
# Native architecture of the build machine: arm64 on Apple Silicon, amd64 on x86 Linux. The Linux
# NDK, build-tools and Gradle's aapt2 are x86_64-only; on arm64 they run through Rosetta's binfmt
# with amd64 glibc from Debian multiarch. Running the whole stage as amd64 does not work: Zig's
# x86_64 binary fails under Rosetta ("bss_size overflow").
FROM --platform=$BUILDPLATFORM ${BUILDER_IMAGE} AS toolchain
ARG BUILDARCH

# JDK 25 (BUILDING.md: "JDK 25"; Temurin build resolved from Adoptium, checksums from the release).
ARG JDK_VERSION=25.0.5.1_2
ARG JDK_SHA256_AMD64=760f91b22c3efc9bd1b64ff950598231be82928cc807e30691a0e7a2995a62c0
ARG JDK_SHA256_ARM64=c37879e0d08eeb1baa69fcbb7758cd455b7b1c0ceab1e2a136ccb1713c530984
# Android command-line tools 23.0 (Java; provides sdkmanager and the apkanalyzer used by verify_apk.py).
ARG CMDLINE_TOOLS_URL=https://dl.google.com/android/repository/commandlinetools-linux-16111833_latest.zip
ARG CMDLINE_TOOLS_SHA256=0877a1d048fe4a24efe2eff536ca4223f7adeb58648bb81909d33c446918cfa8
# BUILDING.md / app/build.gradle.kts: compileSdk 37, build-tools 36.0.0, ndkVersion 30.0.16248370.
ARG ANDROID_PLATFORM=platforms;android-37
ARG ANDROID_BUILD_TOOLS=36.0.0
ARG ANDROID_NDK_VERSION=30.0.16248370
# rexling-core/Cargo.toml: rust-version = "1.93" (no rust-toolchain file upstream).
ARG RUSTUP_VERSION=1.29.3
ARG RUSTUP_SHA256_AMD64=b1c8cb14e30889e7e2999e6b69e62d9e9b9ffc0f4df8180564d306d9680e6c55
ARG RUSTUP_SHA256_ARM64=9f608c142e0e38a78957d0661ba1dfaf0b6fb37184cfaa4b9a0aa57af6184282
ARG RUST_VERSION=1.93.0
# rexling-network/go.mod: go 1.27.1.
ARG GO_VERSION=1.27.1
ARG GO_SHA256_AMD64=63d339f0da5ab53635a56f2490a7984dfe12dfcff22ad749f63edaf590168445
ARG GO_SHA256_ARM64=3450b45a3f9ee8568792736a5c5e70a1f2e9b36c35a8f74958c03e51d7d92bec

ENV JAVA_HOME=/opt/jdk \
    ANDROID_HOME=/opt/android-sdk \
    ANDROID_NDK_HOME=/opt/android-sdk/ndk/${ANDROID_NDK_VERSION} \
    RUSTUP_HOME=/opt/rustup \
    CARGO_HOME=/opt/cargo \
    GOTOOLCHAIN=local \
    GOMODCACHE=/cache/go/mod \
    GOCACHE=/cache/go/build \
    GRADLE_USER_HOME=/cache/gradle \
    BUILD_TOOLS=/opt/android-sdk/build-tools/${ANDROID_BUILD_TOOLS} \
    PATH=/opt/jdk/bin:/opt/cargo/bin:/usr/local/go/bin:/opt/android-sdk/cmdline-tools/latest/bin:/opt/android-sdk/build-tools/${ANDROID_BUILD_TOOLS}:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \
    LANG=C.UTF-8

# Python 3 (stdlib only: no requirements files upstream), git (Gradle stamps the revision),
# curl (native helper downloads Zig and Ghostty, both checksum-pinned), a host C toolchain
# for Rust build scripts and the host JNI test; on arm64, amd64 runtime libs for the NDK tools.
RUN set -eu; \
    if [ "$BUILDARCH" = arm64 ]; then dpkg --add-architecture amd64; amd64="libc6:amd64 libgcc-s1:amd64 libstdc++6:amd64 zlib1g:amd64"; else amd64=; fi; \
    apt-get update; \
    apt-get install -y --no-install-recommends ca-certificates curl git python3 unzip xz-utils build-essential $amd64; \
    rm -rf /var/lib/apt/lists/*

RUN set -eu; case "$BUILDARCH" in \
      amd64) a=x64; sum=$JDK_SHA256_AMD64;; arm64) a=aarch64; sum=$JDK_SHA256_ARM64;; *) echo "unsupported $BUILDARCH"; exit 1;; esac; \
    v=$JDK_VERSION; tag="jdk-$(echo "$v" | sed 's/_/%2B/')"; \
    curl -fsSL --retry 3 -o /tmp/jdk.tgz \
      "https://github.com/adoptium/temurin25-binaries/releases/download/$tag/OpenJDK25U-jdk_${a}_linux_hotspot_$v.tar.gz"; \
    echo "$sum  /tmp/jdk.tgz" | sha256sum -c -; \
    mkdir -p /opt/jdk; tar -xzf /tmp/jdk.tgz -C /opt/jdk --strip-components=1; rm /tmp/jdk.tgz; \
    java -version

# sdkmanager verifies each package against Google's repository manifest. Installing the SDK
# non-interactively requires accepting the Android SDK licences inside this build container.
RUN set -eu; curl -fsSL --retry 3 -o /tmp/clt.zip "$CMDLINE_TOOLS_URL"; \
    echo "$CMDLINE_TOOLS_SHA256  /tmp/clt.zip" | sha256sum -c -; \
    mkdir -p "$ANDROID_HOME/cmdline-tools"; unzip -q /tmp/clt.zip -d /tmp/clt; \
    mv /tmp/clt/cmdline-tools "$ANDROID_HOME/cmdline-tools/latest"; rm -rf /tmp/clt /tmp/clt.zip; \
    yes | sdkmanager --licenses >/dev/null; \
    sdkmanager --install "$ANDROID_PLATFORM" "build-tools;$ANDROID_BUILD_TOOLS" "ndk;$ANDROID_NDK_VERSION" "platform-tools" >/dev/null; \
    sdkmanager --list_installed; \
    "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/clang" --version | head -n 1; \
    zipalign 2>&1 | head -n 1 || true

RUN set -eu; case "$BUILDARCH" in \
      amd64) t=x86_64-unknown-linux-gnu; sum=$RUSTUP_SHA256_AMD64;; arm64) t=aarch64-unknown-linux-gnu; sum=$RUSTUP_SHA256_ARM64;; esac; \
    curl -fsSL --retry 3 -o /tmp/rustup-init "https://static.rust-lang.org/rustup/archive/$RUSTUP_VERSION/$t/rustup-init"; \
    echo "$sum  /tmp/rustup-init" | sha256sum -c -; chmod +x /tmp/rustup-init; \
    /tmp/rustup-init -y --no-modify-path --profile minimal --default-toolchain "$RUST_VERSION" \
      --target aarch64-linux-android --target x86_64-linux-android --component clippy; \
    rm /tmp/rustup-init; rustc --version; cargo --version

RUN set -eu; case "$BUILDARCH" in amd64) sum=$GO_SHA256_AMD64;; arm64) sum=$GO_SHA256_ARM64;; esac; \
    curl -fsSL --retry 3 -o /tmp/go.tgz "https://go.dev/dl/go$GO_VERSION.linux-$BUILDARCH.tar.gz"; \
    echo "$sum  /tmp/go.tgz" | sha256sum -c -; tar -xzf /tmp/go.tgz -C /usr/local; rm /tmp/go.tgz; \
    go version

# The copied checkout is owned by a different uid than git expects.
RUN git config --system --add safe.directory /src

############################################################################################
FROM toolchain AS builder
ARG APP_ID=dev.shulhi.rex
# Android ABIs packaged into one universal APK (arm64 phones, x86_64 Chromebooks/emulators).
ARG ABIS=arm64-v8a,x86_64
# Empty means "the commit's own timestamp" (reproducible versionName). Set to override.
ARG SOURCE_DATE_EPOCH=
# 1 = profileable diagnostic build (CPU sampling with adb); never for normal releases.
ARG PROFILEABLE=0
ENV APP_ID=${APP_ID} ABIS=${ABIS} PROFILEABLE=${PROFILEABLE}
WORKDIR /src
# .dockerignore keeps out build outputs, the keystore, .env and selfhost/out.
COPY . /src

# Caches live in BuildKit cache mounts, never in image layers: Gradle, Cargo, Go, Zig, the
# native .build tree and the Android project's build directories. A small Kotlin or Rust edit
# re-runs these steps against warm caches.
RUN --mount=type=cache,id=rexling-gradle,target=/cache/gradle,sharing=locked \
    --mount=type=cache,id=rexling-go,target=/cache/go,sharing=locked \
    --mount=type=cache,id=rexling-cargo-registry,target=/opt/cargo/registry,sharing=locked \
    --mount=type=cache,id=rexling-cargo-git,target=/opt/cargo/git,sharing=locked \
    --mount=type=cache,id=rexling-zig,target=/root/.cache/zig,sharing=locked \
    --mount=type=cache,id=rexling-android-debug-key,target=/root/.android,sharing=locked \
    --mount=type=cache,id=rexling-core-build,target=/src/rexling-core/.build,sharing=locked \
    --mount=type=cache,id=rexling-android-dotgradle,target=/src/rexling-android/.gradle,sharing=locked \
    --mount=type=cache,id=rexling-android-kotlin,target=/src/rexling-android/.kotlin,sharing=locked \
    --mount=type=cache,id=rexling-android-app-build,target=/src/rexling-android/app/build,sharing=locked \
    --mount=type=cache,id=rexling-android-root-build,target=/src/rexling-android/build,sharing=locked \
    SOURCE_DATE_EPOCH="$SOURCE_DATE_EPOCH" sh /src/selfhost/scripts/container-build.sh

############################################################################################
FROM builder AS signer
# Public SHA-256 of the release certificate (written to .env by init-keystore.sh). It makes the
# signed result part of the cache key and is checked against the APK after signing. Empty means
# the development identity is used.
ARG SIGNING_CERT_SHA256=
ARG REQUIRE_RELEASE_KEY=0
# The keystore and its passwords are only ever visible inside this RUN: secret mounts and a
# tmpfs scratch directory are not part of any layer or of the image history.
RUN --mount=type=secret,id=rexling_keystore,required=false \
    --mount=type=secret,id=rexling_signing_env,required=false \
    --mount=type=tmpfs,target=/run/signing \
    SIGNING_CERT_SHA256="$SIGNING_CERT_SHA256" REQUIRE_RELEASE_KEY="$REQUIRE_RELEASE_KEY" \
    sh /src/selfhost/scripts/container-sign.sh

############################################################################################
# Bottom-up reproducibility check: `--target repro-report --output type=local,dest=...`.
# Pass a new REPRO_NONCE to re-run it; no cache mounts, so every round starts cold.
FROM toolchain AS repro
ARG APP_ID=dev.shulhi.rex
ARG ABIS=arm64-v8a,x86_64
ARG REPRO_NONCE=
ENV APP_ID=${APP_ID} ABIS=${ABIS}
RUN apt-get update \
 && apt-get install -y --no-install-recommends diffoscope-minimal binutils-multiarch \
 && rm -rf /var/lib/apt/lists/*
WORKDIR /src
COPY . /src
RUN echo "repro run ${REPRO_NONCE}" && sh /src/selfhost/scripts/repro-check.sh

FROM scratch AS repro-report
COPY --from=repro /repro/report/ /

############################################################################################
# Pre-signed build artifacts + metrics (`--target unsigned --output type=local,...`); no secrets.
FROM scratch AS unsigned
COPY --from=builder /out/unsigned/ /
COPY --from=builder /out/symbols/ /symbols/

############################################################################################
# R8 mapping and unstripped native libraries for the build (`--target symbols --output type=local,...`); not part of any image.
FROM scratch AS symbols
COPY --from=builder /out/symbols/ /

############################################################################################
FROM scratch AS dist
COPY --from=signer /out/dist/ /

############################################################################################
# Debug app + instrumented test APKs for the emulator screenshot job, no secrets:
# `--target uitest --output type=local,dest=...`. See .github/workflows/screenshots.yml.
FROM toolchain AS uitest-builder
ARG APP_ID=dev.shulhi.rex
# x86_64 for CI emulators; arm64-v8a for an emulator on Apple Silicon (local runs only).
ARG UITEST_ABIS=x86_64
ENV APP_ID=${APP_ID} ABIS=${UITEST_ABIS}
WORKDIR /src
COPY . /src
RUN --mount=type=cache,id=rexling-gradle,target=/cache/gradle,sharing=locked \
    --mount=type=cache,id=rexling-go,target=/cache/go,sharing=locked \
    --mount=type=cache,id=rexling-cargo-registry,target=/opt/cargo/registry,sharing=locked \
    --mount=type=cache,id=rexling-cargo-git,target=/opt/cargo/git,sharing=locked \
    --mount=type=cache,id=rexling-zig,target=/root/.cache/zig,sharing=locked \
    --mount=type=cache,id=rexling-android-debug-key,target=/root/.android,sharing=locked \
    --mount=type=cache,id=rexling-core-build,target=/src/rexling-core/.build,sharing=locked \
    --mount=type=cache,id=rexling-android-dotgradle,target=/src/rexling-android/.gradle,sharing=locked \
    --mount=type=cache,id=rexling-android-kotlin,target=/src/rexling-android/.kotlin,sharing=locked \
    --mount=type=cache,id=rexling-android-uitest-build,target=/src/rexling-android/app/build,sharing=locked \
    --mount=type=cache,id=rexling-android-root-build,target=/src/rexling-android/build,sharing=locked \
    cd /src/rexling-android && REXLING_APPLICATION_ID="$APP_ID" ./scripts/gradle.sh --no-daemon --console=plain \
      --init-script /src/selfhost/gradle/selfhost.init.gradle -Prexling.abis="$ABIS" \
      :app:assembleDebug :app:assembleDebugAndroidTest && \
    mkdir -p /out/uitest && \
    cp app/build/outputs/apk/debug/app-debug.apk /out/uitest/app.apk && \
    cp app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk /out/uitest/test.apk

FROM scratch AS uitest
COPY --from=uitest-builder /out/uitest/ /
