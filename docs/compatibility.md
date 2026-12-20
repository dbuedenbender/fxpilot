# Compatibility

Current as of FxPilot 1.2.0 (HTTP API version 1).

## Java and JavaFX

| Component | Supported |
|---|---|
| Application and library | Java 11 or newer. The jar is compiled with `--release 11`. |
| JavaFX | JavaFX 11 or newer. FxPilot compiles against JavaFX 11 (`javafx-controls` is a provided dependency); newer versions work but are not the compile target. |
| Tests | JDK 21. The headless UI tests use JavaFX 21 and Monocle 21; JavaFX 11 crashes in its native font code on current JDKs. |
| MCP server | Java 11 or newer. CI runs the stdio smoke test on JDK 11. |
| Module path | The jar is the JPMS module `io.github.dbuedenbender.fxpilot` and exports only the endpoint and MCP packages. Classpath use works too; modular apps on the class path need `--add-modules jdk.httpserver`. |

JavaFX 8 and older are not supported. FxPilot needs a running JavaFX toolkit; it does not start one.

## Operating systems

| System | Status |
|---|---|
| Windows | Tested. CI runs `clean verify` (build and headless UI tests) on `windows-latest`; the demo applications were verified manually. |
| Linux | Tested. CI runs the build and the headless UI tests on `ubuntu-latest`. |
| macOS | Tested. CI runs `clean verify` (build and headless UI tests) on `macos-latest`. |

## Display and input

- The test suite runs headless with Monocle (`-Dglass.platform=Monocle -Dmonocle.platform=Headless
  -Dprism.order=sw`); no display is needed.
- Robot tools (`fx_robot_click`, `fx_robot_drag`) use screen coordinates and need the window in the foreground. They
  can be off on multi-monitor setups with different scaling; verify them per environment.
- Synthetic clicks and key events do not depend on the mouse or keyboard focus of the desktop.

## Known limits

The current list is in [troubleshooting.md](troubleshooting.md#what-fxpilot-does-not-do). The most important ones:

- `WebView` DOM access is limited to the optional JavaScript bridge (`fx_web`); there is no browser-automation model.
- `Canvas` is pixel/coordinate based; there is no structured drawing model.
- Native OS dialogs (file chooser, print dialog) cannot be automated through JavaFX. Charts are read-only.
- Table and tree rows are matched as strings, not as domain objects. Direct cell writes depend on the cell editor.
- `TreeTableView` exposes visible (expanded) rows only; expand branches with `fx_set_expanded` or `fx_tree`.
- Media controls need a `MediaPlayer` exposed by the `MediaView`.

## Release policy

FxPilot uses `major.minor.patch`.

- **Patch** releases contain fixes only.
- **Minor** releases add tools, options and behaviour. Within a major version, the public API classes, tool
  names, existing argument names and recorded plans stay compatible.
- **Security and safety defaults may change in a minor release** when the previous default exposes users to
  avoidable risk. Such a change must keep the previous behaviour available as an explicit setting (for
  example `token=none`, `fxpilot.dangerous=true`, `FXPILOT_EXEC=true`) and list it under *Changed* in the
  changelog with the reason and the opt-out. FxPilot 1.2.0 uses this for the token default.
- **Major** releases may rename or remove tools, change argument semantics, or raise the HTTP API or plan
  version.

## Version compatibility

- The HTTP API version is reported by `GET /health` as `apiVersion`; additive changes keep it, breaking changes raise it.
- FxPilot 1.x keeps the tool names and existing arguments compatible. Behaviour changes are listed in
  [CHANGELOG.md](../CHANGELOG.md).
- A plan recorded with a newer `planVersion` is rejected rather than replayed with different semantics.
