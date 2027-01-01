# Error codes

## Error codes

Every error response carries a stable `code` next to the human-readable message:

```json
{"error": "No node matches selector 'okButton'", "code": "NODE_NOT_FOUND"}
```

| Code | HTTP | Meaning |
|---|---|---|
| `BAD_REQUEST` | 400 | A required parameter is missing, or the form encoding is malformed |
| `UNAUTHORIZED` / `FORBIDDEN` | 401 / 403 | Missing token or missing `X-FxPilot-Client` |
| `ENDPOINT_UNVERIFIED` | - | Reported by the MCP server, not by the endpoint: the process on the port did not prove that it knows the token, so neither the token nor the request was sent. See [Identity of the endpoint](configuration.md#identity-of-the-endpoint) |
| `UNKNOWN_ENDPOINT` | 404 | Unknown path |
| `METHOD_NOT_ALLOWED` | 405 | Action called with GET |
| `BODY_TOO_LARGE` | 413 | Body above 1 MB |
| `INVALID_SELECTOR` | 400 | Selector empty or malformed |
| `NODE_NOT_FOUND` | 404 | No node matches the selector |
| `NODE_AMBIGUOUS` | 409 | Selector matches several nodes (strict mode), or a row condition matches several rows |
| `STALE_UID` | 404 | The node behind a `uid=` handle is gone or no longer showing |
| `WINDOW_NOT_FOUND` | 404 | Window index does not exist |
| `ITEM_NOT_FOUND` / `ROW_NOT_FOUND` / `TAB_NOT_FOUND` | 404 | Combo/list/table/tab entry missing, or `actionStatus` does not know the `actionId` |
| `TREE_ITEM_NOT_FOUND` / `MENU_NOT_FOUND` | 404 | Tree item or menu missing |
| `UNSUPPORTED_NODE` | 400 | Action not supported by this control |
| `NOT_SCROLLABLE` | 400 | Node has no scroll bar |
| `INVALID_KEY` / `INVALID_VALUE` / `INVALID_NUMBER` | 400 | Bad key, value or number |
| `NODE_DISABLED` / `NO_CHILDREN` | 409 | Menu item disabled / tree item has no children |
| `CONFLICT` | 409 | The request does not fit the current state: a recording is already running or none is, or the image file exists and `overwrite=true` is missing |
| `NODE_HIDDEN` | 409 | Node is not visible in the scene graph |
| `UNSUPPORTED_ACTION` | 400 | Operation is not possible for this control |
| `TABLE_TOO_SLOW` | 422 | Reading the shown cell text of a table took longer than 5 s; pass `raw=true` or read fewer rows (`from`/`to`/`limit`) |
| `PROPERTY_NOT_FOUND` | 404 | JavaFX property does not exist |
| `PROPERTY_NOT_ACCESSIBLE` | 403 | Property getter of a class whose package the app's module does not export to FxPilot |
| `WINDOW_ACTION_FAILED` | 400 | Window action is not possible (not a Stage) |
| `WEB_NOT_AVAILABLE` | 400 | Node is not a WebView / WebView is unavailable |
| `CHART_NOT_FOUND` / `CANVAS_NOT_FOUND` | 400 | Node is not a chart/canvas |
| `MEDIA_NOT_AVAILABLE` / `IMAGE_NOT_FOUND` | 400 | No MediaPlayer / no image |
| `INVALID_OPERATION` | 400 | Unknown extended operation name |
| `READ_ONLY` / `NODE_DENIED` | 403 | Read-only mode / selector denied by `fxpilot.deny` |
| `DANGEROUS_DISABLED` | 403 | Operation disabled by `fxpilot.dangerous=false` |
| `HOST_REJECTED` / `ORIGIN_REJECTED` | 403 | Request not addressed to `127.0.0.1:<port>`, or sent by a web page (DNS rebinding guard) |
| `TOOLKIT_NOT_RUNNING` | 503 | JavaFX toolkit is not running yet |
| `FX_THREAD_TIMEOUT` | 504 | FX thread busy for more than 10 s. The message says whether the request was dropped before it started or had started and may still finish |
| `ACTION_NOT_STARTED` | 503 | The FX thread was busy for 10 s (or `fxpilot.actionTimeoutMs`, if longer), so the action was cancelled in the queue. Nothing happened and it will not run later; retrying is safe |
| `INTERRUPTED` | 500 | The endpoint was stopped while the request waited for the FX thread. An action may have started |
| `INVALID_VALUE` | 400 | Also: a boolean parameter that is not `true` or `false` (`checked=yes` is rejected instead of read as `false`) |
| `ACTION_FAILED` / `INTERNAL_ERROR` | 500 | Handler threw / unexpected error |

An invalid configuration has no code, because nothing is running that could answer: the endpoint does not start, and the
MCP server exits with 2. Both name the setting on stderr, see [Safety switches](configuration.md#safety-switches).

An action that has started but not returned within `fxpilot.actionTimeoutMs` is no error: the answer is
`"status": "pending"` with `"started": true` and `pendingReason` `modal-dialog` or `handler`. Do not repeat it.

A pending answer carries an `actionId`, because the handler can still fail after the answer:

```
GET /exec?op=actionStatus&actionId=3f2a9c01-7          # fx_exec(op="actionStatus", args={actionId: "3f2a9c01-7"})
{"actionId": "3f2a9c01-7", "status": "failed", "durationMs": 3004, "code": "ACTION_FAILED",
 "message": "The action failed after it was answered with pending: java.lang.IllegalStateException at com.acme.OrderForm.save(OrderForm.java:42). ..."}
```

`status` is `running`, `done` or `failed`. The operation only reads and does not use the FX thread, so it also answers
while the handler blocks it. `GET /health` lists the last five failures as `failedActions`, for sessions without
`fx_exec` (`FXPILOT_EXEC=false`). The endpoint keeps the last 100 pending actions of the current run of the
application; other ids give `ITEM_NOT_FOUND`. `message` names the exception types and the place in the code, not the
exception's own text: applications put typed input into such messages, and the entry outlives the request. The full
text is on the application's stderr.

`TOOLKIT_NOT_RUNNING` and `FX_THREAD_TIMEOUT` are typical right after the application starts, while it builds its
first window or loads its context on the FX thread. `fx_wait_for_window` and `fx_wait_for` count them as "not yet" and
keep polling until their `timeoutMs`; every other tool fails at once. So after starting an application, call
`fx_wait_for_window` first (e.g. `timeoutMs=90000`) and only then `fx_health` or other tools.

