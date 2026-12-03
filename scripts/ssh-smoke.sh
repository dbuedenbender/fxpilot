#!/usr/bin/env sh
# Checks that the MCP server answers over SSH stdio. The application endpoint does not need to be running for
# this ping; use fx_health from the agent afterwards to test the endpoint and token.
#
#   scripts/ssh-smoke.sh appuser@apphost [/opt/fxpilot/scripts/fxpilot-mcp-ssh.sh]
set -eu

host="${1:-}"
wrapper="${2:-/opt/fxpilot/scripts/fxpilot-mcp-ssh.sh}"

if [ -z "$host" ]; then
    echo "usage: $0 <ssh-host> [remote-wrapper]" >&2
    echo "example: $0 appuser@apphost /opt/fxpilot/scripts/fxpilot-mcp-ssh.sh" >&2
    exit 2
fi

expected='{"jsonrpc":"2.0","id":1,"result":{}}'
actual=$(printf '{"jsonrpc":"2.0","id":1,"method":"ping"}\n' | ssh -T "$host" "$wrapper" | tr -d '\r')

if [ "$actual" != "$expected" ]; then
    echo "[fxpilot] unexpected MCP reply from $host:" >&2
    echo "$actual" >&2
    exit 1
fi

echo "[fxpilot] MCP stdio ping OK via $host"
