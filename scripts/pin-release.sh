#!/usr/bin/env sh
set -eu

# Points the launchers, the Claude Code plugin, the registry entry and every file in scripts/pinned-files.txt at a
# published version and pins its SHA-256 values. Run it after the deployment is published in the Central Portal and
# the GitHub release is published: the hash of the jar comes from Maven Central and the one of the Claude Desktop
# bundle from the release, and pinning before they exist would make every launcher reject the new version.
#
# Usage: scripts/pin-release.sh <version> [sha256] [mcpb-sha256]
#   <version>    published version, e.g. 1.1.1
#   sha256       hash of the jar; without it the one from Maven Central's fxpilot-<version>.jar.sha256 is used
#   mcpb-sha256  hash of the bundle; without it the one from the release's fxpilot-<version>.mcpb.sha256 is used
VERSION="${1:-}"
if [ -z "$VERSION" ] || [ "$#" -gt 3 ]; then
    echo "Usage: scripts/pin-release.sh <version> [sha256] [mcpb-sha256]" >&2
    exit 2
fi
if ! echo "$VERSION" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$'; then
    echo "[fxpilot] '$VERSION' is not a version like 1.1.1" >&2
    exit 2
fi

fetch_sha() { # url
    if command -v curl >/dev/null 2>&1; then
        text="$(curl -fsSL "$1")" || text=
    elif command -v wget >/dev/null 2>&1; then
        text="$(wget -q -O - "$1")" || text=
    else
        echo "[fxpilot] curl or wget is required, or pass both SHA-256 values as arguments" >&2
        return 1
    fi
    if [ -z "$text" ]; then
        echo "[fxpilot] could not download $1. Is $VERSION published there? Pass the SHA-256 as an argument to" >&2
        echo "[fxpilot] skip the download." >&2
        return 1
    fi
    echo "$text" | head -n 1 | cut -c1-64
}

check_sha() { # sha256
    if ! echo "$1" | grep -Eq '^[0-9a-f]{64}$'; then
        echo "[fxpilot] '$1' is not a SHA-256. Is $VERSION published?" >&2
        exit 1
    fi
}

SHA="${2:-}"
if [ -z "$SHA" ]; then
    SHA="$(fetch_sha "https://repo1.maven.org/maven2/io/github/dbuedenbender/fxpilot/$VERSION/fxpilot-$VERSION.jar.sha256")"
fi
MCPB_SHA="${3:-}"
if [ -z "$MCPB_SHA" ]; then
    MCPB_SHA="$(fetch_sha "https://github.com/dbuedenbender/fxpilot/releases/download/v$VERSION/fxpilot-$VERSION.mcpb.sha256")"
fi
SHA="$(echo "$SHA" | tr 'A-F' 'a-f')"
MCPB_SHA="$(echo "$MCPB_SHA" | tr 'A-F' 'a-f')"
check_sha "$SHA"
check_sha "$MCPB_SHA"

cd "$(dirname "$0")/.."

# Git Bash's sed drops the CR of CRLF files without -b; other platforms do not know the option.
case "$(uname -s)" in
    MINGW*|MSYS*|CYGWIN*) SED="sed -b" ;;
    *) SED="sed" ;;
esac

replace() { # file sed-pattern replacement
    if ! grep -Eq "$2" "$1"; then
        echo "[fxpilot] no line matching '$2' in $1" >&2
        exit 1
    fi
    $SED -E "s~$2~$3~g" "$1" > "$1.pin-release.tmp"
    # cat instead of mv keeps the executable bit
    cat "$1.pin-release.tmp" > "$1"
    rm "$1.pin-release.tmp"
}

# The launchers come last: they name the version the other files still carry when a run was interrupted.
OLD="$(sed -n 's/^DEFAULT_VERSION="\([^"]*\)".*/\1/p' scripts/fxpilot-mcp.sh | sed 's/[.]/[.]/g')"
CR="$(printf '\r')"
while IFS= read -r file; do
    file="${file%"$CR"}" # a Windows checkout has CRLF
    replace "$file" '(^|[^0-9.])'"$OLD"'([^0-9]|$)' '\1'"$VERSION"'\2'
done < scripts/pinned-files.txt

replace server.json '"fileSha256": "[^"]*"' '"fileSha256": "'"$MCPB_SHA"'"'
replace plugins/fxpilot/README.md 'SHA-256 \(`[0-9a-f]*`\)' 'SHA-256 (`'"$SHA"'`)'

replace scripts/fxpilot-mcp.cmd '^set "DEFAULT_SHA256=[^"]*"' 'set "DEFAULT_SHA256='"$SHA"'"'
replace scripts/fxpilot-mcp.cmd '^set "DEFAULT_VERSION=[^"]*"' 'set "DEFAULT_VERSION='"$VERSION"'"'
replace scripts/fxpilot-jar.ps1 '^\$FxPilotDefaultSha256 = "[^"]*"' '$FxPilotDefaultSha256 = "'"$SHA"'"'
replace scripts/fxpilot-jar.ps1 '^\$FxPilotDefaultVersion = "[^"]*"' '$FxPilotDefaultVersion = "'"$VERSION"'"'
replace plugins/fxpilot/server/index.js '^const SHA256 = "[^"]*"' 'const SHA256 = "'"$SHA"'"'
replace plugins/fxpilot/server/index.js '^const VERSION = "[^"]*"' 'const VERSION = "'"$VERSION"'"'
replace scripts/fxpilot-mcp.sh '^DEFAULT_SHA256="[^"]*"' 'DEFAULT_SHA256="'"$SHA"'"'
replace scripts/fxpilot-mcp.sh '^DEFAULT_VERSION="[^"]*"' 'DEFAULT_VERSION="'"$VERSION"'"'

echo "[fxpilot] launchers now pin $VERSION ($SHA)"
echo "[fxpilot] LauncherScriptsTest checks that all pinned files agree; commit the change."
