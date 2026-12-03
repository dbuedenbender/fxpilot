#!/usr/bin/env sh
# Remote wrapper for the FxPilot MCP server: start it on the application host and carry its stdio protocol
# over SSH. The endpoint itself stays on 127.0.0.1; this script only sets safe defaults and a working directory.
#
#   ssh -T appuser@apphost /opt/fxpilot/scripts/fxpilot-mcp-ssh.sh
#
# See docs/remote-access.md. Keep stdout clean: every diagnostic goes to stderr.
set -eu

script_dir=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)

# Resolve the jar before changing the working directory.
if [ -z "${FXPILOT_JAR:-}" ]; then
    if [ -f "$script_dir/../fxpilot.jar" ]; then
        FXPILOT_JAR="$script_dir/../fxpilot.jar"
    elif [ -f "$script_dir/fxpilot.jar" ]; then
        FXPILOT_JAR="$script_dir/fxpilot.jar"
    fi
fi
if [ -n "${FXPILOT_JAR:-}" ]; then
    # Git Bash/MSYS also accepts a Windows path such as C:\FxPilot\fxpilot.jar; test and Java need the
    # POSIX form after cygpath converts it. On Linux and macOS cygpath does not exist and this is skipped.
    if command -v cygpath >/dev/null 2>&1; then
        case "$FXPILOT_JAR" in
            [A-Za-z]:[\\/]*) FXPILOT_JAR="$(cygpath -u "$FXPILOT_JAR")" ;;
        esac
    fi
    case "$FXPILOT_JAR" in
        /*) ;;
        *) FXPILOT_JAR="$(pwd)/$FXPILOT_JAR" ;;
    esac
    if [ ! -f "$FXPILOT_JAR" ]; then
        echo "[fxpilot] jar not found: $FXPILOT_JAR" >&2
        exit 1
    fi
fi

workdir="${FXPILOT_WORKDIR:-$HOME/.fxpilot}"
mkdir -p "$workdir"
cd "$workdir"

export FXPILOT_URL="${FXPILOT_URL:-http://127.0.0.1:8765}"
export FXPILOT_TOOLS="${FXPILOT_TOOLS:-standard}"
export FXPILOT_EXEC="${FXPILOT_EXEC:-false}"
export FXPILOT_DANGEROUS="${FXPILOT_DANGEROUS:-false}"

if [ -n "${FXPILOT_JAR:-}" ] && [ -f "$FXPILOT_JAR" ]; then
    exec "${FXPILOT_JAVA:-java}" -jar "$FXPILOT_JAR"
fi

# The launcher downloads the pinned release into the per-user cache and verifies its checksum.
exec sh "$script_dir/fxpilot-mcp.sh"
