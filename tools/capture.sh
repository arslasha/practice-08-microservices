#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/.."
profile=$(mktemp -d)
chrome="${CHROME:-/Applications/Google Chrome.app/Contents/MacOS/Google Chrome}"
"$chrome" --headless=new --disable-background-networking --no-first-run --no-default-browser-check --user-data-dir="$profile" --remote-debugging-port=0 about:blank >"$profile/chrome.log" 2>&1 &
browser=$!
trap 'kill "$browser" 2>/dev/null || true' EXIT
node tools/capture.mjs "$profile"
