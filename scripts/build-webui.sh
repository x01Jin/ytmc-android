#!/usr/bin/env bash
# Builds the React frontend (webui/) and copies the bundle into the
# Android app assets (app/src/main/assets/www/), which the embedded
# LocalServer serves together with /api. Generated output is gitignored.
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT/webui"

if [ ! -d node_modules ]; then
  echo "Installing webui dependencies (first run only)..."
  npm install
fi

npm run build

rm -rf "$REPO_ROOT/app/src/main/assets/www"
mkdir -p "$REPO_ROOT/app/src/main/assets/www"
cp -r dist/. "$REPO_ROOT/app/src/main/assets/www/"

echo "WEBUI_BUILD_DONE"
ls "$REPO_ROOT/app/src/main/assets/www" | head -n 20
