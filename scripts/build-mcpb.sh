#!/usr/bin/env bash
# Builds the MCPB bundle for Claude Desktop: mcpb/manifest.json, the Node launcher and target/fxpilot.jar.
#   scripts/build-mcpb.sh [version] [jar] [output]
# Prints the SHA-256 of the bundle on the last line; the release workflow and server.json use it.
set -euo pipefail
cd "$(dirname "$0")/.."

if [ "${1:-}" != "" ]; then
    VERSION="$1"
else
    VERSION="$(sed -n 's:.*<version>\([^<]*\)</version>.*:\1:p' pom.xml | head -n 1)"
fi
JAR="${2:-target/fxpilot.jar}"
OUT="${3:-target/fxpilot-$VERSION.mcpb}"

[ -f "$JAR" ] || { echo "Missing $JAR; run ./mvnw -DskipTests package first." >&2; exit 1; }
[ -f "mcpb/manifest.json" ] || { echo "Missing mcpb/manifest.json." >&2; exit 1; }

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/server"
cp mcpb/manifest.json "$WORK/manifest.json"
cp mcpb/server/index.js "$WORK/server/index.js"
cp "$JAR" "$WORK/fxpilot.jar"
cp docs/media/fxpilot-icon.png "$WORK/icon.png"

# Keep the manifest version in step with the release without a second source of truth.
sed -i "s/\"version\": \"[0-9][^\"]*\"/\"version\": \"$VERSION\"/" "$WORK/manifest.json"

mkdir -p "$(dirname "$OUT")"
# the packer and its dependencies come from mcpb/package-lock.json, without install scripts
npm ci --prefix mcpb --ignore-scripts --no-audit --no-fund >&2
node mcpb/node_modules/@anthropic-ai/mcpb/dist/cli/cli.js pack "$WORK" "$OUT"
sha256sum "$OUT" | cut -c1-64
