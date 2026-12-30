# MCP configurations

## Claude Code

```bat
claude mcp add --scope user fxpilot ^
  -e FXPILOT_URL=http://127.0.0.1:8765 ^
  -- java -jar C:\path\to\fxpilot.jar
```

Check the registration:

```bat
claude mcp list
```

Inside Claude Code, `/mcp` shows the connection and available tools.

## Claude Desktop

Copy [`claude-desktop.json`](claude-desktop.json) into your MCP configuration and replace the jar path.

Windows configuration file:

```text
%APPDATA%\Claude\claude_desktop_config.json
```

After changing the file, quit Claude Desktop completely and start it again.

## Other clients

[`generic-mcp.json`](generic-mcp.json) uses the `mcpServers` format that Cursor, Junie, AI Assistant and Gemini CLI
read. VS Code and Codex use other formats; [`docs/use-with-other-clients.md`](../../docs/use-with-other-clients.md)
has a snippet for each.

## Token

The endpoint generates a token by default and writes it to the per-user token file; the MCP server reads
that file, so the examples above need no `FXPILOT_TOKEN` for the default setup.

Only a static token (`token=your-token` on the app) goes into the MCP environment:

```json
"env": {
  "FXPILOT_URL": "http://127.0.0.1:8765",
  "FXPILOT_TOKEN": "your-token"
}
```

The app must be started with the same token:

```bat
-javaagent:C:\path\to\fxpilot.jar=port=8765,token=your-token
```

`token=none` turns authentication off; do not use it for anything but a local test. From 1.4 the MCP server accepts
such an app only with `FXPILOT_TOKEN=none` in its environment.

## Multiple applications

Every app runs on its own port. The MCP server keeps `FXPILOT_URL` as the default and every FxPilot tool accepts an optional `port` argument.
