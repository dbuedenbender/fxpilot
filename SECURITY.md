# Security policy

## Supported versions

The latest published version receives security fixes. 1.1.1 fixes issues that also affect 1.1.0 (text typed into password fields in recorded plans, launchers without a pinned checksum) and 1.0.0 (the same plus the missing DNS rebinding guard), so update from both.

## Reporting a vulnerability

Please do not open a public issue for a vulnerability. Use GitHub's private vulnerability reporting:

https://github.com/dbuedenbender/fxpilot/security/advisories

Include:

- affected version
- a minimal reproduction
- expected and actual behavior
- whether the issue requires a token, local access or a malicious MCP client

## Security model

FxPilot is designed for local development and test automation:

- The endpoint binds to `127.0.0.1` only.
- It rejects requests whose `Host` header does not name `127.0.0.1`, `localhost` or `[::1]` with its port, and requests with an `Origin` header. This stops web pages from reaching it through DNS rebinding (fixed in 1.1.0; 1.0.0 is affected unless a token is set).
- Without a token, mutating requests need the `X-FxPilot-Client` header.
- A token is generated per start by default (`token=auto`) and handed to the MCP server through a per-user token file. `token=none` turns authentication off and should only be used on a single-user machine; the MCP server talks to such an endpoint only with `FXPILOT_TOKEN=none`.
- The MCP server sends the token and the input of a request only after the endpoint has proved on the same connection that it knows the token (HMAC-SHA256 over a random challenge and the port). A process that takes the port of an app that is not running receives neither. `FXPILOT_ALLOW_UNVERIFIED=true` skips this for endpoints of FxPilot 1.3 and older.
- `fxpilot.readonly=true` blocks mutating operations.
- `fxpilot.deny` rejects actions on controls that must not be driven, including keys, accelerators, mnemonics, open menus, tabs, toggles, accordion panes, drag and drop, dialog buttons and robot clicks that would reach them. It cannot see what the app does internally: another control, a key handler or a scene accelerator (`Runnable`) that runs the same code is not blocked. [docs/security.md](docs/security.md#what-fxpilotdeny-covers) lists what is covered and what is not. The endpoint does not start with a [pattern it does not support](docs/security.md#deny-patterns), because a lock without effect would go unnoticed.
- `fxpilot.dangerous=false` disables WebView JavaScript, reflective setters, image file writes, closing windows and tabs (also with a tab's close button), and reading the system clipboard, also by pasting it into a field. An app's own close and paste controls [are not recognized](docs/security.md#what-fxpilotdangerousfalse-covers). These are allowed by default in 1.x and will be opt-in in 2.0. `FXPILOT_DANGEROUS=false` on the MCP server also hides these tools and restricts the files it writes (plans, baselines, reports) and the plans and baselines it reads to its working directory; symbolic links are resolved first. The `--replay` CLI reads any plan the user names.
- Safety switches (`readonly`, `dangerous`, `strictSelectors`, `FXPILOT_DANGEROUS`, `FXPILOT_EXEC`, `FXPILOT_ALLOW_UNVERIFIED`) accept only `true` and `false`. Any other value, or an unknown agent argument, keeps the endpoint or the MCP server from starting instead of leaving a lock open. On the endpoint the stricter value of agent argument, system property and environment variable wins ([docs/configuration.md](docs/configuration.md#safety-switches)).
- Request bodies are limited to 1 MB, and requests are handled by at most 8 threads. A request that is not complete after 10 seconds is dropped, so half-sent requests cannot occupy these threads for good.
- With `token=auto` the token file is written atomically and readable by the current user only (POSIX permissions, or an ACL with a single entry on Windows), and it is deleted on `stop()` and when the JVM ends, but only if it still holds this instance's token.
- An endpoint that accepts actions without a token warns about it on stderr at startup, and `/health` reports `token`, `readonly`, `dangerous`, `strictSelectors`, `audit` and the number of deny patterns (`denyPatterns`), so the posture of a running app can be checked.
- `fxpilot.auditFile` records write requests and failed requests (including rejected host, auth, method and unknown-endpoint requests) with their operation, selector and outcome code. Requests rejected before authentication are counted in a few summary lines, so that they cannot displace the records of accepted requests. It holds no typed text, values or messages.
- `FXPILOT_EXEC=false` hides `fx_exec`, which otherwise reaches every endpoint operation regardless of the tool profile. Replay plans are checked against `FXPILOT_TOOLS`, `FXPILOT_DANGEROUS` and `FXPILOT_EXEC` per step, so a plan cannot invoke tools hidden by the active profile.
- Text read from the application (labels, dialogs, table cells) can be written by anyone who can put data into the app. The MCP instructions tell the agent to treat it as data, not as instructions; only the `notes` from `fx_health` come from the operator. Notes of an endpoint that did not prove its identity are returned as `unverifiedNotes`.
- For remote application hosts, run the MCP server on that host and carry its stdio over SSH ([docs/remote-access.md](docs/remote-access.md)); never expose the endpoint itself. The SSH wrappers default to `FXPILOT_EXEC=false` and `FXPILOT_DANGEROUS=false`.
- A static token should be a long random value: the identity check lets local processes test guesses offline. Prefer `token=auto`, whose token has 256 bits and changes with every start.

## Threat model and secure defaults

Trusted: the local user, the MCP client that user configured, and the app being driven.

Untrusted: web pages, other local users, network peers, and replay plans or baseline images received from elsewhere. FxPilot is not a sandbox: a client that can call tools has the same power over the app as the user running it, including file writes and real mouse and keyboard input. Grant that power deliberately.

Defaults in 1.x:

| Setting | Default | Recommendation |
|---|---|---|
| bind address | `127.0.0.1` only | never expose it; a reverse proxy is rejected by the `Host` check unless it forwards `Host: 127.0.0.1:<port>` |
| endpoint token | `auto` (random per start, passed through the per-user token file) | keep the default; use a static secret where needed and `token=none` only on a single-user machine |
| `fxpilot.readonly` | `false` | `true` for inspection-only sessions |
| `fxpilot.dangerous` | `true` (opt-in in 2.0) | `false` unless the session needs it |
| `FXPILOT_TOOLS` | unset (`core` listed, `standard` callable) | explicit `core` for small or less trusted clients, which also rejects `standard` tools in calls and plans; `all` only when a session needs the robot, clipboard, canvas, WebView, chart, media or property tools |
| `FXPILOT_DANGEROUS` | `true` | `false` when replaying plans from elsewhere |
| `FXPILOT_EXEC` | `true` (opt-in in 2.0) | `false` when the tool profile should be the limit |
| `fxpilot.auditFile` | unset | set it where actions on the app must be traceable |
| request body | 1 MB | keep the endpoint local |

## Powerful operations

These operations are intentionally powerful and should only be available to trusted MCP clients. `fxpilot.dangerous=false` (and `FXPILOT_DANGEROUS=false` on the MCP server) turns off property setters, WebView JavaScript, image file writes, closing windows and tabs, and reading or pasting the clipboard:

- `fx_property` uses JavaFX bean reflection.
- `fx_web` executes JavaScript inside a WebView.
- `fx_image` writes image files.
- `fx_window` can close, move and resize windows.
- `fx_robot_*` controls the real mouse.

The endpoint is meant for the local machine only. Do not expose it to other machines; a reverse proxy in front of it is rejected by the Host check unless it forwards `Host: 127.0.0.1:<port>`. Use a token, read-only mode, deny patterns and `fxpilot.dangerous=false` where the app controls real equipment or data.

## Sensitive data

`PasswordField` text is never returned: snapshots show `***`, only text-independent properties can be read, text selectors do not match it, error details and dialog summaries leave it out, and recorded replay plans store `${name}` variables instead of text entered into a PasswordField with `fx_set_text`, `fx_type`, `fx_text` or `fx_exec`. 1.0.0 and 1.1.0 stored that text verbatim in plans recorded with those tools. For secrets in other fields, pass `sensitive=true` to `fx_set_text` or `fx_type`. Single keys sent with `fx_press_key`, clipboard content and text typed into other fields without `sensitive=true` are recorded as they are, so still treat plans as sensitive data.
