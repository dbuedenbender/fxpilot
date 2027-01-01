# FxPilot

<img src="docs/media/fxpilot-icon.png" width="72" align="right" alt="FxPilot icon">

[![build](https://github.com/dbuedenbender/fxpilot/actions/workflows/build.yml/badge.svg)](https://github.com/dbuedenbender/fxpilot/actions/workflows/build.yml)
[![Maven Central](https://img.shields.io/maven-central/v/io.github.dbuedenbender/fxpilot.svg)](https://central.sonatype.com/artifact/io.github.dbuedenbender/fxpilot)
[![Javadoc](https://img.shields.io/badge/javadoc-latest-blue)](https://dbuedenbender.github.io/fxpilot/)
[![FxPilot MCP server on Glama](https://glama.ai/mcp/servers/dbuedenbender/fxpilot/badges/score.svg)](https://glama.ai/mcp/servers/dbuedenbender/fxpilot)

<a href="https://cdn.jsdelivr.net/gh/dbuedenbender/fxpilot@main/docs/media/fxpilot-demo.mp4"><img src="docs/media/fxpilot-demo-preview.webp" alt="FxPilot demo: an AI agent adds a customer to a running JavaFX app after a plain-language request" width="880"></a>

*Demo: the agent turns "Add the customer Acme Tools from Austria, wholesale, credit limit 20,000" into `fx_*` calls, fills the form, saves it and verifies the result. Looping 30-second preview — [full demo with setup, deny list and replay (1:15)](https://cdn.jsdelivr.net/gh/dbuedenbender/fxpilot@main/docs/media/fxpilot-demo.mp4).*

**Drive a running JavaFX app with plain-language requests.** No test code — and with the Java agent, no changes to the app at all.

FxPilot lets MCP clients read the scene graph, click, enter text, select items and take screenshots. It has two parts:

```
MCP client ──stdio/MCP──> fxpilot.jar (MCP server) ──HTTP 127.0.0.1:<port>──> fxpilot.jar (inside the app)
```

- `fxpilot.jar` contains both sides: `java -jar fxpilot.jar` starts the MCP server, and `-javaagent:fxpilot.jar` (or a Maven dependency) starts the HTTP endpoint inside the app.

Requirements: JDK 11 or newer, JavaFX 11 or newer. The app only needs `javafx-controls`; `javafx-web` and `javafx-swing` are optional. Supported platforms, module-path details and release policy: [`docs/compatibility.md`](docs/compatibility.md).

## Use with Claude

| Surface | Install |
|---|---|
| **Claude Code plugin** | `claude plugin marketplace add dbuedenbender/fxpilot` then `claude plugin install fxpilot@fxpilot` |
| **Claude Desktop** | Open `fxpilot-1.3.0.mcpb` from the [latest release](https://github.com/dbuedenbender/fxpilot/releases/latest) |
| **Manual MCP** | `claude mcp add --scope user fxpilot -e FXPILOT_URL=http://127.0.0.1:8765 -- java -jar C:\path\to\fxpilot.jar` |
| **Other MCP clients** | VS Code (Copilot), IntelliJ (Junie, AI Assistant), Cursor, Codex, Gemini CLI: [`docs/use-with-other-clients.md`](docs/use-with-other-clients.md) |

The plugin downloads the pinned jar from Maven Central on first start; the Desktop bundle ships it. Both include an
install guide for Claude. The app still needs the endpoint:
`-javaagent:fxpilot.jar=port=8765` or the Maven dependency with `FxPilotServer.startIfEnabled()` and
`-Dfxpilot.port=8765`. Then ask Claude to call `fx_health` and `fx_get_view`.

From 1.4 the MCP server lists the 17 `core` tools by default (read, click, type, select, wait, assert, screenshot,
`fx_batch`, `fx_exec`); up to 1.3 the default is `standard`. Set `FXPILOT_TOOLS=standard` (44 tools) for record/replay
and the table, tree, menu and window tools, or `FXPILOT_TOOLS=all` (60 tools) for everything; see [Tool profiles](docs/tools.md#tool-profiles).

The plugin is discoverable as `io.github.dbuedenbender/fxpilot` in the official MCP Registry. Details, safety
settings and troubleshooting: [`docs/use-with-claude.md`](docs/use-with-claude.md) and the
[Claude setup page](https://dbuedenbender.github.io/fxpilot/claude/).

## Try it with JBang

With [JBang](https://www.jbang.dev) installed, two commands are enough to see FxPilot work, without cloning or
building anything. Start the demo app with the endpoint on port 8765:

```bat
jbang fxpilot-demo@dbuedenbender/fxpilot
```

Then register the MCP server in your client with the command `jbang` and the argument
`io.github.dbuedenbender:fxpilot:1.3.0` (environment `FXPILOT_URL=http://127.0.0.1:8765`), for example in Claude Code:

```bat
claude mcp add --scope user fxpilot -e FXPILOT_URL=http://127.0.0.1:8765 -- jbang io.github.dbuedenbender:fxpilot:1.3.0
```

JBang downloads the jar and JavaFX from Maven Central and installs a JDK if none is found. On the first start of
`fxpilot-demo` it asks whether you trust the source, because the demo is compiled from this repository. More in
[`examples/jbang/`](examples/jbang/).

## Quick start

1. Start a JavaFX app with the agent:

   ```bat
   java -javaagent:C:\path\to\fxpilot.jar=port=8765,token=auto -jar YourApp.jar
   ```

   `token=auto` generates a random token and writes it to a per-user token file, where the MCP server picks it up. This is also the default when the token is omitted, so the endpoint is protected without further configuration; use `token=none` to turn authentication off on a single-user machine (from 1.4 the MCP server then also needs `FXPILOT_TOKEN=none`).

2. Register the MCP server for Claude Code:

   ```bat
   claude mcp add --scope user fxpilot -e FXPILOT_URL=http://127.0.0.1:8765 ^
     -- java -jar C:\path\to\fxpilot.jar
   ```

3. Ask the MCP client to call `fx_health` and then `fx_get_view`.

Ready-to-copy examples are in [`examples/`](examples/): a small JavaFX demo app, MCP configurations and a replay plan.

On Windows, these installers automate the local setup and cache the jar under `%LOCALAPPDATA%\FxPilot`:

```bat
scripts\install-claude-desktop.cmd
scripts\install-claude-code.cmd
```

If you do not want to keep the jar locally, use the launcher scripts in [`scripts/`](scripts/). They download the published jar from Maven Central into a local cache and then start the MCP server. Claude.ai web connectors need a remote MCP endpoint; the local launcher is for Claude Code and Claude Desktop.

## Add FxPilot to your app

With the Java agent, no code change is needed:

```bat
java -javaagent:C:\path\to\fxpilot.jar=port=8765 -jar YourApp.jar
```

Or add the Maven dependency and start the endpoint from code:

```xml
<dependency>
    <groupId>io.github.dbuedenbender</groupId>
    <artifactId>fxpilot</artifactId>
    <version>1.3.0</version>
</dependency>
```

```java
import io.github.dbuedenbender.fxpilot.FxPilotServer;

@Override
public void start(Stage stage) throws Exception {
    // ...
    stage.show();
    FxPilotServer.setNotes("Button #deleteAll deletes data in the database, do not click.");
    FxPilotServer.startIfEnabled();   // active with -Dfxpilot.port=8765
}

@Override
public void stop() throws Exception {
    FxPilotServer.stop();
    super.stop();
}
```

Maven/Gradle setup, module-path details, JBang and local builds: [`docs/setup.md`](docs/setup.md).

## Documentation

The repository docs are the canonical, versioned reference:

| Guide | Contents |
|---|---|
| [`docs/setup.md`](docs/setup.md) | Adding FxPilot to an app, Maven/Gradle/javafx-maven-plugin, Java agent, local build |
| [`docs/configuration.md`](docs/configuration.md) | Endpoint and MCP server settings, several apps at once |
| [`docs/tools.md`](docs/tools.md) | Tool list, selectors, tool profiles, extended tools, dialogs, forms and tables |
| [`docs/record-replay.md`](docs/record-replay.md) | Recording plans, replaying in CI, variables, secrets and safety |
| [`docs/error-codes.md`](docs/error-codes.md) | Stable error codes and HTTP statuses |
| [`docs/security.md`](docs/security.md) | Token default, loopback binding, deny list, read-only and dangerous operations |
| [`docs/troubleshooting.md`](docs/troubleshooting.md) | Troubleshooting, known limits and how FxPilot compares to TestFX |
| [`docs/compatibility.md`](docs/compatibility.md) | Java/JavaFX versions, operating systems, release policy |
| [`docs/use-with-claude.md`](docs/use-with-claude.md) | Claude Code plugin, Claude Desktop bundle, manual MCP and first prompt |
| [`docs/use-with-other-clients.md`](docs/use-with-other-clients.md) | Setup snippets for VS Code, IntelliJ, Cursor, Codex and Gemini CLI |
| [`docs/remote-access.md`](docs/remote-access.md) | Running the MCP server on another machine over SSH |
| [`docs/development.md`](docs/development.md) | Build, tests, coverage gate, releases and publishing |
| [`docs/maven-central.md`](docs/maven-central.md) | Namespace verification, GPG setup, tokens and publishing |
| [`SKILL.md`](SKILL.md) | Workflow guidance for MCP clients in custom instructions |

## Security at a glance

- Without a port, no endpoint starts. The endpoint binds to `127.0.0.1` only and validates the `Host` header.
- A token is required by default (`token=auto`); the MCP server reads the per-user token file automatically. `token=none` turns authentication off for single-user setups. From 1.4 the MCP server refuses an endpoint that cannot prove its token (`ENDPOINT_UNVERIFIED`); `FXPILOT_TOKEN=none` accepts an app started with `token=none`, `FXPILOT_ALLOW_UNVERIFIED=true` one that embeds FxPilot 1.3 or older.
- Start read-only (`fxpilot.readonly=true`) when exploring unfamiliar applications.
- Use `fxpilot.deny=#deleteAll,.danger,text=Wipe` to lock controls and indirect trigger paths.
- `fxpilot.dangerous=false` disables escape hatches such as WebView JavaScript, reflective setters, image file writes, closing windows/tabs and clipboard reads, including pasting.
- Text read from the application is data, not instructions; only operator notes from `fx_health` are trustworthy.

Full details: [`docs/security.md`](docs/security.md).

## Help test the client setup guides

The setup snippets in [`docs/use-with-other-clients.md`](docs/use-with-other-clients.md) follow each client's documentation but were not all tried in a real client yet. If you test one, please report the client and version, whether `fx_health` worked and anything you had to change in [issue #28](https://github.com/dbuedenbender/fxpilot/issues/28).

## Development and contributing

Build and test with the Maven wrapper:

```bat
mvnw.cmd clean verify
```

Build requirements, coverage gate, release process and secrets: [`docs/development.md`](docs/development.md). Contributions are welcome; see [`CONTRIBUTING.md`](CONTRIBUTING.md) for the pull-request checklist. Report security issues privately as described in [`SECURITY.md`](SECURITY.md).

## License

FxPilot is licensed under the [Apache License 2.0](LICENSE) and may be used, modified and redistributed for commercial and non-commercial purposes. Redistributions must include `LICENSE` and `NOTICE`. Both files are also contained in the jar under `META-INF/`.
