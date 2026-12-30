# Use FxPilot with other MCP clients

FxPilot is a plain stdio MCP server. Any client that can start a local MCP server can use it: VS Code with GitHub
Copilot, IntelliJ IDEA with Junie or AI Assistant, Cursor, Codex and Gemini CLI. Claude has its own guide with a
plugin and a one-click bundle: [`use-with-claude.md`](use-with-claude.md).

Every client needs the same three things:

| | Value |
|---|---|
| Command | `java` (Java 11 or newer) |
| Arguments | `-jar <path to fxpilot.jar>` |
| Environment | `FXPILOT_URL=http://127.0.0.1:8765` |

Each client stores these three values in its own config format.

## 1. Get the jar

Download it from Maven Central and keep it in one place. These are the same folders the FxPilot installers use.

Windows (PowerShell):

```powershell
New-Item -ItemType Directory -Force "$env:LOCALAPPDATA\FxPilot" | Out-Null
curl.exe -fLo "$env:LOCALAPPDATA\FxPilot\fxpilot-1.3.0.jar" https://repo1.maven.org/maven2/io/github/dbuedenbender/fxpilot/1.3.0/fxpilot-1.3.0.jar
```

Linux and macOS:

```sh
mkdir -p ~/.cache/fxpilot
curl -fLo ~/.cache/fxpilot/fxpilot-1.3.0.jar https://repo1.maven.org/maven2/io/github/dbuedenbender/fxpilot/1.3.0/fxpilot-1.3.0.jar
```

With [JBang](https://www.jbang.dev) you can skip the download: use `jbang` as the command and
`io.github.dbuedenbender:fxpilot:1.3.0` as the only argument; see [`examples/jbang`](../examples/jbang/).

Maven Central publishes the SHA-256 next to the jar (`fxpilot-1.3.0.jar.sha256`). The examples below use
`C:\Users\you\AppData\Local\FxPilot\fxpilot-1.3.0.jar`; replace it with your path. JSON needs the backslashes
doubled.

## 2. Start your app with the endpoint

The MCP server only talks to an app that runs the FxPilot endpoint:

```bat
java -javaagent:C:\path\to\fxpilot-1.3.0.jar=port=8765 -jar YourApp.jar
```

The Maven dependency and `FxPilotServer.startIfEnabled()` work as well; see
[Add the endpoint to your JavaFX app](use-with-claude.md#add-the-endpoint-to-your-javafx-app). The token is
generated and picked up automatically, so no client config below needs one.

## 3. Register the MCP server

### VS Code (GitHub Copilot agent mode)

Run **MCP: Add Server** from the command palette, or add the server to `.vscode/mcp.json` in your project:

```json
{
  "servers": {
    "fxpilot": {
      "type": "stdio",
      "command": "java",
      "args": ["-jar", "C:\\Users\\you\\AppData\\Local\\FxPilot\\fxpilot-1.3.0.jar"],
      "env": { "FXPILOT_URL": "http://127.0.0.1:8765" }
    }
  }
}
```

The top-level key in this file is `servers`. Newer VS Code versions also read a `.mcp.json` in the workspace root.
That file uses the `mcpServers` format shown for Cursor below. Switch Copilot Chat to **Agent** mode; the FxPilot
tools then appear under the tools button. In a workspace in Restricted Mode, VS Code does not start workspace MCP
servers.

### IntelliJ IDEA: Junie

Open **Settings | Tools | Junie | MCP Settings** and click **Add**. Junie opens `~/.junie/mcp/mcp.json`, which
applies to all projects (`.junie/mcp/mcp.json` in a project root applies to that project only):

```json
{
  "mcpServers": {
    "fxpilot": {
      "command": "java",
      "args": ["-jar", "C:\\Users\\you\\AppData\\Local\\FxPilot\\fxpilot-1.3.0.jar"],
      "env": { "FXPILOT_URL": "http://127.0.0.1:8765" }
    }
  }
}
```

### IntelliJ IDEA: AI Assistant

AI Assistant has its own MCP list, separate from Junie: **Settings | Tools | AI Assistant | Model Context Protocol
(MCP)**. Add a server, choose the JSON form and paste the same `mcpServers` block as for Junie.

### Cursor

`~/.cursor/mcp.json` applies to all projects; `.cursor/mcp.json` in a project root applies to that project only.
Use the same `mcpServers` block as for Junie. Cursor lists the server under **Settings | MCP**; enable it there if
it is off.

### Codex (CLI and IDE extension)

```bat
codex mcp add fxpilot --env FXPILOT_URL=http://127.0.0.1:8765 -- java -jar C:\Users\you\AppData\Local\FxPilot\fxpilot-1.3.0.jar
```

The command writes the server to `~/.codex/config.toml`, which the CLI and the IDE extension share. This is the
TOML `codex mcp add` generates (an inline `env = { FXPILOT_URL = "http://127.0.0.1:8765" }` is accepted as well):

```toml
[mcp_servers.fxpilot]
command = "java"
args = ["-jar", 'C:\Users\you\AppData\Local\FxPilot\fxpilot-1.3.0.jar']

[mcp_servers.fxpilot.env]
FXPILOT_URL = "http://127.0.0.1:8765"
```

`codex mcp list` shows the registration and `codex mcp get fxpilot` prints the effective command, arguments and
environment.

### Gemini CLI

Add the `mcpServers` block from the Junie section to `~/.gemini/settings.json` (all projects) or
`.gemini/settings.json` in a project root. Inside a session, `/mcp` shows whether the server is connected.

### Any other client

Most clients accept the `mcpServers` JSON from the Junie section. If a client asks for the fields one by one, use
the command, arguments and environment from the table at the top. Another ready-to-copy file is
[`examples/mcp/generic-mcp.json`](../examples/mcp/generic-mcp.json).

## First prompt

Start the app with the endpoint, then ask the agent:

> Call `fx_health` and `fx_get_view`. Tell me what window is open and list the main controls.

`fx_health` returns notes from the app's operator, for example buttons that print or write to production systems.
Clients without the Claude plugin do not get FxPilot's workflow skill, so it helps to say in the first prompt that
the agent should respect those notes. [`SKILL.md`](../SKILL.md) contains the same guidance in a form you can add to
a client's custom instructions (for example `.github/copilot-instructions.md` or `AGENTS.md`).

## Too many tools

From 1.4 `tools/list` offers the 17 `core` tools by default (up to 1.3: `standard`), which fits clients that cap the number of tools. Set
`FXPILOT_TOOLS=standard` (44 tools) next to `FXPILOT_URL` when the agent should record and replay plans or use the
table, tree, menu and window tools, and `FXPILOT_TOOLS=all` (60 tools) for the extended tools. `fx_exec` stays
available in every profile, so no operation becomes unreachable. See [Tool profiles](tools.md#tool-profiles).

## Troubleshooting

| Symptom | Fix |
|---|---|
| The server does not start | Run the command from the table at the top in a terminal. `java -version` must report 11 or newer; machines that run an old app often have an old `java` on `PATH`, so use the full path to a newer `java.exe` as the command. |
| `Cannot reach the app` | The app is not running with the endpoint, or on another port than `FXPILOT_URL`. |
| The tools do not appear | The client is not in agent mode, or the server is registered but disabled in the client's MCP settings. |

Safety settings (read-only mode, deny list, dangerous operations) are the same for every client:
[`use-with-claude.md#safety`](use-with-claude.md#safety).
