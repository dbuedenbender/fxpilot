# Configuration

## Configuration

Endpoint (inside the app):

| Setting                                    | System property                               | Environment variable | Agent argument |
|--------------------------------------------|-----------------------------------------------|----------------------|----------------|
| Port (enables the endpoint)                | `fxpilot.port`                                | `FXPILOT_PORT`       | `port=`        |
| Token (header `X-FxPilot-Token`); unset/`auto` = generated, `none` = off | `fxpilot.token` | `FXPILOT_TOKEN` | `token=` |
| Directory of the token files               | `fxpilot.tokenDir`                            | `FXPILOT_TOKEN_DIR`  |                |
| Hints for the agent                        | `fxpilot.notes` or `FxPilotServer.setNotes()` |                      |                |
| Strict selectors (ambiguous = error)       | `fxpilot.strictSelectors`                     | `FXPILOT_STRICT`     |                |
| Read-only (all POSTs rejected)             | `fxpilot.readonly`                            | `FXPILOT_READONLY`   |                |
| Denied selectors (comma list)              | `fxpilot.deny`                                | `FXPILOT_DENY`       |                |
| Dangerous operations (default `true`)      | `fxpilot.dangerous`                           | `FXPILOT_DANGEROUS`  |                |
| Audit log (JSONL file, metadata only)      | `fxpilot.auditFile`                           | `FXPILOT_AUDIT_FILE` |                |
| Wait for an action before `pending` (ms, default 2000) | `fxpilot.actionTimeoutMs`         | `FXPILOT_ACTION_TIMEOUT_MS` |         |

The audit log records one line per request (time, method, path, operation, selector, window, action) and the error code of failed requests. It never contains typed text, values or messages, and rotates to `<file>.1` at 8 MiB.

`GET /health` reports the version, the HTTP API version (`apiVersion`), uptime, request count, the last error code, the security posture (`readonly`, `dangerous`, `token`, `audit`) and any open modal dialogs; `GET /operations` lists the operations behind `/exec`, grouped into read, write and dangerous.

MCP server (`java -jar fxpilot.jar`):

| Environment variable | Meaning |
|---|---|
| `FXPILOT_URL` | Default endpoint, `http://127.0.0.1:8765` |
| `FXPILOT_TOKEN` | Static token for the endpoint in `FXPILOT_URL` (`token=<secret>`). Endpoints started with the default `token=auto` need no variable: the MCP server reads their token file. The token is never sent to a service the client merely named on another port. |
| `FXPILOT_TOKEN_DIR` | Directory of the token files, same default as the endpoint |
| `FXPILOT_TOOLS` | Tool profile: `core`, `standard` or `all`. Unset, `tools/list` offers the 17 `core` tools and the `standard` tools still run when called by name, in `fx_batch` and in replayed plans. Set `standard` to list record/replay, table, tree, menu and window tools. See [Tool profiles](tools.md#tool-profiles) |
| `FXPILOT_DANGEROUS` | `false` hides `fx_web`, `fx_property` and `fx_image`, rejects closing windows and tabs, reading the clipboard and dangerous `fx_exec` operations, and lets the MCP server write plans, baselines and reports and read plans and baselines only below its working directory (symbolic links resolved) |
| `FXPILOT_EXEC` | `false` hides `fx_exec`, so only the tools of the active profile are reachable (on by default in 1.x) |
| `FXPILOT_JAVA` | Launcher scripts only: the Java 11+ executable that runs the MCP server, when `java` on `PATH` is older |

To drive an application on another machine, run the MCP server there and carry its stdio over SSH; see [remote-access.md](remote-access.md).

## Several apps at once

Each app gets its own port. By default, the global MCP server talks to the port from `FXPILOT_URL`, but every tool has an optional `port` parameter. So you can tell the agent, for example: "Use the app on port 8766." Each app generates its own token by default, and the MCP server reads the token file that belongs to the port.

