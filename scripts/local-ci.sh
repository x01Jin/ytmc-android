#!/usr/bin/env bash
# Local CI mirror: builds Spike 1 debug APK with the artifacts toolchain.
# The toolchain lives in .tools\ in the repo root (gitignored, never committed).
# Download it separately (see docs/DEVELOPMENT.md section 1) or override its
# location with YTMC_TOOLS_DIR / JAVA_HOME / ANDROID_SDK_ROOT.
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TOOLS_DIR="${YTMC_TOOLS_DIR:-$REPO_ROOT/.tools}"
# Git Bash needs /c/ style paths in PATH; Windows .bat launchers need C:/ style JAVA_HOME.
case "$TOOLS_DIR" in
  /c/*) WIN_TOOLS_DIR="C:/${TOOLS_DIR#/c/}"; BASH_TOOLS_DIR="$TOOLS_DIR" ;;
  C:/*) WIN_TOOLS_DIR="$TOOLS_DIR"; BASH_TOOLS_DIR="/c/${TOOLS_DIR#C:/}" ;;
  *) WIN_TOOLS_DIR="$TOOLS_DIR"; BASH_TOOLS_DIR="$TOOLS_DIR" ;;
esac
export JAVA_HOME="${JAVA_HOME:-$WIN_TOOLS_DIR/jdk-21}"
export ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$WIN_TOOLS_DIR/android-sdk}"
export PATH="$BASH_TOOLS_DIR/jdk-21/bin:$PATH"
SPIKE_DIR="$REPO_ROOT/${1:-spikes/spike1-ytdlp}"

if [ ! -d "$SPIKE_DIR" ]; then
  echo "SPIKE_DIR_MISSING: $SPIKE_DIR"
  echo "The spike project moves into this repo after its first build completes in the artifacts area."
  exit 1
fi

java -version
cd "$SPIKE_DIR"
./gradlew.bat assembleDebug
echo "---APK---"
ls -la app/build/outputs/apk/debug/
echo "LOCAL_CI_DONE"
