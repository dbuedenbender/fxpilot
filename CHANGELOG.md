# Changelog

## [Unreleased]

### Added

- The Java agent retries a busy port for 10 seconds, so the endpoint comes back when an app restarts itself.
- `--update-baselines` (`fx_replay updateBaselines=true`) rewrites screenshot baselines during a replay. `--help` prints
  the options and the exit codes: 0 passed, 1 a step failed or the plan cannot run, 2 wrong command line or malformed
  plan.
- `GET /proof` lets a client check that an endpoint knows its token. `fx_health` reports the result as `verified`.
- `FXPILOT_ALLOW_UNVERIFIED=true` for apps that embed FxPilot 1.3 or older, see *Changed*.
- `fx_get_node`, `fx_get_tree` and `fx_get_view` report `shownValue`, and the first two also `shownItems`, when a
  ComboBox, ChoiceBox or ListView shows other texts than `toString()`.
- JSON-RPC batches for clients that negotiate MCP 2025-03-26.
- The Java agent accepts `readonly`, `dangerous` and `strictSelectors`, e.g.
  `-javaagent:fxpilot.jar=port=8765,readonly=true,dangerous=false`. The endpoint prints the switches in effect at startup,
  and `/health` reports `strictSelectors` and the number of deny patterns (`denyPatterns`).
- `fxpilot.deny` supports a bare fx:id, `id=`, `text*=`, `tooltip=`, `accessible=`, `label=` (each also with `*=`) and
  `role=`. `docs/security.md` lists every form.
- A `pending` answer has an `actionId`. The read operation `actionStatus` reports whether that action is running, done or
  failed, also while the FX thread is busy, and `fx_health` lists the last failures as `failedActions`.
- `label=Street` also finds a field whose `Label` is not linked with `setLabelFor()`, when the layout leaves no doubt: the next
  cell of a `GridPane` row, or the nearest field after or below the label. Results carry `labelInferred: true`, and actions
  add a warning. Linked labels win, strict selectors infer nothing, and a recording stores a stable selector instead. A
  colon at the end of the caption and mnemonic markup no longer matter.
- `--replay` accepts `--var-env name=ENVIRONMENT_VARIABLE` and `--var-file name=path`, so a password is not visible in the
  process list or the shell history. A missing or empty source exits with 2.
- `scripts/install-claude-code.sh` and `scripts/install-claude-desktop.sh` set up FxPilot on Linux and macOS with the
  options of the Windows installers. They register `fxpilot-mcp.sh`, so every start verifies the jar. The Claude Desktop
  installer backs up `claude_desktop_config.json`, keeps other servers and stops if the file is not valid JSON.
- `fxpilot-mcp.sh --print-jar` downloads and verifies the jar and prints its path without starting the server.
- CI runs the full test suite on JDK 17 with JavaFX 17 and on JDK 25 with JavaFX 25, starts the endpoint on JDK 11 with
  JavaFX 11 and 17, and builds the Gradle example.

### Changed

- **Default tool profile: `tools/list` offers the 17 `core` tools when `FXPILOT_TOOLS` is unset** (it offered the
  44 `standard` tools). Fewer tool definitions cost less context and make the model's choice easier. No tool was
  removed or renamed, and the explicit profiles are unchanged: `FXPILOT_TOOLS=standard` still lists 44 tools and
  `FXPILOT_TOOLS=all` 60. With the default, the `standard` tools are only unlisted: they still run when a client
  calls them by name, inside `fx_batch`/`fx_retry` and as steps of a replayed plan, so existing plans replay
  unchanged with `java -jar fxpilot.jar --replay`. **To have the agent record and replay plans or use the table,
  tree, tab, menu, window and scroll tools, set `FXPILOT_TOOLS=standard`.** An explicit `FXPILOT_TOOLS=core` stays
  strict and rejects `standard` tools in calls and plans. The Claude Desktop extension and the Claude Code plugin
  no longer prefill `standard`; leave the setting empty for the new default. The remote SSH wrapper keeps its
  explicit `standard` default. The MCP instructions name the tools a `core` session hides.
- **The MCP server refuses endpoints that cannot prove their identity** (`ENDPOINT_UNVERIFIED`). Another local process
  could take the port of an app that is not running and receive the token and typed text. Opt-outs: set
  `FXPILOT_TOKEN=none` for an app started with `token=none`, and `FXPILOT_ALLOW_UNVERIFIED=true` for an app that embeds
  FxPilot 1.3 or older, or update its jar.
- **Safety settings are strict, and an invalid one prevents the start.** `readonly`, `dangerous`, `strictSelectors`,
  `FXPILOT_DANGEROUS`, `FXPILOT_EXEC` and `FXPILOT_ALLOW_UNVERIFIED` accept only `true` and `false`; an unknown agent argument
  or an unsupported `fxpilot.deny` pattern is an error as well. The endpoint then does not start (the application runs
  on), and the MCP server and `--replay` exit with 2. To keep the old behaviour, write `false` instead of values such as
  `yes` or `1` that were read as `false`, and remove the arguments and patterns that had no effect.
- **The stricter value of a safety switch wins** when it is set in several places: `-Dfxpilot.readonly=false` no longer
  overrides `FXPILOT_READONLY=true`.
- **`fxpilot.deny` locks more than before.** A type name also locks subclasses, including anonymous ones, so `Button`
  covers `class DangerButton extends Button` and `Pane` nearly every layout with its content. `text=` also matches the
  caption without its mnemonic underscore.
- With `strictSelectors=true`, keys, drags, menus, context menus, `fx_set_expanded`, the target of `fx_scroll_to`, WebView
  scripts and image export also reject an ambiguous selector. Without it they answer with `matches` and a warning.
  `fx_press_key` and `fx_context_menu` honor `requireVisible` and `requireEnabled`, which they used to ignore.
- `settleMs` ends as soon as a new modal dialog is open. Without one the full time still passes.
- The JUnit report has a `time` per testcase and suite and lists the steps after a failure as skipped; `tests` counts all
  steps of the plan.
- The tool definitions are shorter: `tools/list` has 22 % fewer characters for `standard` and 24 % fewer for `core`. Read
  tools no longer offer `settleMs`, `requireVisible` and `requireEnabled`, which they always ignored; calls that pass them
  still work.
- **A replay no longer creates or overwrites screenshot baselines.** A missing baseline fails the step, and `update=true`
  in a plan is ignored. Before, such a step passed without comparing anything. Use `--update-baselines`.
- `fx_assert` and `fx_wait_for` reject unknown arguments and `propertyValue` without `property`; both used to pass.
  `visible` means visible in the scene, so a node in a hidden parent is not visible, and `enabled=true` in `fx_wait_for`
  also requires visibility.
- `--retry` and `retries` repeat an action only after errors that show it did not start, like `fx_retry`.
- A plan without steps fails. `--dry-run` rejects unknown and disabled tools. An unknown command-line argument exits
  with 2; it used to start the MCP server.
- An action that the FX thread does not start within 10 s (or `fxpilot.actionTimeoutMs`, if longer) is cancelled with the
  new code `ACTION_NOT_STARTED`. It used to answer `pending` and run later. `pending` now carries `started: true`.
- Clicking a disabled node still answers `done`, now with a `warning`; `requireEnabled=true` gives `NODE_DISABLED`.
- `expandedItems` of a tree lists only items whose parents are expanded.
- Invalid tool arguments are returned as tool results with `isError`, and replies are sent when they are ready, not in
  request order. Actions still run in order.
- The MCP instructions recommend only tools that the active profile lists.
- The Claude Desktop installers keep a timestamped backup per run instead of overwriting one `.bak`.
- `scripts/pin-release` updates every file that names a version or hash. The build also checks branch coverage and a
  minimum line coverage per class.

### Security

- **`fxpilot.deny` patterns no longer fail silently.** Only `#id`, `.styleClass`, `text=` with the exact text property and
  the exact type name locked anything; `deleteAll`, `id=deleteAll` or `text*=Delete` were accepted and locked nothing. All
  documented forms now work, and an unsupported or incomplete pattern keeps the endpoint from starting.
- **Safety switches no longer fall open silently.** `readonly=true` in the agent arguments was ignored, `FXPILOT_READONLY=yes`
  meant `false`, and `FXPILOT_DANGEROUS=no` left the dangerous tools on.
- A rejected `fx_set_text` or `fx_type` leaves the field unchanged. The denied commit key or accelerator was detected only
  after the text had been written or cleared.
- Replay output, the `fx_replay` result and the JUnit report show `${name}` in place of secret values, also JSON, XML or
  URL encoded. A rejected replay command line no longer repeats arguments that may be part of a password.
- CodeQL code scanning for the Java sources on pushes, pull requests and weekly, and a dependency review that fails
  pull requests adding dependencies with high-severity advisories.
- `fxpilot.deny` also covers entries of an open menu (clicks, ENTER and SPACE), tab headers and the tab overflow menu,
  keys that select a denied tab, toggle or accordion pane, `fx_accordion`, popups of denied combo boxes and date pickers,
  `fx_menu` without a selector on a denied menu bar, denied top-level menus, denied table cell nodes, and typed text that
  matches an accelerator without modifiers. `docs/security.md` lists what the setting covers and what it does not.
- `fxpilot.dangerous=false` also rejects pasting, because pasted text makes the clipboard readable, and closing a tab
  with its close button or a middle click. Paste keys such as CTRL+V are rejected in every control.
- The token and the input of a request are sent only after the endpoint's proof, on the same connection. Notes of an
  unverified endpoint are returned as `unverifiedNotes`.
- Secrets marked with `sensitive=true` are replaced in all steps of an agent recording, including later assertions and
  waits, which used to store them in clear.
- Requests rejected before authentication are counted in the audit log, so they cannot displace accepted ones.
- Requests that are not received completely within 10 s are dropped; eight half-sent requests used to block the endpoint.
- With `FXPILOT_DANGEROUS=false`, network, device and outside paths are rejected before any file access.
- The launchers and installers verify the cached jar on every start and download it again when it does not match. The
  Maven wrapper verifies the Maven distribution.
- The release workflow publishes only after the whole build passed on the tagged commit, builds the Claude Desktop bundle
  from locked npm packages in a job without secrets, and never replaces the assets of a published release.

### Fixed

- **`fx_select` replaces the selection of a multi-select table, list or tree.** It added the row or item to what was
  selected, so after `fx_select` a TableView, ListView, TreeView or TreeTableView with `SelectionMode.MULTIPLE` had
  two rows selected and the application acted on both. `fx_select` now selects only the given row or item, like a
  plain click; `fx_selection` stays the tool for selecting several. Starting a cell editor selects only its row.
- **`fx_table action=rows where=...` searches the whole table.** `matches` held only the matching rows inside the
  requested page, so with `limit` or `from`/`to` a row outside the page was never found. `from`, `to` and `limit`
  now page the returned rows only.
- **`fx_wait_for_window` and `fx_wait_for` keep waiting while the app starts.** `TOOLKIT_NOT_RUNNING` (the JavaFX
  toolkit is not up yet) or a single request that timed out with `FX_THREAD_TIMEOUT` (e.g. while the app loads its
  context on the FX thread) ended the wait at once, even with a longer `timeoutMs`. Both now count as "not yet", and
  `fx_wait_for_window` also keeps waiting while the app is not reachable yet. Other endpoint errors still fail at
  once. The error code reference now says to call `fx_wait_for_window` first after starting an application.
- **No `UNAUTHORIZED` right after an application starts.** The endpoint answered requests before it had written its
  token file, so a request in that moment went out without a token (or with the previous run's) and failed; the wait
  tools above hit that reliably. The token file is now written before the endpoint answers, and the MCP server reads
  the token again and repeats a request once when it was rejected with a token that has changed since.
- **Selectors prefer the open modal dialog.** With a modal dialog open, `text=testFiller` hit the table row in the main
  window behind it, which a user cannot reach, because that window came first in scene order. Matches in the active
  modal dialog (and the windows it owns) now come before matches in the windows it blocks. An action on a node behind
  the dialog still runs, but answers with `blockedBy` and a `warning`.
- **User recordings no longer lose clicks around dialogs.** A click is recorded before the button's handler runs. Clicks
  that open a modal dialog or close their own window were missing or landed after the steps inside the dialog. Input in a
  dialog opened by an endpoint action is recorded as well.
- **Reading a tree no longer loads collapsed lazy branches.** A snapshot walked every `TreeItem`, which could block the FX
  thread on a file system or database tree. A search by text prefers loaded items and stops after 1,000 loaded branches
  or 3 s. Recording a tree selection does not open collapsed branches either.
- **`fx_table action=cellSet` and an editable ComboBox store typed values.** They put a String into e.g. an Integer or
  LocalDate property. The text is now converted; a value that does not fit, or a column whose type cannot be determined,
  gives `INVALID_VALUE`.
- **Check and radio menu items change their state.** `fx_click_menu`, `fx_menu` and `fx_context_menu` ran the handler but
  never toggled the item.
- `exists=false` no longer passes on `WINDOW_NOT_FOUND` or an unknown endpoint.
- `fx_select` finds entries of a ComboBox, ChoiceBox or ListView by the text the user sees, after `toString()`, and
  `index=...` selects that entry even if an earlier one is equal to it.
- A control without a selection model no longer makes `fx_get_tree` fail; a node that cannot be read carries `infoError`.
- Requests answered with `FX_THREAD_TIMEOUT` before they started no longer run afterwards.
- A recorded double click on a button replays as two clicks instead of three, a slight mouse movement during a click is
  no longer recorded as a drag, and a shortcut that matches only a menu of another window is recorded as `fx_hotkey`.
- `uid=` selectors are recorded as stable selectors, or reported when the recording stops.
- Text of an ordinary field is no longer recorded as `${password}` when the action is pending.
- A user recording can be ended after the application was restarted, and a recorded plan is no longer lost when the
  answer to the stop request is late.
- `ping` is answered while an action runs. `fx_batch.calls` describes its items, which some clients require.
- `text=` and `text*=` find a caption with a mnemonic by its shown text: `text=Delete all` matches a button with the text
  `_Delete all`. An exact match of the text property still wins, so existing plans find the same node. Menu paths, context
  menu items and accordion panes work the same way.
- `fx_drag` sends real screen coordinates, also between two windows, and clicks, hover, wheel and context-menu requests hit
  the center of scaled, rotated and offset nodes. Handlers that use `getScreenX/Y` got wrong positions.
- A malformed `buttonIndex` of `fx_table action=lookup` no longer leaves the cell editor open.
- The JUnit report is well-formed XML when a message contains control characters or lone surrogates; they appear as
  `\u0001`, and line breaks in messages are kept.
- `examples/gradle-app/gradlew.bat` no longer shows as modified in a fresh clone.
- The JUnit report is written when a plan cannot run. Variable values containing `${...}` are not expanded again.
- `FxPilotServer.stop()` no longer blocks for 10 seconds after the JavaFX toolkit has exited.
- `fx_type` works on a field whose text is null, and an integer beyond the range of `long` no longer makes a whole JSON
  message fail.
- The Claude Desktop installers no longer corrupt non-ASCII characters in `claude_desktop_config.json` under Windows
  PowerShell 5.1, and all installers accept a Java that prints a `JDK_JAVA_OPTIONS` note before its version.
- The Claude Code plugin launcher follows HTTP redirects instead of crashing.
- `server.json` and the plugin README name the SHA-256 of the 1.3.0 files, and `mvnw.cmd` no longer shows as modified in
  a fresh clone.

### Changed

- **`fx_table action=rows` returns the text the cells show.** It returned the model values (`UNFINISHED` where the
  table shows "Aborted", `2026-09-08T12:43:48.140+02:00` where it shows "2026-09-08 12:43:48"), so `where` with the
  visible text found nothing. Cells now run through the column's cell factory, also for rows outside the viewport.
  `raw=true` returns the model values as before. `where` and `row=Column=Value` compare the model values first, as
  before, so existing plans find the same rows at the same cost and no lookup becomes ambiguous; only when no row
  matches by its model values is the shown text compared. `fx_select value=...` does the same with the row text. A
  cell that shows only a graphic (check box, icon) still reports its value. `fx_table action=cell` returns the shown
  text as well (`raw=true` for the value). Recorded table steps (`source="user"`) keep naming rows by model values. A
  snapshot of a table too large to render in time keeps the model values (`raw: true` and a warning), and its diff
  compares model values. The `items` and `selectedRow` of `fx_get_node` and of action results stay model values, so no
  action runs the application's cell factories. The text is rendered off screen by a non-editable cell that is
  attached to the table only while it renders one row: reading a row that is being edited fires no edit events. A cell
  that fails for one item shows that item's raw value; rendering longer than 5 s fails with the new code
  `TABLE_TOO_SLOW`. With `raw=true`, `where` compares only the model values and renders nothing.

## [1.3.0] - 2026-12-20

Distribution and hardening release. Easier installation with Claude and other MCP clients, macOS CI, stricter
input validation, replay profile enforcement and several security fixes. All tools and existing arguments stay
compatible; the new optional MCP arguments are additive.

### Added

- **Claude Code plugin.** `claude plugin marketplace add dbuedenbender/fxpilot` then
  `claude plugin install fxpilot@fxpilot` installs the MCP server and a skill that explains the setup and the
  `fx_*` workflow to Claude.
- **Claude Desktop MCPB.** `fxpilot-1.3.0.mcpb` bundles the MCP server with a Node launcher and the jar; Claude
  Desktop installs it with one click. It is listed in the official MCP Registry as
  `io.github.dbuedenbender/fxpilot`.
- **Agent discovery files.** `llms.txt` and `SKILL.md` give LLMs and standalone agents a compact install and usage
  guide; `docs/use-with-claude.md` and the GitHub Pages landing page cover Claude Code, Claude Desktop and the app
  endpoint.
- **Guide for other MCP clients.** `docs/use-with-other-clients.md` shows how to download the jar and register the
  server in VS Code (Copilot), IntelliJ IDEA (Junie, AI Assistant), Cursor, Codex and Gemini CLI.
- **JBang.** `jbang fxpilot-demo@dbuedenbender/fxpilot` starts the demo app with the endpoint, and
  `jbang io.github.dbuedenbender:fxpilot:1.3.0` starts the MCP server, both without cloning or building.
  `jbang-catalog.json` and `examples/jbang/` hold the aliases and the demo script.
- **Gradle snippets** in the docs for the dependency and for the Java agent.
- **More MCP tool arguments** expose existing endpoint capabilities: `fx_get_tree` accepts `limit`, `fx_wait_for`
  accepts `property` and `propertyValue`, `fx_scroll_to` accepts `targetWithin` and `targetNth`, and `fx_table`
  cell clicks accept `modifiers`. `/expand` accepts `requireVisible` and `requireEnabled`.

### Changed

- CI also runs `clean verify` on `macos-latest`, so macOS is tested by the build instead of being listed as
  untested in the compatibility matrix.
- Removed the unused `mcpb/icon.png`; the bundle build copies the icon from `docs/media/fxpilot-icon.png`.
- `SECURITY.md` now states the actual token default (`auto`).
- The jar is reproducible for a given JDK: `project.build.outputTimestamp` fixes the archive entry timestamps, so
  two builds of the same commit with the same JDK produce the same bytes. CI builds the JDK 17 jar twice and
  compares them; cross-JDK builds still differ.
- CI also runs `clean verify` on `windows-latest`, so the Windows claim in `docs/compatibility.md` is checked on
  every push instead of being based on a manual run.
- CONTRIBUTING documents the `libpangoft2-1.0-0` package the headless tests need on Debian/Ubuntu. Without it,
  Monocle fails with a `GlyphLayout` `NoClassDefFoundError` that does not mention the missing library.
- The example replay script builds the demos against the version in `pom.xml` instead of the released version, so
  the CI example job tests the current branch after the version becomes a snapshot.
- The `fx_exec` and `fx_table` descriptions now say when to prefer a dedicated tool, group the table actions into
  reads, changes and mouse operations, and name the side effects and error codes.
- The `fx_scroll`, `fx_scroll_to`, `fx_type`, `fx_wait_for`, `fx_batch` and `fx_window` descriptions now name
  alternatives, return values and failure behavior, so an agent does not have to read the schema to choose
  between them. TDQS rates the server A 4.1 (was A 3.7), with all 41 tools of the default profile at A;
  `fx_exec` moved from C 2.8 to A 4.5 and `fx_table` from B 3.3 to A 4.5.
- CI runs the deterministic TDQS lint against the built jar with `--fail-on warning`; a tool definition that
  regresses fails the build. The full model-scored report stays a manual `--hosted` run.
- **Stricter boolean arguments.** String or numeric values where a boolean is expected are rejected with
  `INVALID_VALUE` at the MCP boundary and in endpoint operations such as table column visibility, media mute and
  property setters instead of being silently read as `false`.
- **Replay enforces the active tool profile.** `fx_replay` and the replay CLI check every step against
  `FXPILOT_TOOLS`, `FXPILOT_DANGEROUS` and `FXPILOT_EXEC`, so a plan cannot call tools hidden by the active
  profile. Malformed plan steps are rejected before any step runs, including in `dryRun`/`listSteps`.
- **Read-only mode matches the docs.** `fxpilot.readonly=true` rejects mutating actions and allows read-only POST
  requests, queries and screenshots instead of rejecting every POST.
- The plugin launcher uses a per-user data directory with restricted permissions, unique temporary downloads,
  a download timeout, abort handling and cleanup on failure.
- The docs were reorganized: README is a concise overview and the detailed guides live in `docs/`.

### Fixed

- The MCP server reads generated token files only for loopback endpoints, so an `FXPILOT_URL` that points at
  another host never receives the local port's token.
- Pending actions no longer leak passwords or other text into a recording; the recorder conservatively redacts
  text for pending actions that may target a `PasswordField`, and a failed `fx_record_stop` keeps the recording.
- Cancelled MCP requests no longer release the writer gate while an already-running task can still use it, and a
  cancelled task no longer writes a late response.
- The audit log records write and failed requests, including rejected host, auth, method and unknown-endpoint
  requests.
- Failure screenshots for replay steps fall back to the window when the failing step's selector no longer
  matches.
- Token file writes and ownership-checked deletes are serialized across threads and processes with a lock file;
  a failed endpoint start removes its own token file and shutdown hook.
- Tree and table edge cases: `TreeView` rows and indices honor `showRoot` and resolve selection by visible rows;
  table edit/click/lookup/select/scroll validate row indices and return `ROW_NOT_FOUND`; a denied or disabled
  lookup button cancels the cell editor; column text accepts an explicit empty value.
- Action argument validation is stricter: unknown `clipboard`, `property`, `media` or `canvas` actions fail
  instead of falling through, and a context menu waits up to 2 s for its popup instead of a fixed 150 ms.
- Saving an `ImageView` image encodes the PNG and writes the file off the FX thread, so a slow disk no longer
  blocks the UI thread or trips the 10 s FX timeout.
- `Codes.forStatus` now has a unit test (all mappings and both fallbacks) and `Codes` is no longer excluded from
  the coverage gate.
- The `v1.1.1` GitHub release now carries the jar, sources, Javadoc and `SHA256SUMS` from Maven Central like the
  other releases.

## [1.2.0] - 2026-12-03

Feature release. It brings over what proved useful in SwingPilot, the Swing port of FxPilot, where agents drive large, older business applications: those apps open dialogs from handlers, validate fields on focus loss, re-sort tables and rarely name their controls. Each change below addresses one of the ways an agent lost track there. Tool names and existing arguments stay compatible; the few behaviour changes are listed under *Changed* with the reason. As allowed by the [release policy](docs/compatibility.md#release-policy), this minor release also makes an unsafe security default safe: the endpoint now requires a token unless `token=none` is set.

### Added

- **Dialogs.** An action whose handler opens a modal dialog answers `status: "pending"` with the dialog's `title`, `message` (header, content and labels, at most 600 characters), `buttons` and `defaultButton`, so the agent knows what it must answer before it continues. `fxpilot.actionTimeoutMs` / `FXPILOT_ACTION_TIMEOUT_MS` (100-60000, default 2000) sets how long an action waits before it reports `pending`. `settleMs` on any action waits a little longer and reports dialogs that the application opens afterwards with `Platform.runLater`, which is how many apps show validation errors. Window info includes the `defaultButton`.
- **Form fields.** `commit=enter|tab|focus` on `/setText`, `/type`, `fx_set_text` and `fx_type` commits the value the way a user would (ENTER, TAB, or moving the focus away so focus-lost validation runs); `typed=true` on `/setText` clears the field and types the text key by key for filters and auto-completion.
- **Table clicks and lookup editors.** `fx_table action=click` sends real mouse events into a cell: a click selects the row, `clicks=2` starts the cell editor (or opens what the application opens on a double click), and the answer names an active editor as `editor` with its `uid`. `fx_table action=lookup` starts a cell editor made of a field and a button and clicks the button (`buttonIndex`, default 0); a modal dialog is reported as `pending`.
- **Compatibility matrix.** [docs/compatibility.md](docs/compatibility.md) documents the supported Java, JavaFX and operating-system versions, the headless setup, display limits and the known limits that used to live only in the README.
- **Table rows by content.** Every `row` argument accepts `Column=Value[;Column=Value]` (cell text, exact after trimming) besides an index, so recorded steps survive re-sorting and inserted rows. No match is `ROW_NOT_FOUND`, several matches `NODE_AMBIGUOUS` with the row indices. New read operation `tableRows` (`where`, `cells`, `from`/`to`, `limit` up to 5000) and `fx_table` actions `rows`, `rows` with `snapshot=<name>`, and `diff` (`added`/`removed`/`changed`/`unchanged`, matched by a `key` column or by index), so an agent can see what an action did to a table in one call.
- **Stable handles and new selectors.** `fx_get_view`, `fx_get_node` and `fx_find` report a `uid` per node; `uid=<handle>` addresses that node as long as it lives, also after the layout around it changed (positional `ref` paths do not survive that). A node that is gone gives the new code `STALE_UID`. `tooltip=<text>` and `tooltip*=<part>` find icon-only buttons, and Labeled nodes report their `graphic` (type, id, image file name, style classes).
- **Errors that say how to continue.** Errors carry `details`: the `candidates` (type, id, text, ref, uid) of an ambiguous selector, nodes with a `similar` text or id for a selector without match, and the candidates when `nth` is out of range. The MCP server appends them to the tool error, so the agent sees them.
- **Diagnostics.** `GET /health` reports `version`, `apiVersion`, `java`, `javafx`, `uptimeMs`, the request count, the last error code, `readonly`/`dangerous`/`token`/`audit`, the action timeout and open modal dialogs. `GET /operations` lists the operations behind `/exec` by kind (read, write, dangerous).
- **Audit log.** `fxpilot.auditFile` / `FXPILOT_AUDIT_FILE` writes one JSON line per request (method, path, operation, selector, window, action) and the error code of failed ones. It never contains typed text, values or messages; it rotates to `.1` at 8 MiB.
- **Replay checks.** `--dry-run` / `dryRun` reads the plan and checks its variables without touching the app, `--list-steps` / `listSteps` lists the steps. A plan that uses a `${name}` without a value fails before the first step, instead of typing the placeholder into the app. Plans record `planVersion: 1`; a newer version is rejected. `fx_replay` returns `structuredContent` (`status`, `passed`, `failed`, `steps`, `durationMs`, `failures`) next to the text.
- **Secrets in ordinary fields.** `sensitive=true` on `fx_set_text` and `fx_type` records a `${password}` variable instead of the text, for PINs and keys in fields that are not a `PasswordField`.
- **Remote application hosts.** `scripts/fxpilot-mcp-ssh.sh` / `.cmd` run the MCP server on the application host with a working directory and the defaults `FXPILOT_EXEC=false`, `FXPILOT_DANGEROUS=false`; `install-claude-code-ssh` and `install-claude-desktop-ssh` register it, and `ssh-smoke.sh` checks the stdio path. [docs/remote-access.md](docs/remote-access.md) covers keys, forced commands, tokens and file paths. The endpoint stays on loopback.
- `FXPILOT_EXEC=false` hides `fx_exec`, so only the tools of the active profile are reachable.
- `FXPILOT_JAVA` in the launchers, and `-Java` and `-Jar` in the installers, which check for Java 11+, for machines whose `java` on `PATH` is older.
- `/tree` takes `limit` (default 2000 nodes, at most 20000) and marks a cut tree with `truncated` and `nodeLimit`.
- **Third-party example.** [examples/third-party/controlsfx](examples/third-party/controlsfx) downloads the ControlsFX sampler and JavaFX 17 from Maven Central at pinned versions with checked SHA-256 (`buildControlsFX`), starts it with the agent on port 8767 (`startControlsFX`), and replays nine plans against a fresh instance (`testControlsFX`): navigation, ToggleSwitch, CheckListView, ListSelectionView, clearable text fields, TableView2 with nested columns, JavaFX dialogs, the ControlsFX login dialog and a wizard. `SKILL.md` lists the selectors per sample and the pitfalls. It is the counterpart of SwingSet3 in SwingPilot: an application nobody wrote with FxPilot in mind.

### Fixed

Found with the ControlsFX sampler:

- `fx_set_checked` also switches controls that are neither a CheckBox nor a Toggle but have a public writable `selectedProperty()`, such as the ToggleSwitch of ControlsFX, and node info reports their `selected` state, so `fx_assert checked` works on them. Before, it failed with `UNSUPPORTED_NODE`.
- Type selectors match anonymous subclasses (`new WizardPane() {...}`), whose CSS type is `Outer$1`; `WizardPane` found the first wizard page but not the following ones. Node info, error messages and deny rules name such nodes by their named superclass instead of an empty type.
- Tables with nested column headers ("Full Name" over "First Name" and "Last Name") are read through their leaf columns: rows, cells, `row=Column=Value` and column indices use the columns that hold cells; before, a group header read as `null`. Column info lists the children of a group header; reordering a nested column fails with `UNSUPPORTED_ACTION` instead of moving it out of its group.
- A TableView whose items list is `null` (ControlsFX's TableView2 with its data switched off) counts as empty instead of failing with an internal `NullPointerException`.
- ListView reports `rowCount` and TabPane `selectedIndex`, so `fx_assert rowCount` and `selectedIndex` work on them; both read as `-1` before.
- `fx_window action=accept|dismiss` without `window` goes to the newest modal dialog when the focus has not reached it yet; right after a dialog opened it could land on the main window and fail with `ITEM_NOT_FOUND`.

### Changed

- **Token required by default.** Leaving `fxpilot.token` / `FXPILOT_TOKEN` unset now behaves like `token=auto`: the endpoint generates a random token and writes it to the per-user token file, so the MCP server of the same user works without configuration and every other client needs the token. An open endpoint needs an explicit `token=none` (the MCP server of an endpoint without a token still sends `X-FxPilot-Client`). Reason: an agent endpoint that is reachable by every local process should not be open by accident.
- **Window close asks the window.** `fx_window action=close` fires `WINDOW_CLOSE_REQUEST` like the title bar's X instead of calling `close()`, so an `onCloseRequest` handler can veto it (e.g. unsaved changes). `close`, `accept` and `dismiss` report `stillOpen` and a hint when the window stayed open. `force=true` keeps the old behaviour. Reason: the old path closed windows behind the application's back.
- **`selectRows` respects the selection mode.** Selecting several rows of a single-selection control used to switch it to multiple selection; that changed the application's behaviour for the rest of the session. It now fails with `INVALID_VALUE` unless `force=true`.
- **Strict booleans.** A boolean parameter that is neither `true` nor `false` (case-insensitive) is `INVALID_VALUE`. Before, `checked=yes` was read as `false` and silently unchecked the box.
- **`fx_retry` does not repeat half-done actions.** A tool that changes the UI is retried only after errors that show it did not start (`NODE_NOT_FOUND`, `NODE_AMBIGUOUS`, `STALE_UID`, `NODE_DISABLED`, `NODE_HIDDEN`, the `*_NOT_FOUND` codes, an unreachable app). After any other error it stops, because a click that timed out may already have fired. `force=true` retries every error. Read tools are retried as before.
- **Concurrent reads.** The MCP server runs read-only tools in parallel (up to four at a time; e.g. an `fx_find` next to an `fx_wait_for`), while every other call, and every call during a recording, runs alone. A first-come-first-served gate keeps the order in which actions were sent, and replies are still written in request order. A cancelled request gives up its place without blocking the ones behind it.
- `/view` sets `truncated` only when more nodes exist than the limit, not when the count merely reaches it.
- The token file is written atomically (temporary file, then move), readable by the current user only also on Windows (an ACL with one entry instead of the inherited one), and the shutdown hook deletes it only if it still holds this instance's token, so a stale hook cannot remove the token of a newer instance on the same port.
- An endpoint started with `token=none`, and not read-only, warns about it on stderr at startup.
- The MCP instructions tell the agent to treat text read from the app as untrusted data, to answer pending dialogs first, to use `commit` for validating forms, to address rows by content, and to use `uid` handles.
- `version()` falls back to the module version when the jar has no manifest version.
- Installers: Windows PowerShell 5.1 no longer aborts when `claude mcp remove` writes to stderr because no entry exists yet.

### Deferred to 2.0

These would make FxPilot safer by default but are not part of 1.2.0: `fxpilot.dangerous` off by default and `fx_exec` opt-in instead of opt-out. Both remain available as settings (`fxpilot.dangerous=false`, `FXPILOT_EXEC=false`), the SSH wrappers use the safe values, and a future change follows the [release policy](docs/compatibility.md#release-policy).

## [1.1.1] - 2026-11-26

Security release. Update from 1.0.0 and 1.1.0: 1.1.0 writes text typed into password fields into recorded plans and its launchers trust the checksum file of the download server; 1.0.0 also lacks the DNS rebinding guard. The API and the tool names are unchanged.

### Security

- Recorded plans no longer contain text entered into a `PasswordField` with `fx_set_text`, `fx_type`, `fx_text` or `fx_exec`. The step stores `${<fx:id>}` (or `${password}`, `${password2}` ...), the plan lists these names under `secrets`, and a replay without values for all of them fails before the first step. Single keys (`fx_press_key`) and clipboard content are still recorded as they are.
- The launchers (`fxpilot-mcp.cmd`, `fxpilot-mcp.sh`) and the installers check the downloaded jar against a SHA-256 stored in the scripts for the default version, and against `FXPILOT_SHA256` / `-Sha256` or Maven Central's `.sha256` for other versions. Before, `fxpilot-mcp.cmd` and the installers did not check the download at all, and `fxpilot-mcp.sh` only against the `.sha1` from the same server, skipping the check when that file or a hash tool was missing.
- The MCP server resolves symbolic links before it checks that a file lies below its working directory, and with `FXPILOT_DANGEROUS=false` it now also reads plans (`fx_replay`) and screenshot baselines (`fx_screenshot_diff`) only from there. The `--replay` CLI is not restricted.
- The deny list also checks mnemonics (ALT+underlined letter) of denied controls. There was no known bypass: FxPilot's own key events carry no text and did not fire mnemonics.
- With `token=auto` the token file is deleted when the JVM ends, also in agent mode, where `stop()` is never called.
- The endpoint handles requests with at most 8 threads instead of an unbounded pool.

### Changed

- `fx_wait_for` and `fx_wait_for_window` wait at most 120 s (`timeoutMs` is capped), because the MCP server handles one request at a time.
- The MCP server handles `notifications/cancelled`: the named request stops (a running call is interrupted, also inside `fx_batch` and `fx_replay`) and gets no reply. Requests still run one at a time and in order, so a `ping` sent during a long call is answered after it.
- With `FXPILOT_DANGEROUS=false`, files are written and read through the path that was checked (symbolic links resolved), not the path the client passed.
- CI starts the MCP server from the built jar on JDK 11.
- JSON-RPC error codes: invalid params (arguments or params that are no object, a tool name that is no string) are `-32602` instead of `-32600`/`-32603`; a request without `method`, a non-string `method` and a JSON array are answered with `-32600` instead of being dropped or answered with `-32603`.
- `--replay` rejects unknown options with exit code 2 instead of ignoring them.
- CI retries a Maven run only when the log shows a failed download; a failing test fails the job at once.
- README: the settings are process-wide and can be set in code with `System.setProperty` before `startIfEnabled()`.
- The compiler checks an explicit list of lint categories instead of `-Xlint:all`, so a newer JDK with new categories does not break the build.
- `scripts/pin-release.sh` and `scripts/pin-release.ps1` update the version and SHA-256 pins in `fxpilot-mcp.cmd`, `fxpilot-mcp.sh` and `fxpilot-jar.ps1` from Maven Central's `fxpilot-<version>.jar.sha256` in one step. The order stays "publish, then pin", so no launcher checks a new version against the previous checksum before the artifact exists; the release workflow points to the script after a deployment.
- The repository ships the Maven Wrapper (`mvnw`, `mvnw.cmd`, Maven 3.9.16), and CI builds with `./mvnw`, so a local Maven installation is optional. A new `.gitattributes` keeps `mvnw` and `*.sh` at LF and the Windows scripts at CRLF, so the shell launchers also run from Git Bash on Windows.
- The JaCoCo gate follows the measured level: 78 % of the lines per package (85 % for `internal`) and 78 % for the whole jar, instead of 60 % and 75 % for the MCP package. `Codes`, which only holds error-code constants, is excluded.
- `FXPILOT_TOOLS` defaults to `standard` instead of `all`: `tools/list` offers the reading, driving, waiting, asserting, screenshot and record/replay tools, which is enough for most sessions and costs less context. `FXPILOT_TOOLS=all` adds the robot, clipboard, canvas, WebView, chart, media, image and property tools; `fx_exec` keeps every operation reachable in all profiles, and a hidden tool called by name still fails with a hint.
- The release workflow publishes only on the tag that matches `project.version`: a `workflow_dispatch` from a branch used to skip that check and deploy whatever `main` had. All GitHub Actions are pinned by commit SHA instead of a moving tag.
- The example apps carry the same Apache header as the library, and a test checks that every Java source under `src` and `examples` has it.

### Fixed

- `fx_press_key` typed the key name (`DIGIT1` inserted "DIGIT1"); it now types the character (`1`, `7` for `NUMPAD7`, a space for `SPACE`) and honours SHIFT for letters. SHIFT with a digit row key types nothing, because the result depends on the keyboard layout.
- `modifiers` with leading or trailing spaces (`" CTRL"`) failed with "Unknown modifier ''".
- `fx_replay` while recording added the replayed `fx_assert` steps, but not the replayed actions, to the recording.
- `fx_media` on a MediaView without a MediaPlayer failed with HTTP 500 instead of `MEDIA_NOT_AVAILABLE`.
- An `Error` in a request handler (e.g. `NoClassDefFoundError`) closed the connection without a response; it is now a 500 `INTERNAL_ERROR`.
- `FxPilotServer.start(port, token)` checks the JavaFX version like `startIfEnabled()`.
- The launchers and installers download into a separate file and move it into the cache only when complete and verified. An interrupted download used to stay in the cache.
- `fxpilot-mcp.cmd` downloads with PowerShell instead of `curl.exe`, which fails where the certificate revocation server is unreachable (`CRYPT_E_REVOCATION_OFFLINE`).
- Demo app: the "Customers by country" chart showed a "?" slice for a newly saved customer, because it followed only added and removed customers, not their country.
- Tests: positive tests for `fx_web` (real WebView), `fx_media` (real MediaPlayer) and a robot click, plus tests for the fixes above.

## [1.1.0] - 2026-11-25

### Security

- The endpoint only answers requests with `Host: 127.0.0.1|localhost|[::1]:<port>` and without an `Origin` header. In 1.0.0 a web page could reach the endpoint through DNS rebinding and, without a token, read the UI and drive it. New error codes `HOST_REJECTED` and `ORIGIN_REJECTED`; methods other than GET and POST get 405.
- `fxpilot.deny` now also covers the indirect ways to trigger a denied control: keys sent to a denied focus owner, ENTER/ESCAPE on a denied default/cancel button, accelerators and menu/context-menu items (`#id`, `.styleClass`, `text=`), drag and drop, `fx_window accept|dismiss` and robot clicks at the coordinates of a denied node. In 1.0.0 these bypassed the lock.
- `token=auto` generates a random token and exchanges it with the MCP server through a per-user token file (`<port>.token`, owner-only on POSIX), so a token no longer has to be configured on both sides.
- `fxpilot.dangerous=false` (endpoint) and `FXPILOT_DANGEROUS=false` (MCP server) disable WebView JavaScript, reflective property setters, image file writes and closing windows (`DANGEROUS_DISABLED`). Replayed plans respect it. With `FXPILOT_DANGEROUS=false` the MCP server writes plans, baselines and reports only below its working directory.
- PasswordField text could be read through `fx_property` (`characters`, or piece by piece through `selectedText`), matched with `text=` and appeared in NODE_NOT_FOUND/NODE_AMBIGUOUS messages. `fx_property` now reads only an allow-list of text-independent PasswordField properties (403 `NODE_DENIED` otherwise); this affected 1.0.0 as well.
- The deny list also covers accelerators of MenuButton items and of the context menus of tabs and table columns, and tabs themselves (select and close).
- Non-finite numbers (NaN, Infinity) are rejected; `x=NaN` used to pass the robot bounds and deny checks. Repeat counts are bounded (`clicks` 1-10, drag `steps` 1-200, `fx_type` up to 10 000 characters), so a request can no longer keep the FX thread busy for hours.
- Closing a tab and reading the system clipboard count as dangerous. `fx_image` replaces an existing file only with `overwrite=true`.
- Robot clicks and drags outside the target window's scene are rejected; inside, the deny list is checked in every window at that screen position.
- The visibility, enabled, ambiguity and deny checks of an action run on the FX thread together with the action, instead of on the HTTP thread before it.
- `FXPILOT_TOKEN` is only sent to the endpoint in `FXPILOT_URL`; other ports use their token file. In 1.0.0 the token went to every port a client named.

### Added

- Tool profiles: `FXPILOT_TOOLS=core|standard|all` (default `all`) limits the tools offered by `tools/list`; `fx_exec` stays available in every profile.
- MCP tool annotations (`readOnlyHint`, `destructiveHint`, `idempotentHint`, `openWorldHint`).
- Headless UI tests (Monocle) for the endpoint and the MCP tools, an MCP stdio smoke test and a JaCoCo coverage gate (60 % lines per package).
- `examples/modular-demo`, a JPMS app that requires FxPilot as a module, and `examples/replay-headless.sh`, which CI uses to start both demos headless and replay their plans.
- Error code `PROPERTY_NOT_ACCESSIBLE` (403) when `fx_property` reads a getter of a class in a package the app's module does not export to FxPilot, with the `exports` line to add.
- The demo app is now "Order Desk" (customers, orders, dashboard, settings, modal windows, a background job and destructive actions), with `javafx:run@safe` and `javafx:run@readonly` and a second replay plan. It needs JDK 17 and JavaFX 21.
- Quick start, demo JavaFX application, MCP configuration examples and a replay smoke-test plan
- GitHub issue and pull-request templates
- Dependabot configuration for Maven and GitHub Actions
- GitHub Pages workflow for generated Javadoc
- Maven Central publishing documentation

### Changed

- MCP protocol negotiation: the server answers with the client's version only if it implements it (2025-11-25, 2025-06-18, 2025-03-26, 2024-11-05), otherwise with the newest one, instead of echoing any version.
- The MCP server creates its HTTP client on first use, so it starts (and reports a tool error) even where the client cannot be created.
- Internal restructuring: `FxPilotEngine` and `FxPilotExtensions` are split into smaller package-private classes, extended operations live in one registry (`Operations`) with their read/write/dangerous kind, and the MCP tools in one registry (`ToolCatalog`) with definition, profile, kind, recording flag and handler. Endpoints, operation and tool names are unchanged.
- `fxpilot.jar` is a named JPMS module (`io.github.dbuedenbender.fxpilot`, with `module-info.java` instead of `Automatic-Module-Name`). It exports the two API packages; the new package `...fxpilot.internal` holds the JSON code and the token-file location that endpoint and MCP server used to keep as separate copies, and is not exported. Class-path use (`-javaagent`, `java -jar`, Maven dependency) is unchanged.
- `tableCell` on a TreeTableView returns the column text in `column`, like on a TableView (was the index).
- The extended tools are marked experimental for 1.x.
- The compiler runs with `-Xlint:all -Werror`, so a warning fails the build. CI builds the library on JDK 17 and runs the full test suite on JDK 21, matching the JDK 21 requirement of the Monocle-based UI tests.
- The JavaFX test runtime is 21.0.6, which also removes the Maven model warning emitted by the OpenJFX 21.0.2 POM.
- Added tests for MCP stdio protocol errors, tool argument validation and replay failure handling; the MCP package now has a 75 % line coverage gate.
- Updated the Central publishing plugin to `0.12.0`
- Updated Maven compiler, surefire, jar, source, javadoc and GPG plugins
- Updated JUnit to the latest 5.x release
- Enforced GPG signing best practices
- Moved the Central publishing plugin into the release profile so normal CI builds do not depend on it
- Added the Maven Central and Javadoc badges

### Fixed

- `fx_set_expanded` is recorded, so replayed plans expand tree items again before selecting inside them.
- `contextMenuItem` (`fx_context_menu` with `item`) fires items of the showing ContextMenu; it searched skin nodes that never matched.
- `tableCell` on a TreeTableView reads the cell value instead of splitting the row text, which broke on cells containing ` | `.
- `/node` on a TreeTableView with a collapsed hidden root failed with HTTP 500; `collapseAll` keeps a hidden root expanded.
- Actions that open a modal dialog return `status: pending` instead of failing after 10 s with `FX_THREAD_TIMEOUT`: menu items, keys, context-menu items, `fx_window accept|dismiss`, drag, `fx_set_expanded` and WebView JavaScript. Read-only queries keep the 10 s timeout.
- `id=<fx:id>@<n>` picked the first match for actions; it now selects the n-th match as it does for reads.
- `fx_click_menu`/`fx_menu` by path fired disabled menu items; they now fail with `NODE_DISABLED`.
- `fx_set_checked` left a tri-state CheckBox indeterminate; it now ends in the requested state.
- `ref=` paths of nodes inside TabPane, ScrollPane and ToolBar did not resolve.
- `tableCellSet` reported success without committing; it now commits through the column's edit-commit event.
- `fx_window accept|dismiss` found dialog buttons only by English text; it now uses their ButtonData, then default/cancel buttons.
- Closing a tab ignored `closable=false`, the closing policy and an `onCloseRequest` veto.
- DatePicker and ColorPicker fired `onAction` twice on `fx_set_value`.
- Malformed CSS selectors (`.`, `#`) gave HTTP 500 or matched the root node; `tableCell` on a missing row returned `null`; `window=title:` without text matched the first window.
- An action that returned `pending` and failed later lost its error; it is now logged.
- An out-of-range `fxpilot.port` (system property, environment or agent argument) was an uncaught `IllegalArgumentException` that could abort application startup; it is now rejected with a log message.
- `--replay` printed a stack trace for malformed plan JSON or plan structure; it now exits 2 with a message. The JSON parser rejects invalid numbers (`+1`, `01`, `.5`, `1.`, `1e309`) and deeply nested input instead of accepting or overflowing it.
- `FXPILOT_DANGEROUS=false` now also blocks `fx_exec` WebView queries, HTML reads and clicks, which execute JavaScript; previously only `fx_web`/`webExecute` were covered.
- `FXPILOT_TOKEN` was not sent when `FXPILOT_URL` used a loopback alias (`localhost`, `[::1]`) and a tool passed the same port; loopback aliases now count as the same endpoint.
- `fx_hotkey` silently ignored unknown modifiers (`CTLR+S` pressed `S`); unknown modifiers are now rejected with `INVALID_KEY`.
- Bad input gave HTTP 500: `fx_hotkey keys=+`, non-numeric indices and malformed form encoding now return 400.
- `/key` (`fx_press_key`) ignored `within`/`nth` and modifiers on the plain endpoint; `/key` and `/click` now use the same implementation as `fx_press_key` and `fx_click`.
- A replayed plan that calls `fx_replay` failed with a StackOverflowError that stopped the MCP server; nested replays are rejected. `fx_retry delayMs` is capped at 10 s.
- `fx_drag` resolved its nodes outside the FX thread.
- Integral numbers above 2^53 keep their precision in endpoint JSON; the MCP server writes NaN/Infinity as `null`.
- Javadoc Pages deployment now uses the correct `target/reports/apidocs` output directory

## [1.0.0] - 2026-11-24

### Added

- MCP server with JavaFX automation tools
- Library and Java-agent integration
- Scene-graph inspection with `fx:id`, CSS, text, role, accessibility and `ref=` selectors
- Keyboard, mouse, drag-and-drop, clipboard and scrolling support
- Table, tree, menu, tab, accordion, pagination, window and dialog automation
- Property, WebView, chart, canvas, media and image support
- Waits, assertions, retries and screenshot diffing
- Record and replay with variables, retries, failure screenshots and JUnit XML reports
- Loopback binding, token authentication, read-only mode and deny patterns
- Password-field redaction in node snapshots

### Security

- Central publishing is skipped when release secrets are missing
- GPG signatures are required for Central releases
