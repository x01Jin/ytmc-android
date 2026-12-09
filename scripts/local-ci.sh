#!/usr/bin/env bash
# Local CI mirror: builds Spike 1 debug APK with the artifacts toolchain.
# On this machine the toolchain lives outside git under
#   C:\Users\Alexander\Documents\random-artifacts\ytmc-android\tools\
# Override locations with YTMC_TOOLS_DIR / JAVA_HOME / ANDROID_SDK_ROOT.
set -euo pipefail

TOOLS_DIR="${YTMC_TOOLS_DIR:-C:/Users/Alexander/Documents/random-artifacts/ytmc-android/tools}"
export JAVA_HOME="${JAVA_HOME:-$TOOLS_DIR/jdk-21}"
export ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$TOOLS_DIR/android-sdk}"

# Git Bash needs /c/ style paths in PATH; Windows .bat launchers use JAVA_HOME as-is.
case "$TOOLS_DIR" in
  C:/*) BASH_TOOLS_DIR="/c/${TOOLS_DIR#C:/}" ;;
  *) BASH_TOOLS_DIR="$TOOLS_DIR" ;;
esac
export PATH="$BASH_TOOLS_DIR/jdk-21/bin:$PATH"

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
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
