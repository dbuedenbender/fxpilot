#!/usr/bin/env sh
set -eu

# SHA-256 of the published default version, so the jar is checked against a value from this repository and not
# only against a file from the same server. Another FXPILOT_VERSION is checked against FXPILOT_SHA256 or, without
# it, against the .sha256 file Maven Central publishes next to the jar.
DEFAULT_VERSION="1.3.0"
DEFAULT_SHA256="cb74310e53525f340f7c8db1d69b7f671c0be9345ca3b3ecf477d19ad7237590"

VERSION="${FXPILOT_VERSION:-$DEFAULT_VERSION}"
CACHE_DIR="${XDG_CACHE_HOME:-$HOME/.cache}/fxpilot"
JAR="$CACHE_DIR/fxpilot-$VERSION.jar"
URL="https://repo1.maven.org/maven2/io/github/dbuedenbender/fxpilot/$VERSION/fxpilot-$VERSION.jar"

fetch() {
    if command -v curl >/dev/null 2>&1; then
        curl -fsSL "$1" -o "$2"
    elif command -v wget >/dev/null 2>&1; then
        wget -q -O "$2" "$1"
    else
        echo "[fxpilot] curl or wget is required" >&2
        return 1
    fi
}

sha256() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$1" | cut -c1-64
    else
        shasum -a 256 "$1" | cut -c1-64
    fi
}

matches() {
    ACTUAL="$(sha256 "$1")"
    [ "$(echo "$ACTUAL" | tr 'A-F' 'a-f')" = "$(echo "$EXPECTED" | tr 'A-F' 'a-f')" ]
}

command -v sha256sum >/dev/null 2>&1 || command -v shasum >/dev/null 2>&1 || {
    echo "[fxpilot] sha256sum or shasum is required to verify the jar" >&2
    exit 1
}

mkdir -p "$CACHE_DIR"
PART="$JAR.part.$$"
trap 'rm -f "$PART" "$PART.sha256"' EXIT

EXPECTED="${FXPILOT_SHA256:-}"
if [ -z "$EXPECTED" ] && [ "$VERSION" = "$DEFAULT_VERSION" ]; then
    EXPECTED="$DEFAULT_SHA256"
fi
if [ -z "$EXPECTED" ]; then
    # kept next to the jar, so later starts verify the cached jar without network access
    if [ ! -f "$JAR.sha256" ]; then
        if ! fetch "$URL.sha256" "$PART.sha256"; then
            echo "[fxpilot] no checksum for $URL; set FXPILOT_SHA256" >&2
            exit 1
        fi
        mv "$PART.sha256" "$JAR.sha256"
    fi
    EXPECTED="$(cut -c1-64 "$JAR.sha256")"
fi

# The cached jar is verified on every start, not only after the download.
if [ ! -f "$JAR" ] || ! matches "$JAR"; then
    [ ! -f "$JAR" ] || echo "[fxpilot] $JAR does not match its SHA-256" >&2
    echo "[fxpilot] downloading $URL" >&2
    # download next to the cache entry and move it into place only when complete and verified,
    # so an interrupted or tampered download is never started
    fetch "$URL" "$PART"
    if ! matches "$PART"; then
        rm -f "$JAR.sha256"
        echo "[fxpilot] checksum mismatch for $URL" >&2
        exit 1
    fi
    mv -f "$PART" "$JAR"
fi
# exec below replaces the shell, so the EXIT trap would not run
trap - EXIT

# The installers use this to download and verify the jar without starting it.
if [ "${1:-}" = "--print-jar" ]; then
    printf '%s\n' "$JAR"
    exit 0
fi

# FXPILOT_JAVA picks the Java that runs the MCP server (11 or newer) when the one on PATH is older.
exec "${FXPILOT_JAVA:-java}" -jar "$JAR"
