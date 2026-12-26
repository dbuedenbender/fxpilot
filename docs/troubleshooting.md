# Troubleshooting and FAQ

## Troubleshooting

| Symptom | Cause / fix |
|---|---|
| `HTTP 503: JavaFX toolkit is not running (yet)` | The app is starting or has no FX thread yet. Call `fx_wait_for_window` (or `fx_wait_for`) first; it keeps polling while the toolkit starts. Other tools, including `fx_health`, fail at once with this error. |
| `Cannot reach the app at ...` | Wrong port, `-Dfxpilot.port` missing, or the app ended. |
| Nothing listens and stderr says `JavaFX not found` | The app runs without JavaFX on the class/module path, or JavaFX is older than 11. |
| `NoClassDefFoundError: com/sun/net/httpserver/HttpServer` | Modular app with FxPilot on the class path: add `--add-modules jdk.httpserver`, or put `fxpilot.jar` on the module path. |
| Agent loads but prints "without port" | Pass `=port=8765` to `-javaagent`. |
| `Address already in use` | Pick another port per app. The Java agent retries a busy port for 10 seconds, so an app that restarts itself keeps its endpoint. |
| `ESCAPE` does not close a dialog | Call `fx_press_key` without a selector, so the event reaches the focused node and the scene. |


## What FxPilot does not do

The supported platforms are collected in [compatibility.md](compatibility.md).

- `WebView` DOM access is limited to the optional JavaScript bridge (`fx_web`); there is no browser-automation model for downloads, dialogs or cross-origin pages.
- `Canvas` support is pixel/coordinate based (`fx_canvas`); there is no structured drawing model.
- Native OS dialogs (file chooser, print dialog) cannot be automated through JavaFX. Charts are read-only; there is no data-point selection API.
- Table/tree rows are matched as strings (`cell | cell`), not as domain objects. Direct cell writes are best effort and depend on the cell editor being present.
- `TreeTableView` only exposes visible (expanded) rows; use `fx_set_expanded`/`fx_tree` to open branches.
- Robot tools need the window in the foreground and are not reliable on multi-monitor setups with different scaling.
- Media controls require a `MediaPlayer` exposed by the `MediaView`.


## How it compares to TestFX

TestFX drives a JavaFX app from the inside as a test library, with JUnit integration and headless support. FxPilot is not a test framework: it is a runtime endpoint for an AI agent, starts with one VM option or one method call, needs no test code, and works on any app including third-party ones. Use TestFX for regression suites, FxPilot for exploratory driving and verification while developing.

