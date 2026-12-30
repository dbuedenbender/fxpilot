#!/usr/bin/env bash
# Runs the endpoint in a JavaFX application with the java on PATH: the Gradle example app gets the jar as Java agent,
# and the MCP server reads its scene graph and takes a screenshot. CI runs it on JDK 11, which the test suite does
# not cover because Monocle needs JDK 17; so this uses a real window and needs a display.
#
#   .github/endpoint-smoke.sh <javafx-version>     after ./mvnw -DskipTests package
set -euo pipefail
cd "$(dirname "$0")/.."

FX_VERSION=$1
SEP=":"
CLASSIFIER=linux
case "$(uname -s)" in
    MINGW*|MSYS*|CYGWIN*) SEP=";"; CLASSIFIER=win ;;
    Darwin) CLASSIFIER=mac; [ "$(uname -m)" != arm64 ] || CLASSIFIER=mac-aarch64 ;;
esac
export MSYS_NO_PATHCONV=1
PORT=${PORT:-8783}
WORK=target/endpoint-smoke
mkdir -p "$WORK/classes"

MODULES=""
for module in base graphics controls; do
    ./mvnw -B -q dependency:copy -Dartifact="org.openjfx:javafx-$module:$FX_VERSION:jar:$CLASSIFIER" -DoutputDirectory="$WORK/fx"
    MODULES="$MODULES$WORK/fx/javafx-$module-$FX_VERSION-$CLASSIFIER.jar$SEP"
done

java -version 2>&1 | grep 'version "'
javac --module-path "$MODULES" --add-modules javafx.controls -d "$WORK/classes" \
    examples/gradle-app/src/main/java/example/Launcher.java

fail() {
    echo "endpoint smoke test failed: $1" >&2
    cat "$WORK/app.log" >&2
    exit 1
}

java "-javaagent:target/fxpilot.jar=port=$PORT,token=smoke" -Dprism.order=sw \
    --module-path "$MODULES" --add-modules javafx.controls -cp "$WORK/classes" example.Launcher > "$WORK/app.log" 2>&1 &
APP=$!
trap 'kill "$APP" 2>/dev/null || true' EXIT
for _ in $(seq 1 60); do
    if grep -q "listening on" "$WORK/app.log"; then break; fi
    kill -0 "$APP" 2>/dev/null || fail "the app stopped"
    sleep 1
done
grep -q "listening on" "$WORK/app.log" || fail "no endpoint after 60 s"

out="$(printf '%s\n' \
  '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"smoke","version":"1"}}}' \
  '{"jsonrpc":"2.0","method":"notifications/initialized"}' \
  '{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"fx_wait_for","arguments":{"selector":"text=Hello from JavaFX","timeoutMs":10000}}}' \
  '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"fx_get_view","arguments":{}}}' \
  '{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"fx_screenshot","arguments":{}}}' \
  | FXPILOT_URL="http://127.0.0.1:$PORT" FXPILOT_TOKEN=smoke timeout 60 java -jar target/fxpilot.jar)"

printf '%s\n' "$out" | cut -c1-400
printf '%s\n' "$out" | sed -n 3p | grep -q 'Hello from JavaFX' || fail "fx_get_view"
printf '%s\n' "$out" | sed -n 4p | grep -q '"type":"image"' || fail "fx_screenshot"
echo "endpoint OK"
