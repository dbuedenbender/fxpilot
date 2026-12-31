# Shared by install-claude-code.sh and install-claude-desktop.sh, which source it: options, Java check and jar.
# Works in any POSIX sh and with the tools of macOS. The download itself is in fxpilot-mcp.sh.

say() {
    printf '[fxpilot] %s\n' "$*"
}

fail() {
    say "$*" >&2
    exit 1
}

usage_error() {
    say "$*" >&2
    usage >&2
    exit 2
}

common_usage() {
    cat <<'EOF'
  --version <version>    published FxPilot version (default: the one pinned in fxpilot-mcp.sh)
  --sha256 <hash>        expected SHA-256 of that jar
  --url <url>            endpoint of the application (default: http://127.0.0.1:8765)
  --jar <file>           use this local jar instead of downloading one
  --java <java>          Java 11 or newer that runs the MCP server (default: java)
  --token <token>        token of the endpoint; not needed when the application uses its token file
EOF
}

# Sets VERSION, SHA256, URL, JAR, JAVA_CMD and TOKEN, and CONFIG for the Claude Desktop installer.
parse_options() {
    VERSION='' SHA256='' URL='http://127.0.0.1:8765' JAR='' JAVA_CMD='java' TOKEN='' CONFIG=''
    while [ "$#" -gt 0 ]; do
        case "$1" in
            -h|--help) usage; exit 0 ;;
            --version|--sha256|--url|--jar|--java|--token) ;;
            --config-path) [ "$INSTALLER" = install-claude-desktop ] || usage_error "unknown option: $1" ;;
            *) usage_error "unknown option: $1" ;;
        esac
        if [ "$#" -lt 2 ] || [ -z "$2" ]; then
            usage_error "$1 needs a value"
        fi
        [ "$(printf '%s' "$2" | LC_ALL=C tr -d '\000-\037\177')" = "$2" ] || fail "$1 contains a control character"
        case "$1" in
            --version) VERSION=$2 ;;
            --sha256) SHA256=$2 ;;
            --url) URL=$2 ;;
            --jar) JAR=$2 ;;
            --java) JAVA_CMD=$2 ;;
            --token) TOKEN=$2 ;;
            --config-path) CONFIG=$2 ;;
        esac
        shift 2
    done
    if [ -n "$JAR" ] && [ -n "$VERSION$SHA256" ]; then
        usage_error "--jar cannot be combined with --version or --sha256"
    fi
    case "$VERSION" in
        *[!0-9A-Za-z.-]*|.*) usage_error "'$VERSION' is not a version like 1.1.1" ;;
    esac
    if [ -n "$SHA256" ] && ! printf '%s\n' "$SHA256" | grep -Eq '^[0-9A-Fa-f]{64}$'; then
        usage_error "'$SHA256' is not a SHA-256"
    fi
}

check_platform() {
    case "$(uname -s)" in
        MINGW*|MSYS*|CYGWIN*) fail "this installer is for Linux and macOS; on Windows run scripts\\$INSTALLER.cmd" ;;
    esac
}

absolute() { # path
    case "$1" in
        /*|[A-Za-z]:/*) printf '%s\n' "$1" ;;
        *) printf '%s\n' "$(pwd)/$1" ;;
    esac
}

# The MCP server needs Java 11 or newer; machines that run an old application often have Java 8 on PATH. The full path
# is registered, because an application started from the desktop does not get the PATH of the shell.
check_java() {
    java_hint="pass --java /path/to/jdk-11/bin/java"
    found=$(command -v "$JAVA_CMD") || fail "'$JAVA_CMD' was not found; install Java 11 or newer or $java_hint"
    JAVA_CMD=$(absolute "$found")
    java_out=$("$JAVA_CMD" -version 2>&1) || fail "cannot run '$JAVA_CMD'; install Java 11 or newer or $java_hint"
    # JDK_JAVA_OPTIONS and JAVA_TOOL_OPTIONS print a NOTE or "Picked up ..." line before the version.
    java_version=$(printf '%s\n' "$java_out" | sed -n 's/^[^ ]* version "\([0-9][0-9.]*\).*/\1/p' | head -n 1)
    [ -n "$java_version" ] || fail "'$JAVA_CMD -version' names no version; $java_hint"
    java_major=${java_version#1.}
    java_major=${java_major%%.*}
    if [ "$java_major" -lt 11 ]; then
        fail "'$JAVA_CMD' is Java $java_major; the FxPilot MCP server needs Java 11 or newer, $java_hint"
    fi
}

# Without --jar the launcher is registered, so every start of the MCP server verifies the cached jar and downloads it
# again when needed. The first download happens here, where an error is visible.
# Sets SERVER_COMMAND, SERVER_OPTION (may be empty) and SERVER_FILE.
prepare_server() {
    if [ -n "$JAR" ]; then
        [ -f "$JAR" ] || fail "jar not found: $JAR"
        JAR=$(absolute "$JAR")
        SERVER_COMMAND=$JAVA_CMD
        SERVER_OPTION=-jar
        SERVER_FILE=$JAR
        return
    fi
    SERVER_COMMAND=/bin/sh
    SERVER_OPTION=
    SERVER_FILE=$SCRIPT_DIR/fxpilot-mcp.sh
    JAR=$(FXPILOT_VERSION=$VERSION FXPILOT_SHA256=$SHA256 sh "$SERVER_FILE" --print-jar) \
        || fail "no verified jar; nothing was registered"
    if [ -n "$SHA256" ] && [ -z "$VERSION" ]; then
        # the hash belongs to today's default version, not to the one a later checkout pins
        VERSION=${JAR##*/fxpilot-}
        VERSION=${VERSION%.jar}
    fi
}
