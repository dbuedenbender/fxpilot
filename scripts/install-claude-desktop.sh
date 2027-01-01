#!/usr/bin/env sh
# Adds the FxPilot MCP server to claude_desktop_config.json on Linux and macOS. See scripts/README.md.
set -eu

INSTALLER=install-claude-desktop
SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
for file in install-common.sh fxpilot-mcp.sh; do
    if [ ! -f "$SCRIPT_DIR/$file" ]; then
        echo "[fxpilot] $file is missing next to this script; keep the scripts folder together" >&2
        exit 1
    fi
done
. "$SCRIPT_DIR/install-common.sh"

usage() {
    echo "Usage: scripts/install-claude-desktop.sh [options]"
    common_usage
    echo "  --config-path <file>   claude_desktop_config.json, when it is not in the default place"
}

# Default places: https://modelcontextprotocol.io/docs/develop/connect-local-servers
default_config() {
    case "$(uname -s)" in
        Darwin) printf '%s\n' "$HOME/Library/Application Support/Claude/claude_desktop_config.json" ;;
        Linux) printf '%s\n' "$HOME/.config/Claude/claude_desktop_config.json" ;;
        *) fail "no known place for claude_desktop_config.json on this system; pass --config-path" ;;
    esac
}

json_string() { # text without control characters
    printf '"%s"' "$(printf '%s' "$1" | LC_ALL=C sed 's/\\/\\\\/g; s/"/\\"/g')"
}

json_env() { # name value; prints nothing for an empty value
    if [ -n "$2" ]; then
        printf ',\n        "%s": %s' "$1" "$(json_string "$2")"
    fi
}

config_json() { # token
    printf '{\n  "mcpServers": {\n    "fxpilot": {\n      "command": %s,\n' "$(json_string "$SERVER_COMMAND")"
    printf '      "args": ['
    if [ -n "$SERVER_OPTION" ]; then
        printf '%s, ' "$(json_string "$SERVER_OPTION")"
    fi
    printf '%s],\n' "$(json_string "$SERVER_FILE")"
    printf '      "env": {\n        "FXPILOT_URL": %s' "$(json_string "$URL")"
    if [ "$SERVER_COMMAND" = /bin/sh ]; then
        json_env FXPILOT_JAVA "$JAVA_CMD"
    fi
    json_env FXPILOT_TOKEN "$1"
    json_env FXPILOT_VERSION "$VERSION"
    json_env FXPILOT_SHA256 "$SHA256"
    printf '\n      }\n    }\n  }\n}\n'
}

# Both programs read the new entry from stdin, so the token is not in the process list, merge it into the file named by
# the first argument and write the result to the second. Messages never quote the config, which may hold secrets.
PYTHON_MERGE='
import json, sys
def bad(text):
    sys.exit("[fxpilot] " + text)
def constant(name):
    raise ValueError(name)
source, target = sys.argv[1:3]
new = json.loads(sys.stdin.buffer.read().decode("utf-8"))
try:
    with open(source, "rb") as f:
        text = f.read().decode("utf-8-sig")
    config = json.loads(text, parse_constant=constant) if text.strip() else {}
except FileNotFoundError:
    config = {}
except (OSError, RecursionError) as e:
    bad("cannot read the config: " + type(e).__name__)
except ValueError:
    bad("the config is not valid JSON in UTF-8")
if not isinstance(config, dict):
    bad("the config is not a JSON object")
if config.get("mcpServers") is None:
    config["mcpServers"] = {}
if not isinstance(config["mcpServers"], dict):
    bad("mcpServers in the config is not a JSON object")
config["mcpServers"]["fxpilot"] = new["mcpServers"]["fxpilot"]
with open(target, "wb") as f:
    f.write((json.dumps(config, indent=2, ensure_ascii=False) + "\n").encode("utf-8"))
'
NODE_MERGE='
const fs = require("fs");
const bad = (text) => { console.error("[fxpilot] " + text); process.exit(1); };
const isObject = (value) => value !== null && typeof value === "object" && !Array.isArray(value);
const [source, target] = process.argv.slice(1);
const added = JSON.parse(fs.readFileSync(0, "utf8"));
let config = {};
if (fs.existsSync(source)) {
  let bytes;
  try { bytes = fs.readFileSync(source); } catch (e) { bad("cannot read the config: " + e.code); }
  try {
    const text = new TextDecoder("utf-8", { fatal: true }).decode(bytes);
    if (text.trim()) config = JSON.parse(text);
  } catch (e) { bad("the config is not valid JSON in UTF-8"); }
}
if (!isObject(config)) bad("the config is not a JSON object");
if (config.mcpServers === undefined || config.mcpServers === null) config.mcpServers = {};
if (!isObject(config.mcpServers)) bad("mcpServers in the config is not a JSON object");
config.mcpServers.fxpilot = added.mcpServers.fxpilot;
fs.writeFileSync(target, JSON.stringify(config, null, 2) + "\n");
'

# macOS has a python3 that only offers to install the developer tools, in a dialog; xcode-select tells without one.
python_works() {
    python=$(command -v python3) || return 1
    if [ "$python" = /usr/bin/python3 ] && [ "$(uname -s)" = Darwin ]; then
        xcode-select -p >/dev/null 2>&1 || return 1
    fi
    python3 -c 'import json' </dev/null >/dev/null 2>&1
}

merge() { # source target
    if [ "$JSON_TOOL" = python3 ]; then
        config_json "$TOKEN" | python3 -c "$PYTHON_MERGE" "$1" "$2"
    else
        config_json "$TOKEN" | node -e "$NODE_MERGE" "$1" "$2"
    fi
}

parse_options "$@"
check_platform
if [ -z "$CONFIG" ]; then
    CONFIG=$(default_config)
fi
CONFIG=$(absolute "$CONFIG")
check_java
prepare_server

if python_works; then
    JSON_TOOL=python3
elif node -e 0 </dev/null >/dev/null 2>&1; then
    JSON_TOOL=node
else
    say "python3 or node is needed to edit $CONFIG; it was left unchanged." >&2
    say "Add this entry yourself and restart Claude Desktop:" >&2
    config_json "${TOKEN:+<your token>}"
    exit 1
fi

# The config can hold tokens: new files are readable for the user only.
umask 077
mkdir -p "$(dirname -- "$CONFIG")"
PART="$CONFIG.$$.part"
trap 'rm -f "$PART"' EXIT
trap 'exit 1' HUP INT TERM
merge "$CONFIG" "$PART" || fail "$CONFIG was left unchanged"

if [ -e "$CONFIG" ]; then
    stamp=$(date +%Y%m%d-%H%M%S)
    backup="$CONFIG.$stamp.bak"
    i=2
    while [ -e "$backup" ]; do
        backup="$CONFIG.$stamp-$i.bak"
        i=$((i + 1))
    done
    cp -p "$CONFIG" "$backup"
    say "backup: $backup"
fi
# cat instead of mv keeps the permissions and a symbolic link
cat "$PART" > "$CONFIG"

say "jar: $JAR"
say "config: $CONFIG"
say "restart Claude Desktop completely, then call fx_health"
