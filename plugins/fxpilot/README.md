# FxPilot for Claude Code

FxPilot gives Claude MCP tools for a running JavaFX desktop application: read the scene graph, click, type, select,
answer dialogs, compare tables and take screenshots. The plugin contains the MCP server launcher and a skill that
explains the setup and the workflow.

## Install

```bat
claude plugin marketplace add dbuedenbender/fxpilot
claude plugin install fxpilot@fxpilot
```

## Add the endpoint to the JavaFX app

No code change:

```bat
java -javaagent:C:\path\to\fxpilot.jar=port=8765 -jar YourApp.jar
```

Or as the Maven dependency `io.github.dbuedenbender:fxpilot:1.2.0`, calling `FxPilotServer.startIfEnabled()` after
`stage.show()` and starting with `-Dfxpilot.port=8765`. Java 11+ and JavaFX 11+ are required.

## What the plugin runs and downloads

On first start the launcher downloads `fxpilot-1.2.0.jar` from Maven Central
(`https://repo1.maven.org/maven2/io/github/dbuedenbender/fxpilot/1.2.0/`) into the plugin data directory and verifies
its SHA-256 (`305f62b0bd9017150a7ac778d949eb850120d7920248dcc06f4c2e07f643f296`) before running it. It starts the
Maven Central jar with Java 11+ (`java` on `PATH`, or the configured executable) and connects only to the loopback
endpoint in the app. It sends nothing to Maven Central or any other service after the download, has no telemetry, and
does not read credentials from the environment; the optional static token comes from the plugin settings.

The MCP server exposes the `fx_*` tools. Write tools can change the application; start with read-only
(`-Dfxpilot.readonly=true`) for unfamiliar or production-like apps. See
[`docs/use-with-claude.md`](https://github.com/dbuedenbender/fxpilot/blob/main/docs/use-with-claude.md) and
[`SECURITY.md`](https://github.com/dbuedenbender/fxpilot/blob/main/SECURITY.md).

License: Apache-2.0. FxPilot is not affiliated with Anthropic.
