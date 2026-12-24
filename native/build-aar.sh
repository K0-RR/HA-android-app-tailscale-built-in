#!/usr/bin/env bash
# Builds every native overlay-network bridge into its AAR. Each bridge lives in
# native/<provider>/ and owns a build.sh that writes next to the Android module
# that consumes it (see AGENTS.md, "Layout").
#
# Needs Go, an Android NDK and a JDK; see each bridge's build.sh.
set -euo pipefail
cd "$(dirname "$0")"

shopt -s nullglob
bridges=(*/build.sh)
if [[ ${#bridges[@]} -eq 0 ]]; then
  echo "error: no native/*/build.sh found" >&2
  exit 1
fi

for build in "${bridges[@]}"; do
  echo "==> native/$build"
  bash "$build"
done
