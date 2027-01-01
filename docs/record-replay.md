# Record & Replay

## Record & Replay

A driven run can become a regression test. Record the actions while Claude works:

```
fx_record_start(name="checkout")
fx_set_text(selector="nameField", text="Sample Inc.")
fx_assert(selector="nameField", text="Sample Inc.")
fx_click(selector="okButton")
fx_assert(selector="resultLabel", text="Saved")
fx_record_stop(file="fxpilot/checkout.json")
```

Replay the plan against a running app, via the agent or from a normal shell:

```bat
java -jar fxpilot.jar --replay fxpilot\checkout.json
java -jar fxpilot.jar --replay fxpilot\checkout.json --port 8766 --delay 500 --continue-on-error
```

Or as an MCP tool: `fx_replay(file="fxpilot/checkout.json")`.

| Exit code | Meaning |
|---|---|
| 0 | Every step passed (or `--dry-run`, `--list-steps` or `--help` succeeded) |
| 1 | A step failed, or the plan cannot run: unreadable file, no steps, unsupported `planVersion`, missing variable, or an unknown or disabled tool in `--dry-run` |
| 2 | Wrong command line (unknown option, missing value), `--var-env` or `--var-file` without a value to read, an invalid [safety switch](configuration.md#safety-switches) or a malformed plan |

An unknown first argument such as `--reply` prints the usage and exits with 2 instead of starting the MCP server. `--help` lists all options.

Replay supports variables and CI-friendly reporting:

```bat
java -jar fxpilot.jar --replay fxpilot\checkout.json --var customer="Sample Inc." --retry 3 --screenshot-on-failure --report fxpilot\replay.xml
```

`--var key=value` replaces `${key}` in step arguments (once: a value that contains `${other}` is typed as it is), `--screenshot-on-failure` writes `fxpilot/failure-step-N.png`, and `--report` writes a JUnit XML file, also when the plan cannot run, e.g. because a variable is missing. The report has one testcase per step with its time in seconds. Steps that did not run because an earlier one failed are listed as skipped. A character that XML does not allow appears as `\u0001`.

Pass passwords and other secrets with one of these options (new in 1.4), because other users of the machine can read `--var` in the process list and the shell keeps it in its history:

```bat
java -jar fxpilot.jar --replay fxpilot\login.json --var-env password=APP_PASSWORD
java -jar fxpilot.jar --replay fxpilot\login.json --var-file password=C:\secrets\app-password.txt
```

`--var-env key=NAME` reads the environment variable `NAME`. `--var-file key=path` reads a UTF-8 file and removes one line end at its end (and a byte order mark at its start). A variable that is not set, a file that cannot be read and an empty value end the run with exit code 2 before the first step. The message names the key only, not what follows the `=`.

The output, the result of `fx_replay` and the JUnit report show `${password}` in place of the value of every variable that the plan lists under `secrets` or that came from `--var-env` or `--var-file`. This includes the JSON, XML and URL encoded value, a value without its line breaks, and the start of a value that was cut off with `...`. Any other form that the application makes of the value is not recognised. A very short secret is replaced inside other words too, which can make a message hard to read. `--screenshot-on-failure` saves the window as it is, with everything visible in it.

`--retry` repeats a failing step. Checks, reads and `fx_screenshot_diff` are repeated after every error. A step that changes the UI is repeated only after an error that shows it did not start (`NODE_NOT_FOUND`, `NODE_DISABLED`, `ACTION_NOT_STARTED`, app not reachable, ...), the same rule as `fx_retry`, so a click that failed half-way does not fire twice.

A replay never creates or overwrites the baselines of `fx_screenshot_diff`: a missing baseline fails the step, and `update=true` in an older plan is ignored. Recordings no longer contain `update`. To write the baselines, run the plan once with `--update-baselines` (`fx_replay(updateBaselines=true)`) and check the images. A direct `fx_screenshot_diff` call still creates a missing baseline.

`fx_assert` and `fx_wait_for` reject arguments they do not know, so a misspelled check fails instead of passing unchecked. `timeoutMs`, `sensitive`, `comment`, `description` and `note` are accepted without effect where a tool does not use them. `visible` means visible in the scene: a node in a hidden parent is not visible.

Text entered into a `PasswordField` with `fx_set_text`, `fx_type`, `fx_text` or `fx_exec` is not written to the plan. The recording stores `${<fx:id>}` instead (`${password}` if the field has no usable id, `${password2}` for a second, different text) and lists these names under `secrets`. Secrets in ordinary text fields (a PIN, an API key) are marked by the caller: `fx_set_text(selector="pin", text="4711", sensitive=true)` records `${password}` the same way. A replay without all of them fails before the first step: pass them with `--var-env password=APP_PASSWORD`, `--var-file password=path` or `fx_replay(variables={"password": "..."})`. The same holds for every other `${name}` in the plan, so a forgotten `--var` never types a literal placeholder into the application.

`fx_record_stop` also replaces the known secret values in the other steps, for example in an `fx_assert` that checks the text. An argument that equals a secret is always replaced. Inside a longer text, a secret of six or more characters is replaced anywhere, one of four or five characters only as a whole word, and a shorter one not at all. `fx:id` and CSS selectors, column, key and file names are left alone. A value that the application transforms, or that was typed in several parts, is not recognised: check a plan before you commit it.

A `uid=` selector is only valid in the application run that issued it. The recording replaces it with `id=`, `accessible=`, `text=`, `tooltip=` or, as a last resort, a positional `ref=`. A `ref=`, or a `uid=` without a replacement, is listed under `warnings` in the plan and in the answer of `fx_record_stop`.

## Human-interaction recording

To capture what a developer does by hand in the real JavaFX app, start the recorder with `source="user"` (the default source stays `"agent"` and records MCP tool calls exactly as before):

```
fx_record_start(source="user", name="checkout")
... click, type and select in the application ...
fx_record_pause()          # optional: flush pending text edits and ignore events
fx_record_resume()         # optional: capture again
fx_record_discard()        # optional: drop the recording
fx_record_stop(file="fxpilot/checkout.json")
```

`fx_record_stop` returns the same `planVersion=1` JSON plan as an agent recording, or writes it to `file` (the retry rules for an invalid or forbidden path are the same). Replay it unchanged with `fx_replay` or `java -jar fxpilot.jar --replay fxpilot\checkout.json`. A user plan also carries `"source":"user"` and, when needed, `"skipped"` with one entry per skipped action and `"warnings"` for best-effort coordinate fallbacks (`action`, `reason`, optional `target`). The stop result lists the same reports. The endpoint routes behind these tools are `POST /record/start?name=...`, `GET /record/status`, `POST /record/pause`, `POST /record/resume`, `POST /record/discard` and `POST /record/stop`; stop returns an envelope `{"status":"stopped","name":...,"steps":N,"secrets":[...],"skipped":[...],"warnings":[...],"plan":{...}}`.

What is recorded (verified selectors are resolved at record time, not replayed by position unless `ref=` is the only reliable choice):

- Primary clicks on buttons, hyperlinks and other `ButtonBase` controls (`fx_click`); `CheckBox`, `ToggleButton` and `RadioButton` state changes and custom controls exposing a public writable `selectedProperty()` (`fx_set_checked`). Clicks on other actionable controls and custom controls — a node with an `onMouse*` handler, a custom application node/control subclass (outside `javafx.*`), or a custom selected-property control — are recorded as `fx_click` with `mode="mouse"`, so replay runs the full mouse pipeline and the control's own handlers (including handlers added with `addEventHandler`). Clicks on pure decorative standard containers without handlers are ignored.
- Text input in `TextField`, `TextArea`, `PasswordField` and other `TextInputControl`s is coalesced into one `fx_set_text` per editing session. `ENTER` commits with `commit="enter"`, `TAB` commits with `commit="tab"`, and focus loss, pause, stop or a later action commit with `commit="focus"`. Text that did not change is skipped. Inline table-cell editors become `fx_table(action="cellSet")`.
- Single selection in `ComboBox`, `ChoiceBox`, `ListView` and `TreeView` uses `fx_select` (preferring the item text when unique, else the index); single `TableView`/`TreeTableView` row selection uses `fx_table(action="select")` with a unique `Column=Value` row condition when possible, else the row index; double-clicks on table cells use `fx_table(action="click", clicks=2)`. `TabPane` changes use `fx_tab` with the tab text. Multi-selection in `ListView`, `TableView`, `TreeView` and `TreeTableView` is recorded as one `fx_selection(action="rows", indices="0,2", force=true)` step, and clearing a list/table/tree selection as `fx_selection(action="clear")`. Selection changes made by one user dispatch are coalesced into the final selection state.
- Non-text key presses are recorded as `fx_press_key` (`key` and `modifiers="SHIFT"` when applicable) and `CTRL`/`ALT`/`META` combinations as `fx_hotkey` (e.g. `CTRL+SHIFT+S`). Keys target the focused node at replay time (no selector). Plain typed characters are left to text coalescing and are not key steps; `BACK_SPACE`/`DELETE` inside a text editor are also left to the text step. `ENTER` that commits a pending text edit produces only the `fx_set_text(commit="enter")` step. A key matching a current menu item accelerator is left to the semantic menu action instead of recording both.
- `MenuBar` entries (`fx_menu` with `selector` and `path` such as `File > Export > PDF`), `MenuButton` entries (`fx_click_menu` with the button selector and the path inside its items) and context-menu entries of nodes (`fx_context_menu` with the owner selector and item). Clicked popup entries are resolved from the live menu model at click time (including items added after recording started); menu item activation handlers are also attached to dynamically added items. Menu accelerators record their menu action.
- `Canvas` clicks record local canvas coordinates (`fx_canvas(action="click", x=..., y=...)`). `WebView` clicks hit-test the DOM at the click point in JavaScript and record a semantic `fx_web(action="click", css="<unique selector>")`; when no semantic selector can be produced, a relative viewport-coordinate `fx_web(action="execute")` fallback is written and listed under `warnings`. No absolute screen coordinates are stored.
- Node-to-node drags use `fx_drag` with resolved source and target selectors. Canvas, WebView and internal (same-node) drags use `fx_robot_drag` with scene coordinates relative to the window and a `warnings` entry noting that coordinate-based replay is layout/DPI-sensitive best effort. Deny-list checks apply to drag sources and targets as well.

Selector priority: an `fx:id` (`id` for simple lowercase ids, `id=<fx:id>` for literal ids, `id=<id>@<n>` for duplicate ids, with the index verified) first, then `accessible=`, `label=` (only from `Label.labelFor`, never from an [inferred](tools.md#fields-found-by-their-label) field), `text=`, `tooltip=`, `role=` (only when unambiguous), and finally a positional `ref=` path. The chosen selector is resolved back to the exact node before it is written; `uid=` handles are per-JVM and never recorded. Anything that still cannot be mapped is skipped and reported instead of writing a broken step.

Secrets: `PasswordField` text is always replaced by a `${variable}` (the field's `fx:id` when usable, else `password`, `password2`, ...; the same field and text reuse the same variable) and listed under `secrets`. Ordinary text inputs can be marked as sensitive with `node.getProperties().put("fxpilot.sensitive", true)`, the style class `fxpilot-sensitive` (on the field or an ancestor), or an `fx:id` containing `password`, `secret`, `token`, `passwd` or `credential` (or starting/ending with `pin`); they get the same `${password...}` redaction and `sensitive=true` in the step. Clear secret text never appears in the plan, skipped report, warnings or error message. As with agent recordings, replay requires all listed variables before the first step.

Deny list and read-only mode: every recorded click, toggle, selection, tab, drag and menu entry is checked against `fxpilot.deny`; denied actions are skipped and reported, never recorded. Recording is observational, so `/record/*` remains available with `fxpilot.readonly=true` (normal driving actions stay blocked with `READ_ONLY`), and calls still require a POST and the usual token/host checks. Pause flushes pending text edits and selections first; actions while paused are ignored; discard clears steps and listeners and reports `discardedSteps`; conflicting control calls (starting while recording, pausing twice, stopping while idle) return `409 CONFLICT`. If the application was restarted during a recording, `fx_record_stop` reports that the steps are lost and ends the recording, and `fx_record_discard` always ends it on the MCP side, so a new one can start.

Attribution and caveats: property, selection and text changes are attributed to a user input dispatch (mouse or key event); the flag stays set through synchronous handler side effects of that dispatch and is cleared on the next event-loop turn. Later asynchronous `Platform.runLater`, `Timeline` or background-task updates are ignored, and FxPilot's own endpoint/replay actions remain ignored via the synthetic-event guard. Synchronous side effects of a user gesture (a button handler updating a field or selection) are recorded. All showing normal windows (stages, dialogs, new windows opened while recording) and popup windows are tracked; popup menu entries are resolved through the live menu model (with the model's `ActionEvent` handlers as fallback), and controls added to an existing scene later are tracked when focused for text input. Coordinate-based `fx_robot_drag` and WebView fallback steps remain layout/DPI-sensitive; the custom-control click heuristic records explicit mouse handlers and application-defined node/control subclasses while ignoring purely decorative standard containers without handlers; `fx_canvas`/`fx_web`/`fx_drag` plan steps replay according to the active tool profile (use `FXPILOT_TOOLS=all` where those tools are hidden). `fx_record_start(source="user")` rejects a second recording in either mode, and `fx_record_pause`/`fx_record_resume`/`fx_record_discard` work for both agent and user recordings (an agent recording ignores MCP calls while paused).

Check a plan (its format, variables and whether its tools exist and are enabled) without touching the application, e.g. in a CI job before the app is up:

```bat
java -jar fxpilot.jar --replay fxpilot\checkout.json --dry-run --var customer=x
java -jar fxpilot.jar --replay fxpilot\checkout.json --list-steps
```

`fx_replay` accepts the same as `dryRun` and `listSteps`, and returns its result also as `structuredContent` (`status`, `passed`, `failed`, `durationMs` and the failing steps).

- Agent recordings capture mutating tools (`fx_click`, `fx_set_text`, `fx_select`, `fx_set_value`, `fx_press_key`, ...), `fx_wait_for`, `fx_screenshot_diff` and passing `fx_assert` calls. Reads and plain screenshots are not recorded. User recordings capture the semantic actions listed above instead.
- The plan stores selectors and arguments, not node references, so it survives UI rebuilds as long as the selectors stay valid. If an `fx:id` changes, re-record.
- The `port` argument is not recorded, so one plan runs against any app instance; `--port` overrides the target for replay.
- `fx_robot_click` and `fx_robot_drag` record scene coordinates relative to the window (not absolute screen coordinates) and are sensitive to layout and display scaling.
- Default delay between steps is 300 ms. Use `--delay 0` / `delayMs: 0` only for fully synchronous UIs.
- Plan format: `{"fxpilot":"<version>","planVersion":1,"name":"...","createdAt":"...","steps":[{"tool":"fx_click","args":{...}}]}`. Plans without `planVersion` (recorded by 1.0 and 1.1) are version 1; a plan with a newer `planVersion` is rejected instead of being half understood. Recordings may add `"secrets"` and `"warnings"`, user recordings also `"source":"user"` and `"skipped"`; replay ignores the extra fields.
- **Recordings contain the text you type into ordinary fields.** Passwords, sensitive-marked fields and agent `sensitive=true` text become `${variable}` placeholders, but ordinary fields are recorded as typed; do not commit plans with sensitive data.

