# Tools

## Tools

| Tool                      | Purpose                                                                            |
|---------------------------|------------------------------------------------------------------------------------|
| `fx_health`               | Checks whether the app is reachable; returns window titles and app hints (`notes`) |
| `fx_list_windows`         | All open windows (main window, dialogs, popups)                                    |
| `fx_get_view`             | Compact snapshot of visible, actionable nodes with `ref` paths (valid while the scene structure stays the same); start here |
| `fx_get_tree`             | Scene graph as JSON (fx:id, text, values, items, rows, state, position)            |
| `fx_get_node`             | State of a single node                                                             |
| `fx_find`                 | All nodes matching a selector, with count (for disambiguation and assertions)       |
| `fx_click`                | Fires a button or simulates a mouse click                                          |
| `fx_hover`                | Fires mouse-enter/move events to trigger hover handlers and `:hover` CSS           |
| `fx_set_text` / `fx_type` | Sets text, or types it character by character (fires `onKeyReleased`); `commit=enter\|tab\|focus` commits the value afterwards |
| `fx_press_key`            | Sends a key, e.g. `ENTER`, `TAB`, `ESCAPE`, `A`, `DIGIT1`; without selector to the focused node. Letters, digits and `SPACE` also type their character; use `fx_type` for text |
| `fx_select`               | Selects an entry in a ComboBox, ChoiceBox, ListView, TableView, TreeView, TreeTableView or TabPane |
| `fx_set_expanded`         | Expands or collapses an item in a TreeView/TreeTableView                            |
| `fx_set_value`            | Sets a Slider, Spinner, DatePicker (`2026-11-18`) or ColorPicker (`#ff0000`)        |
| `fx_scroll`               | Scrolls a ScrollPane, ListView, TableView or TreeView; each step moves 10 % of the scroll range |
| `fx_set_checked`          | Sets a CheckBox or toggle                                                          |
| `fx_click_menu`           | Fires a MenuBar or MenuButton entry by menu/item or path, without opening the popup |
| `fx_screenshot`           | PNG of a window or node                                                            |
| `fx_wait_for`             | Waits until a node matches text/value/count/visible/enabled checks                  |
| `fx_assert`               | Checks node state (text, value, visible, enabled, checked, existence, count)        |
| `fx_batch`                | Runs several tool calls in one request                                             |
| `fx_screenshot_diff`      | Pixel diff against a baseline PNG (visual regression, with tolerance). A replay never creates or overwrites a baseline unless `updateBaselines=true` |
| `fx_record_start`         | Starts recording a replayable plan (`source="agent"` default or `source="user"` for manual interactions) |
| `fx_record_stop`          | Returns or writes the JSON plan (agent or user-interaction recording)              |
| `fx_record_pause` / `fx_record_resume` | Pauses/resumes the active recording (pending text is flushed on pause) |
| `fx_record_discard`       | Discards the active recording and reports how many steps were dropped              |
| `fx_replay`               | Replays a plan against the app, reports passed/failed steps                        |
| `fx_robot_click`          | Real mouse click at coordinates, only needed for WebView or Canvas                 |
| `fx_robot_drag`           | Real mouse drag between two coordinates (drag and drop, canvas)                    |

Selectors: fx:id (`textField`), CSS (`#button`, `.check-box`, `ComboBox`), `id=customer.name` for a literal fx:id (also IDs containing dots; `id=customer.name@2` picks the third match), `accessible=Save` for accessible text/help, `label=Name` for the field of a `Label` ([details](#fields-found-by-their-label)), `ref=VBox[0]/Button[2]` for a path returned by `fx_find`/`fx_get_tree`, `uid=n17` for the handle that `fx_get_view`, `fx_get_node` and `fx_find` report (it stays valid while the node lives, also when the layout around it changes; a node that is gone gives `STALE_UID`), `tooltip=Move up` (or `tooltip*=`) for icon-only buttons, `text=Save` for an exact label match (visible nodes are preferred over hidden duplicates), `text*=Sav` for a substring. When nothing has exactly that text, `text=` and `text*=` compare the caption on the screen, so `text=Delete all` finds a button with the text `_Delete all` (mnemonic); menu paths and accordion panes work the same way, tab titles have no mnemonics. `role=button` selects by JavaFX type (`button`, `textbox`, `checkbox`, `combobox`, `list`, `table`, `tree`, `tab`, `menu`, `slider`, `spinner`, `datepicker`, `label`, `image`). `within=<selector>` limits the search to a subtree, `nth=<index>` (or `nth=last`) picks a specific match. Windows can be addressed by index or `title:<text>`. Unique `fx:id`s in the FXML files make FxPilot much more reliable; `fx_get_view` returns a compact list of visible actionable nodes with stable `ref` paths for foreign UIs.

### Fields found by their label

`label=Street` first looks for a `Label` that is linked with `setLabelFor()`. The exact text wins; otherwise mnemonic markup and a colon at the end are ignored, so it also finds `_Street:`.

Many FXML forms do not link their labels. When no linked label matches, FxPilot infers the field from the layout: a visible text field, combo box, choice box, date or color picker, spinner or slider in the same container as the label.

- In a `GridPane` it is the field in the next column of the same row, else the one in the row below.
- Elsewhere it is the nearest control after the label, at most 80 pixels away, else the nearest one below it, at most 24 pixels away. In right-to-left layouts "after" means to the left.
- There is no match when another control comes first, when two fields overlap at that place, when two labels claim the same field, or when another label is linked to it.

Results and actions that used an inferred field carry `"labelInferred": true` (`targetLabelInferred` for a second node), and actions add a warning. With [strict selectors](#ambiguous-selectors) FxPilot does not infer anything, so only linked labels match. A recording replaces an inferred `label=` with a stable selector such as the fx:id.

### Tool profiles

Every tool definition is sent with each request, and the `all` profile's 60 tools cost context and make the choice harder for the model. `FXPILOT_TOOLS` limits what `tools/list` offers. When it is unset, `tools/list` offers the 17 `core` tools: reading, driving, waiting, asserting and screenshots. `standard` (44 tools) adds record/replay and the table, tree, menu, window and scroll tools:

| Profile | Tools |
|---|---|
| `core` (default, 17 tools) | `fx_health`, `fx_list_windows`, `fx_get_view`, `fx_get_node`, `fx_find`, `fx_click`, `fx_set_text`, `fx_type`, `fx_press_key`, `fx_select`, `fx_set_value`, `fx_set_checked`, `fx_wait_for`, `fx_assert`, `fx_screenshot`, `fx_batch`, `fx_exec` |
| `standard` (44 tools) | `core` plus `fx_get_tree`, `fx_hover`, `fx_set_expanded`, `fx_scroll`, `fx_scroll_to`, `fx_click_menu`, `fx_menu`, `fx_context_menu`, `fx_hotkey`, `fx_focus`, `fx_popup`, `fx_text`, `fx_selection`, `fx_table`, `fx_tree`, `fx_tab`, `fx_window`, `fx_wait_for_window`, `fx_screenshot_diff`, `fx_record_start`, `fx_record_stop`, `fx_record_pause`, `fx_record_resume`, `fx_record_discard`, `fx_replay`, `fx_retry`, `fx_idle` |
| `all` (60 tools) | every tool: the robot, clipboard, canvas, WebView, chart, media, image and property tools on top of `standard` |

`tools/list` has about 20,000 characters for `core`, 44,000 for `standard` and 54,000 for `all`.

Set `FXPILOT_TOOLS=standard` when a session records or replays plans or works with tables, trees, menus and windows, and `FXPILOT_TOOLS=all` when it needs the extended tools. Call `fx_health` first either way: it reports the app, and a tool that the profile hides is rejected with a hint that names the setting.

With `FXPILOT_TOOLS` unset, the `standard` tools are not listed, but they still run when a client calls them by name, inside `fx_batch` and `fx_retry`, and as steps of a replayed plan. Plans recorded with 1.3 or earlier, and user recordings with table, tab, menu or hotkey steps, therefore replay unchanged with `fx_replay` (when listed) and `java -jar fxpilot.jar --replay`. An explicit `FXPILOT_TOOLS=core` is strict: it rejects `standard` tools in calls and plans as well. Up to 1.3 the default was `standard`.

`fx_exec` is part of every profile, so no operation becomes unreachable. A tool outside the callable profile fails with a hint instead of running. Recorded plans are checked against the active tool profile and safety flags per step, so a plan cannot invoke tools hidden by `FXPILOT_TOOLS`, `FXPILOT_DANGEROUS` or `FXPILOT_EXEC`.

Each tool carries MCP annotations: read-only tools have `readOnlyHint: true`, tools that drive the UI `destructiveHint: true` (the app may have real side effects), and all of them `openWorldHint: false`. MCP clients can use this to allow read-only tools without asking.

### Extended tools

The extended tools are experimental in 1.x: their names and arguments may still change in a minor release. Everything they do is also reachable through `fx_exec`.

| Tool | Purpose |
|---|---|
| `fx_hotkey` | Key combinations such as `CTRL+S` or `CTRL+SHIFT+T` |
| `fx_clipboard` | Read or write the system clipboard (reading counts as dangerous, it may hold other apps' data) |
| `fx_wheel` | Real `ScrollEvent` (also for custom scroll handlers) |
| `fx_scroll_to` | Scroll to a row/node, set ScrollPane vvalue/hvalue or ScrollBar value |
| `fx_drag` | Synthetic node-to-node drag and drop, also between two windows |
| `fx_focus` | Move keyboard focus |
| `fx_popup` / `fx_step` | Open/close popups; increment/decrement Slider, Spinner, DatePicker, ScrollBar |
| `fx_text` | Clear, append, select range, caret, replace, copy/paste/cut (paste needs dangerous operations) |
| `fx_select_rows` / `fx_selection` | Multi-select rows, select all or clear selection |
| `fx_table` | Rows (filtered, paged, as a snapshot), diff against a snapshot, cells, cell clicks (double click starts the editor), lookup editors, edit/set, sort, columns, selection and scrolling in TableView/TreeTableView |
| `fx_tree` | Expand/collapse one item or all items in TreeView/TreeTableView |
| `fx_tab` / `fx_accordion` / `fx_pagination` | Tabs, accordion panes and pagination |
| `fx_menu` / `fx_context_menu` | Nested MenuBar/MenuButton menu paths and context menus |
| `fx_window` | Focus, close, iconify, maximize, move and resize windows |
| `fx_property` | Read/write JavaFX bean properties or `Node.getProperties()` values |
| `fx_web` | WebView JavaScript execution, DOM query, click and HTML |
| `fx_chart` | Chart title, series and data points |
| `fx_canvas` | Canvas pixel read and coordinate click |
| `fx_media` | MediaView play/pause/stop/seek/volume/mute/rate |
| `fx_image` | Save an ImageView image as PNG; an existing file is only replaced with `overwrite=true` |
| `fx_tooltip` / `fx_idle` | Read tooltips / wait for queued FX work |
| `fx_wait_for_window` | Wait until a window with a matching title exists |
| `fx_retry` | Retry a tool call until it succeeds; a tool that changes the UI is only retried after errors that show it did not start (`force=true` retries every error) |
| `fx_exec` | Generic access to the extended operation set |

`fx_click` understands `button` (`PRIMARY`/`SECONDARY`/`MIDDLE`), `mode` (`fire` or `mouse`), `modifiers` and `requireVisible`/`requireEnabled`. `fx_press_key` accepts `modifiers`, `fx_assert` checks selection, row counts, focus, progress, tooltips and arbitrary properties, and `fx_screenshot` accepts a crop region (`x`, `y`, `width`, `height`).

Examples:

```
fx_select(selector="customerTable", value="Sample Inc. | CH")
fx_select(selector="customerTable", index=3)
fx_set_value(selector="deliveryDate", value="2026-12-01")
fx_click_menu(menu="File", item="Save as...")
fx_set_expanded(selector="orderTree", value="Order 1001 | open")
fx_select(selector="orderTree", value="Order 1001 | open")
fx_click(selector="role=button", within="#dialog", nth=1)
fx_wait_for(selector="statusLabel", text="Saved", timeoutMs=5000)   # at most 120000
fx_screenshot_diff(selector="#statusPane", baseline="fxpilot/status.png", tolerance=0.005)
```

`fx_batch` runs several calls in one request, which keeps a multi-step interaction compact:

```
fx_batch(calls=[
  {"tool": "fx_set_text", "args": {"selector": "nameField", "text": "Sample Inc."}},
  {"tool": "fx_assert",   "args": {"selector": "nameField", "text": "Sample Inc."}},
  {"tool": "fx_click",    "args": {"selector": "okButton"}}
])
```

Tree tables: `fx_get_node` returns the visible rows (indented, `cell | cell`) and `rowCount`, so a tree that is collapsed only shows what is expanded. `fx_set_expanded` expands the parents automatically, and `fx_select` by row text also opens collapsed branches. Reading a tree never loads the children of a collapsed `TreeItem` that creates them on demand (one that overrides `getChildren()`), and `expandedItems` lists only items whose parents are expanded. A search by text looks through the loaded items first and then loads at most 1,000 collapsed branches (3 s); after that it fails and asks you to expand the parent branch first. If a tree has thousands of rows, `maxDepth` and `full` on `fx_get_tree` keep the output manageable.

Lists and choices: `items` and `value` of a ComboBox, ChoiceBox or ListView are the `toString()` texts. When the user reads something else (a string converter or a cell factory), `fx_get_node` adds `shownItems` and `shownValue`. `fx_select(value=...)` accepts both and compares the `toString()` text first. An editable ComboBox takes a text that is no entry through its string converter; a text that the converter rejects gives `INVALID_VALUE`.

Menus: `fx_click_menu`, `fx_menu` and `fx_context_menu` toggle a `CheckMenuItem` or `RadioMenuItem` before its handler runs, as a click in the open menu does. A radio item in a `ToggleGroup` stays selected when it is fired again.

If a node cannot be read (e.g. the `toString()` of an application item throws), `fx_get_tree` reports it with `infoError` and still returns the other nodes. Clicking a disabled node still answers `done`, with a `warning`; pass `requireEnabled=true` to get `NODE_DISABLED` instead.

### Ambiguous selectors

A selector such as `.button` can match several nodes. Actions then use the first match and add `"matches": 3` and a `warning` to the response, and `fx_find` lists all candidates:

```
fx_find(selector=".button")
fx_assert(selector=".button", count=3)
```

For the second node of `fx_drag` and `scrollTo` (`target`), the count is `targetMatches`, and `targetNth` picks a match.

With `-Dfxpilot.strictSelectors=true` (or `FXPILOT_STRICT=true`, or the agent argument `strictSelectors=true`), ambiguous actions fail instead of guessing. This applies to every operation that changes something, including keys, drags with source and target, menus and `fx_set_expanded`; reads keep using the first match, and so does `within`:

```json
{"error": "Selector '.button' matches 2 nodes: Button#ok \"OK\", Button#cancel \"Cancel\". Use a more specific selector, nth=<index>, or call fx_find to list them.",
 "code": "NODE_AMBIGUOUS",
 "details": {"selector": ".button", "matches": 2,
             "candidates": [{"type": "Button", "id": "ok", "text": "OK", "ref": "...", "uid": "n4"}, ...]}}
```

While a modal dialog is open, matches inside the dialog (and the windows it owns) come before matches in the windows it blocks, because a user can only reach the dialog. `text=OK` therefore hits the dialog's button even when the main window has one too. An action on a node behind the dialog still runs, but the answer carries `blockedBy` with the dialog's title and a `warning`.

Errors carry `details` that tell the agent how to continue: the candidates of an ambiguous selector (pick one by `uid=`), and for `NODE_NOT_FOUND` nodes with a similar text or id (`text=ok` finds the button `OK`). The MCP server passes them on in the tool error.

### Dialogs, forms and tables

These are the places where agents most often lose track of a real application.

**Modal dialogs.** An action whose handler opens a modal dialog (`showAndWait`, an `Alert`) returns `status: "pending"` with the dialog's `title`, `message`, `buttons` and `defaultButton`. Answer it first with `fx_window(action="accept")` / `"dismiss"` or a click on one of its buttons. The answer also has an `actionId`: `fx_exec(op="actionStatus", args={actionId: "..."})` tells later whether the action is `running`, `done` or `failed` (see [Error codes](error-codes.md#error-codes)). Some applications open the dialog a moment later with `Platform.runLater`, e.g. after a validation; `settleMs` waits for that and reports it the same way. The answer comes as soon as a new modal dialog is open; without one it takes the full time, at most 10000 ms:

```
fx_click(selector="saveButton", settleMs=500)
→ {"status": "done", "dialogs": [{"title": "Validation", "message": "Quantity must be positive", "buttons": ["OK"], "defaultButton": "OK"}], ...}
```

`fx_window(action="close")` goes through the same path as the title bar's X: an `onCloseRequest` handler can veto it (unsaved changes), and the answer reports `stillOpen`. `force=true` hides the window without asking.

**Form fields.** Many forms take a value only on ENTER or when the field loses focus. `commit` does that after the text is in the field; `typed=true` types the text key by key for filters and auto-completion:

```
fx_set_text(selector="quantity", text="12", commit="tab")
fx_set_text(selector="customerFilter", text="Samp", typed=true)
```

**Table rows by content.** `row` accepts `Column=Value[;Column=Value]` everywhere it accepts an index, so a step keeps working when the application sorts or inserts rows. No match gives `ROW_NOT_FOUND`, several matches `NODE_AMBIGUOUS` with the row indices. `fx_table(action="rows")` reads rows with `where`, `cells`, `from`/`to` and `limit`; a `snapshot` and a later `diff` show what an action changed. Cells are the text the user sees: a cell factory that shows a status enum as "Aborted" or a date in the application's format is applied, also to rows outside the viewport. `raw=true` returns the model values instead; `where` and `row` compare the model values first and the shown text only when no row matches by its model values, so older plans find the same rows; with `raw=true`, `where` compares only the model values. `action="cell"` returns the shown text too, and `fx_select(value=...)` tries the raw row text before the shown one. A snapshot of a table too large to render in time keeps the model values (`raw: true`). `fx_get_node` lists `items`/`selectedRow` as model values. Reading the shown text of a very large table can fail with `TABLE_TOO_SLOW` after 5 s:

```
fx_table(selector="orders", action="cell", row="Order=4711", column="State")
fx_table(selector="orders", action="rows", snapshot="before")
fx_click(selector="releaseButton")
fx_table(selector="orders", action="diff", snapshot="before", key="Order")
→ {"added": [], "removed": [], "changed": [{"key": "4711", "cells": {"State": {"before": "new", "after": "released"}}}], "unchanged": 41}
```

**Setting cells.** `fx_table(action="cellSet")` converts `value` to the type of the column before it commits: with the string converter or the choices of the cell editor if there are any, otherwise as a number, `true`/`false`, enum constant or ISO date, following the values in the column. `INVALID_VALUE` means that the text does not fit, or that the type of an empty column is unknown; use the cell editor then.

**Cell clicks and lookup editors.** `fx_table(action="click")` sends real mouse events into a cell: one click
selects the row, `clicks=2` starts the cell editor (or opens what the application opens on a double click), and the
answer names an active editor as `editor`, so its parts can be addressed with `within=uid=...`.
`fx_table(action="lookup")` starts a cell editor that contains a lookup button (a field plus "..."), clicks the
button (`buttonIndex`, default 0) and reports a modal dialog as `pending`.

```
fx_table(selector="orders", action="click", row="Order=4711", column="State", clicks=2)
fx_table(selector="orders", action="lookup", row="Order=4711", column="Customer")
```

`fx_select_rows` no longer switches a single-selection table to multiple selection on its own; pass `force=true` if that is really wanted.

