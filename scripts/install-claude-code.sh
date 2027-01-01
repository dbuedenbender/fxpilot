#!/usr/bin/env sh
# Registers the FxPilot MCP server with Claude Code (user scope) on Linux and macOS. See scripts/README.md.
set -eu

INSTALLER=install-claude-code
SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
for file in install-common.sh fxpilot-mcp.sh; do
    if [ ! -f "$SCRIPT_DIR/$file" ]; then
        echo "[fxpilot] $file is missing next to this script; keep the scripts folder together" >&2
        exit 1
    fi
done
. "$SCRIPT_DIR/install-common.sh"

usage() {
    echo "Usage: scripts/install-claude-code.sh [options]"
    common_usage
}

parse_options "$@"
check_platform
command -v claude >/dev/null 2>&1 || fail "Claude Code CLI ('claude') is not installed or not on PATH"
check_java
prepare_server

set -- -e "FXPILOT_URL=$URL"
if [ "$SERVER_COMMAND" = /bin/sh ]; then
    set -- "$@" -e "FXPILOT_JAVA=$JAVA_CMD"
fi
if [ -n "$TOKEN" ]; then
    set -- "$@" -e "FXPILOT_TOKEN=$TOKEN"
fi
if [ -n "$VERSION" ]; then
    set -- "$@" -e "FXPILOT_VERSION=$VERSION"
fi
if [ -n "$SHA256" ]; then
    set -- "$@" -e "FXPILOT_SHA256=$SHA256"
fi
set -- "$@" -- "$SERVER_COMMAND"
if [ -n "$SERVER_OPTION" ]; then
    set -- "$@" "$SERVER_OPTION"
fi

# "mcp add" refuses a name that exists; "mcp remove" fails when there is none.
claude mcp remove --scope user fxpilot </dev/null >/dev/null 2>&1 || true
claude mcp add --scope user fxpilot "$@" "$SERVER_FILE" </dev/null \
    || fail "claude mcp add failed; FxPilot is not registered now, run this script again"

say "jar: $JAR"
say "registered for Claude Code; run 'claude mcp list' to verify"
