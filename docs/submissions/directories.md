# MCP directory submissions

The official MCP Registry listing is already published:

- Name: `io.github.dbuedenbender/fxpilot`
- Query: <https://registry.modelcontextprotocol.io/v0.1/servers?search=io.github.dbuedenbender/fxpilot>
- Source metadata: `server.json` in this repository
- Package: `fxpilot-1.2.0.mcpb` from the GitHub release

Use [`listing.md`](listing.md) for the description, tags, links and data-handling text. Do not paste a token or any
private path into a public form.

## Where to submit

Status as of 2026-12-04.

| Directory | Entry point | Status | Notes |
|---|---|---|---|
| Claude Code marketplace | `dbuedenbender/fxpilot` | Live | `claude plugin marketplace add dbuedenbender/fxpilot`. |
| Glama | <https://glama.ai/mcp/servers/dbuedenbender/fxpilot> | Live, release 1.2.0 | Built from source by Glama; see [Glama build](#glama-build) below. Auto-release is on. |
| mcp.so | <https://github.com/chatmcp/mcpso/issues/1> | Submitted, pending review | Free route: a comment on that issue. The form at <https://mcp.so/submit> pushes a paid listing ($39). |
| Anthropic plugin directory | <https://claude.ai/directory/manage> | Open | Plugin bundle from `plugins/fxpilot`; see [`anthropic.md`](anthropic.md). Needs a paid personal claude.ai plan: an organization account submits on behalf of the organization and only its owners may submit. |
| awesome-mcp-servers | <https://github.com/punkpeye/awesome-mcp-servers> | Open | Pull request with the one-line entry below. |
| PulseMCP | <https://www.pulsemcp.com/submit> | Not submitted | Closed to direct submissions; it ingests the official MCP Registry, where FxPilot is listed. |
| MCP Market | <https://mcpmarket.com/submit> | Not submitted | The form only offers a paid listing ($29). |
| Smithery | – | Not applicable | Smithery shut down accounts, CLI and publishing on 2026-10-31; smithery.ai is now a curated directory run by Arcade. |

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

The list's check workflow requires `owner/repo` as link text, the Glama score badge and emojis from its legend. The
Glama backlink is the badge in `README.md`; mention it in the pull request description. Add under "🖥️ OS Automation"
(closest match) or "💻 Developer Tools":

```markdown
- [dbuedenbender/fxpilot](https://github.com/dbuedenbender/fxpilot) [![dbuedenbender/fxpilot MCP server](https://glama.ai/mcp/servers/dbuedenbender/fxpilot/badges/score.svg)](https://glama.ai/mcp/servers/dbuedenbender/fxpilot) ☕ 🏠 🍎 🪟 🐧 - Inspect, drive and test a running JavaFX desktop app through a Java agent: scene graph, clicks, text entry, tables, dialogs, screenshots and replayable plans.
```

Java and JavaFX community channels are in [`community.md`](community.md).

## Glama build

Glama generates the Dockerfile from fields under **Admin → Dockerfile** on the server page; nothing in this
repository configures it. Glama clones the repository, runs the build steps and starts the server through
`mcp-proxy` to list its tools. The jar is built from source, so new GitHub releases need no change here.

| Field | Value |
|---|---|
| Base image | `debian:trixie-slim` |
| Build steps | see below |
| CMD arguments | `["java", "-jar", "/opt/fxpilot/fxpilot.jar"]` |
| Placeholder parameters | empty; the server starts without credentials or a running app |

```json
["apt-get update && apt-get install -y --no-install-recommends openjdk-21-jdk-headless && rm -rf /var/lib/apt/lists/*",
 "./mvnw -B -ntp -DskipTests -Dmaven.javadoc.skip=true -Dmaven.source.skip=true -Djacoco.skip=true package && mkdir -p /opt/fxpilot && cp target/fxpilot.jar /opt/fxpilot/fxpilot.jar && rm -rf /root/.m2/repository target"]
```

The build relies on `<finalName>fxpilot</finalName>` in `pom.xml` and on `mvnw` keeping LF line endings. If either
changes, update the build steps.

## Before submitting anywhere

- The repository is public.
- `fxpilot-1.2.0.mcpb` is attached to the release and its SHA-256 matches `server.json`.
- The Claude Code plugin install command works from a clean machine:
  `claude plugin marketplace add dbuedenbender/fxpilot` then `claude plugin install fxpilot@fxpilot`.
- A JavaFX app with the endpoint answers `fx_health`; without it the tool returns the setup hint.
- The README and plugin README describe the one-time Maven Central download, the Java requirement and the absence of
  telemetry.
