#!/usr/bin/env bash
# Builds the userspace overlay-network bridges into remoteaccess/libs/overlay.aar.
#
# Every provider is bound in this one gomobile call: gomobile always names its native library
# libgojni.so and ships the same go.* classes, so two separate AARs cannot coexist in one APK.
#
# Needs Go, an Android NDK (set ANDROID_NDK_HOME, or ANDROID_HOME/ANDROID_SDK_ROOT
# with an installed NDK) and a JDK to run gobind. Run it from anywhere.
set -euo pipefail
cd "$(dirname "$0")"

ANDROID_API=24
TARGETS=android/arm64,android/amd64
JAVA_PKG=io.homeassistant.companion.android.remoteaccess
OUT=../../remoteaccess/libs/overlay.aar

if [[ -z "${ANDROID_NDK_HOME:-}" ]]; then
  for candidate in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}"; do
    [[ -n "$candidate" && -d "$candidate/ndk" ]] || continue
    ANDROID_NDK_HOME="$candidate/ndk/$(ls "$candidate/ndk" | sort -V | tail -1)"
    break
  done
fi
if [[ -z "${ANDROID_NDK_HOME:-}" || ! -d "$ANDROID_NDK_HOME" ]]; then
  echo "error: set ANDROID_NDK_HOME (or ANDROID_HOME with an installed NDK)" >&2
  exit 1
fi
export ANDROID_NDK_HOME

export PATH="$(go env GOPATH)/bin:$PATH"
if ! command -v gomobile >/dev/null; then
  echo "==> installing gomobile and gobind"
  (cd "$(mktemp -d)" && go install golang.org/x/mobile/cmd/gomobile@latest golang.org/x/mobile/cmd/gobind@latest)
fi

echo "==> go mod tidy"
go mod tidy

# gomobile refuses to bind unless x/mobile is a tool dependency of the module.
if ! grep -q "tool golang.org/x/mobile/cmd/gobind" go.mod; then
  go get -tool golang.org/x/mobile/cmd/gobind
fi

echo "==> gomobile bind -> $OUT"
mkdir -p "$(dirname "$OUT")"
# -checklinkname=0: NetBird's ICE stack pulls in github.com/wlynxg/anet on Android, which
# reaches into net's internals with //go:linkname; the linker has rejected that since Go 1.23.
gomobile bind \
  -target="$TARGETS" \
  -androidapi "$ANDROID_API" \
  -javapkg="$JAVA_PKG" \
  -ldflags="-s -w -checklinkname=0" \
  -trimpath \
  -o "$OUT" \
  ./tailscale \
  ./netbird

echo "==> wrote $OUT ($(du -h "$OUT" | cut -f1))"
