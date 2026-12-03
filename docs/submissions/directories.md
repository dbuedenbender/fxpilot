# MCP directory submissions

The official MCP Registry listing is already published:

- Name: `io.github.dbuedenbender/fxpilot`
- Query: <https://registry.modelcontextprotocol.io/v0.1/servers?search=io.github.dbuedenbender/fxpilot>
- Source metadata: `server.json` in this repository
- Package: `fxpilot-1.2.0.mcpb` from the GitHub release

Use [`listing.md`](listing.md) for the description, tags, links and data-handling text. Do not paste a token or any
private path into a public form.

## Where to submit

| Directory | Entry point | Notes |
|---|---|---|
| Anthropic plugin directory | <https://claude.ai/directory/manage> | Plugin bundle from `plugins/fxpilot`; see [`anthropic.md`](anthropic.md). Needs a paid claude.ai plan. |
| Smithery | <https://smithery.ai/> → add server | A `smithery.yaml` is in the repository root; it starts `plugins/fxpilot/server/index.js`. Local server. |
| mcp.so | <https://mcp.so/submit> | Community directory; the submit page may offer a paid premium placement. |
| Glama | <https://glama.ai/mcp/servers> | Glama indexes public MCP repositories; use the add/submit action on the MCP page. |
| PulseMCP | <https://www.pulsemcp.com/submit> | May be closed to direct submissions; it ingests the official MCP Registry, where FxPilot is listed. |
| MCP Market | <https://mcpmarket.com/submit> | Submit the GitHub repository and icon. |
| awesome-mcp-servers | <https://github.com/punkpeye/awesome-mcp-servers> | Pull request with the one-line entry below. |
| Claude Code marketplace | `dbuedenbender/fxpilot` | Already published: `claude plugin marketplace add dbuedenbender/fxpilot`. |

## Ready-to-paste fields

**Name**

```text
FxPilot
```

**Short description**

```text
MCP server and Java agent that let Claude inspect, click and test a running JavaFX app.
```

**Long description**

```text
FxPilot lets Claude inspect and drive a running JavaFX desktop application through MCP. A small
Java agent or Maven dependency starts a loopback HTTP endpoint inside the app; the MCP server
exposes fx_* tools for the scene graph, clicks, text entry, selection, tables, dialogs,
screenshots and replayable regression plans. It is built for real business applications that
were not written for automation, including apps without fx:id values.

Unlike screenshot-only agents, FxPilot reads the scene graph and control state. Unlike a test
framework, it adds no test code: start the app with the agent, ask Claude to call fx_health and
fx_get_view, and work from there.
```

**Install**

```text
Claude Code:
claude plugin marketplace add dbuedenbender/fxpilot
claude plugin install fxpilot@fxpilot

Claude Desktop:
Install fxpilot-1.2.0.mcpb from https://github.com/dbuedenbender/fxpilot/releases/latest

Manual:
java -jar fxpilot.jar with FXPILOT_URL=http://127.0.0.1:8765
```

**Requirements**

```text
Java 11+, JavaFX 11+, and a JavaFX app started with the FxPilot endpoint
(-javaagent:fxpilot.jar=port=8765 or the Maven dependency with FxPilotServer.startIfEnabled()
and -Dfxpilot.port=8765).
```

**Tags**

```text
javafx java mcp claude claude-code claude-desktop ui-testing automation desktop
```

**Links**

```text
GitHub: https://github.com/dbuedenbender/fxpilot
Setup: https://github.com/dbuedenbender/fxpilot/blob/main/docs/use-with-claude.md
Releases: https://github.com/dbuedenbender/fxpilot/releases
Registry: https://registry.modelcontextprotocol.io/v0.1/servers?search=io.github.dbuedenbender/fxpilot
Landing: https://dbuedenbender.github.io/fxpilot/claude/
```

**Icon**

```text
https://cdn.jsdelivr.net/gh/dbuedenbender/fxpilot@main/docs/media/fxpilot-icon.png
```

**Screenshot / demo**

```text
https://cdn.jsdelivr.net/gh/dbuedenbender/fxpilot@main/docs/media/fxpilot-demo-preview.webp
https://cdn.jsdelivr.net/gh/dbuedenbender/fxpilot@main/docs/media/fxpilot-demo.mp4
```

## awesome-mcp-servers entry

Add under the developer-tools or testing category:

```markdown
- [FxPilot](https://github.com/dbuedenbender/fxpilot) - Drive and test a running JavaFX desktop app with Claude through a local MCP server and a Java agent.
```

## Before submitting anywhere

- The repository is public.
- `fxpilot-1.2.0.mcpb` is attached to the release and its SHA-256 matches `server.json`.
- The Claude Code plugin install command works from a clean machine:
  `claude plugin marketplace add dbuedenbender/fxpilot` then `claude plugin install fxpilot@fxpilot`.
- A JavaFX app with the endpoint answers `fx_health`; without it the tool returns the setup hint.
- The README and plugin README describe the one-time Maven Central download, the Java requirement and the absence of
  telemetry.
