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
| [Deny patterns](security.md#deny-patterns) (comma list) | `fxpilot.deny`                                | `FXPILOT_DENY`       |                |
| Dangerous operations (default `true`)      | `fxpilot.dangerous`                           | `FXPILOT_DANGEROUS`  |                |
| Audit log (JSONL file, metadata only)      | `fxpilot.auditFile`                           | `FXPILOT_AUDIT_FILE` |                |
| Wait for an action before `pending` (ms, default 2000) | `fxpilot.actionTimeoutMs`         | `FXPILOT_ACTION_TIMEOUT_MS` |         |

An unsupported pattern in `fxpilot.deny` keeps the endpoint from starting: the message on stderr names it, and the application runs on without FxPilot.

The wait before `pending` starts when the FX thread starts the action. An action still queued behind a busy FX thread after 10 s (or after `fxpilot.actionTimeoutMs`, if longer) is cancelled with `ACTION_NOT_STARTED`.

The endpoint closes a connection that has not sent its complete request within 10 seconds.

The audit log records one line per write request (time, method, path, operation, selector, window, action) and the error code of failed requests. Requests rejected before authentication (wrong token, `Host` or `Origin`) are summarized, because any local process can send them: the first one per error code is written at once, later ones as a line with `"rejected": true` and a `count`, at intervals that grow from one minute to one hour. Paths are cut at 200 characters. The log never contains typed text, values or messages, and rotates to `<file>.1` at 8 MiB.

`GET /health` reports the version, the HTTP API version (`apiVersion`), uptime, request count, the last error code, the security posture (`readonly`, `dangerous`, `denyPatterns` as a number, `token`, `audit`) and any open modal dialogs; `GET /operations` lists the operations behind `/exec`, grouped into read, write and dangerous.

MCP server (`java -jar fxpilot.jar`):

| Environment variable | Meaning |
|---|---|
| `FXPILOT_URL` | Default endpoint, `http://127.0.0.1:8765` |
| `FXPILOT_TOKEN` | Static token for the endpoint in `FXPILOT_URL` (`token=<secret>`). Endpoints started with the default `token=auto` need no variable: the MCP server reads their token file. The token is never sent to a service the client merely named on another port. `none` accepts endpoints that run with `token=none`. |
| `FXPILOT_ALLOW_UNVERIFIED` | `true` also talks to endpoints of FxPilot 1.3 and older, which cannot prove their identity (default `false`) |
| `FXPILOT_TOKEN_DIR` | Directory of the token files, same default as the endpoint |
| `FXPILOT_TOOLS` | Tool profile: `core`, `standard` or `all`. Unset, `tools/list` offers the 17 `core` tools and the `standard` tools still run when called by name, in `fx_batch` and in replayed plans. Set `standard` to list record/replay, table, tree, menu and window tools. See [Tool profiles](tools.md#tool-profiles) |
| `FXPILOT_DANGEROUS` | `false` hides `fx_web`, `fx_property` and `fx_image`, rejects closing windows and tabs, reading the clipboard (also by pasting) and dangerous `fx_exec` operations, and lets the MCP server write plans, baselines and reports and read plans and baselines only below its working directory (symbolic links resolved) |
| `FXPILOT_EXEC` | `false` hides `fx_exec`, so only the tools of the active profile are reachable (on by default in 1.x) |
| `FXPILOT_JAVA` | Launcher scripts only: the Java 11+ executable that runs the MCP server, when `java` on `PATH` is older |

To drive an application on another machine, run the MCP server there and carry its stdio over SSH; see [remote-access.md](remote-access.md).

## Identity of the endpoint

While the app is not running, any local process, also one of another user, can listen on its port. Before each request the MCP server therefore sends a random challenge (`GET /proof?nonce=...`), and the endpoint answers with an HMAC-SHA256 over the challenge and its port, keyed with the token. The token and the request follow only after a correct answer, on the same connection.

| Situation | Result |
|---|---|
| Token known, correct proof | Every tool works, `fx_health` reports `"verified": true` |
| App runs with `token=none` | Refused with `ENDPOINT_UNVERIFIED` until the MCP server gets `FXPILOT_TOKEN=none`. An existing token file for the port still takes precedence |
| App uses FxPilot 1.3 or older | Refused until the app is updated or the MCP server gets `FXPILOT_ALLOW_UNVERIFIED=true` |
| Wrong proof, or no token known | Always refused |

`fx_health` still queries an endpoint that is refused, without sending the token, if the endpoint answers such requests. It then reports `"verified": false` and the reason as `verification`, and the notes appear as `unverifiedNotes`, because they may not come from the operator.

The challenge is answered without a token, so a local process can use it to test guesses for a static token offline. Use a long random value for a static token; generated tokens have 256 bits.

HTTP clients of your own are not affected: they send `X-FxPilot-Token` as before.

## Several apps at once

Each app gets its own port. By default, the global MCP server talks to the port from `FXPILOT_URL`, but every tool has an optional `port` parameter. So you can tell the agent, for example: "Use the app on port 8766." Each app generates its own token by default, and the MCP server reads the token file that belongs to the port.

