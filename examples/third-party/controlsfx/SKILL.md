---
name: controlsfx-fxpilot
description: Build, start and drive the ControlsFX sampler (FXSampler with the ControlsFX samples) through FxPilot on Java 11+, with selectors that work for each sample, replay plans and the pitfalls found while writing them. Use when an agent should operate the ControlsFX sampler, extend its plans, or use it as a third-party test target for FxPilot.
---

# ControlsFX sampler with FxPilot

The ControlsFX sampler is a second test target besides the FxPilot demo. It runs fully on the module path and uses
custom controls, anonymous subclasses, a tree of model objects, nested table headers, JavaFX and ControlsFX
dialogs and a wizard, and none of its controls were named for automation. Everything below was tested on Windows
with JavaFX 17.0.21, ControlsFX 11.2.2, Java 21 and 25, and FxPilot 1.2.0.

## Build and start

- Build once: `buildControlsFX.bat [win|linux|linux-aarch64|mac|mac-aarch64]` or `./buildControlsFX.sh`
  (platform detected). Result: `build/lib/`, `build/javafx/` and the argument file `build/controlsfx.args`.
- Start with `startControlsFX.bat -Java <java 11+ java.exe>`; without `-Java` (or `JAVA`) the `java` on the PATH
  runs. Pass `-ReadOnly false` for the plans; the default is read-only. Port 8767, token in the per-user token
  file, so the MCP tools need `port=8767`.
- By hand: `java -javaagent:fxpilot.jar=port=8767,token=auto @build/controlsfx.args`. The argument file carries
  `--add-modules jdk.httpserver,java.net.http`: the agent sits on the class path and its modules are not resolved
  with the main module otherwise.
- Check with `fx_health port=8767`: `javafx` should be `17.0.21…`, `readonly` false, title `FXSampler!`.
- To restart, stop the process listening on 8767. `fx_window action=close` is refused with
  `fxpilot.dangerous=false`; closing the main window ends the sampler.

## Opening a sample

The left side is a search field (`.search-box`) above a TreeView of samples. Its items are model objects, so
`fx_select` on the TreeView by value does not work, and only the visible cells exist. Filter first, then click the
cell by its text, then select the "Sample" tab:

```json
{"tool": "fx_set_text", "args": {"selector": ".search-box", "text": "Toggle"}}
{"tool": "fx_click", "args": {"selector": "text=ToggleSwitch", "within": "TreeView"}}
{"tool": "fx_select", "args": {"selector": "TabPane", "value": "Sample"}}
{"tool": "fx_wait_for", "args": {"selector": "ToggleSwitch", "visible": true, "timeoutMs": 10000}}
```

- The search matches the display names, with their spaces: `List Selection` finds "List Selection View",
  `ListSelectionView` finds nothing.
- When a category and a sample have the same name ("Dialogs" > "Dialogs", "Textfields" > "TextFields"), select the
  visible row instead: after the filter, row 0 is "ControlsFX", row 1 the category, row 2 the sample, so
  `fx_select selector=TreeView index=2`. Do not use `nth`: the virtual flow reuses cells, and the order of the
  matches is not the order on screen.
- The tab pane keeps the tab of the last sample. With "Source", "JavaDoc" or "Css" selected the sample's controls
  are not in the scene graph and every selector fails with `NODE_NOT_FOUND`. Always select "Sample".
- Samples are created once and stay as you left them. Plans must set the state they rely on at the start and
  reset it at the end.
- Only the open sample is in the scene graph, so type selectors such as `CheckBox` need no scope for the sample,
  but most samples have a control panel on the right (a `ScrollPane` with `.sample-name`, the description and
  options); use `within=ScrollPane` for it.

## Selectors per sample

| Sample (search text) | What works |
|---|---|
| ToggleSwitch (`Toggle`) | `ToggleSwitch` with `nth` 0..3 (the second is disabled, the third starts on); `fx_set_checked`, `fx_assert checked` |
| CheckListView (`CheckListView`) | Item check boxes `CheckBox within=CheckListView` (`nth` = item index); "Check 'Item 2'" is `CheckBox within=ScrollPane`; result labels `text=Item 0, Item 2` or `text=<empty>` within `ScrollPane` |
| List Selection View (`List Selection`) | Lists `source-list-view` and `target-list-view` (real ids); buttons `.move-to-target-button`, `.move-to-target-all-button`, `.move-to-source-button`, `.move-to-source-all-button` (icon-only); `fx_assert rowCount` on the lists |
| TextFields (`TextFields`, row 2) | `.clearable-field` (`nth=1` is the password field); clear button `.clear-button` (`nth` per field) with `mode=mouse`; `text=Toggle Editable`; `property=editable` |
| TableView2 (`TableView2`) | `.table-view2` (the class is `TableView2Sample`, so `TableView2` does not match); columns `First Name`, `Last Name` (below "Full Name"), `City`, `Age`, `Birthday`, `Active`; options `text=Show Data` etc. |
| Dialogs (`Dialogs`, row 2) | `text=Show` with `nth` 0..3 (information, confirmation, warning, error); `text=TextField`, `text=Initial Value Set`, `text=Set Choices (< 10)`; `text=Login`, `text=Exception`, `text=Linear Wizard`, `text=Branching Wizard` |
| Login dialog | `CustomTextField within=DialogPane`, `CustomPasswordField within=DialogPane`, `text=Login within=DialogPane` |
| Linear wizard | `firstName`, `lastName` (real ids); `text=Next within=WizardPane`; page texts `text*=Welcome, Ada Lovelace!`, `text=Goodbye!`; finish with `fx_window action=accept` |
| RangeSlider (`RangeSlider`) | Read only: `property=lowValue` / `highValue` on `RangeSlider`; the text fields next to it are bound and `fx_set_text` fails with "A bound value cannot be set" |

## Dialogs

- Modal dialogs come back as `status=pending` with `dialogs` (title, message, buttons, `defaultButton`). Answer
  them with `fx_window action=accept` (default button) or `dismiss` (cancel button), or click a button within
  `DialogPane`.
- The confirmation dialog ("You do want dialogs right?") has OK and Cancel, the text input dialog ("Name Check") a
  `TextField within=DialogPane`.
- The login dialog closed on Login with the user `pilot` and the test password. Plans store the password as
  `${password}` and need `--var-env password=NAME`.
- The wizard is a dialog whose pages are anonymous subclasses of `WizardPane`; `within=WizardPane` finds them with
  FxPilot 1.2.0 and later. Its finish button is `"Finish "` with a trailing space, and selectors are trimmed, so
  `text=Finish ` does not match. Use `text*=Finish` or `fx_window action=accept`.
- The first wizard after a start opens slowly; wait for `firstName` before typing and give the page changes 10
  seconds, or a run fails now and then at the second page.

## Pitfalls

- `ToggleSwitch` is neither a CheckBox nor a Toggle. FxPilot 1.2.0 switches it through its `selectedProperty()`;
  older versions answer `UNSUPPORTED_NODE`, and a plain click does nothing (the skin listens for mouse release on
  `.thumb-area`).
- The clear buttons of the clearable fields react to the mouse release only: `fx_click mode=mouse`.
- TableView2 fills its rows with random ages and birthdays at every start; address rows by the names and the city.
  `row=First Name=First Name:  0;City=City: 1` (two spaces after the colon) is unique, while the names repeat every
  20 rows and the cities every 3, so most pairs match two rows and the call answers `NODE_AMBIGUOUS` with the
  indices.
- "Show Data" off sets the table's items to `null`; `rowCount` is 0 then.
- `fx_get_view` and `fx_find` report the tree cells as `TreeCell`; their texts are the display names.
- Password fields read as `***`.
- The plans only switch to the Source tab and back; they read nothing from the JavaDoc, Source and Css tabs.
- Replay counts a step as passed when it answers `pending` with a modal dialog the plan did not expect. After a
  failed run, check `fx_list_windows` for leftover dialogs and restart the sampler before the next run.

## Plans

`plans/` holds nine plans, all passing three times in a row: `navigation`, `toggle-switch`, `checked`,
`list-selection`, `textfields` (needs `--var-env password=NAME`), `tableview2`, `dialogs`, `login` (needs
`--var-env password=NAME`), `wizard`.

`testControlsFX.bat` runs all of them against a fresh instance: it checks that the replay java can run FxPilot
(dry run), starts the sampler with actions enabled, waits for the main window, replays every plan, prints passed
and failed plans, stops the sampler and exits with 0 only when all passed. `-Java` (or `JAVA`) is the Java 11+ for
the sampler, `-ReplayJava` (or `FXPILOT_JAVA`, else `JAVA_HOME`) the Java 11+ for the replay. A plan takes about 5
to 11 seconds; a full run about a minute.
