# Community post drafts

Status: drafts, nothing posted. Post from your own account and stay in the thread for questions; a post that gets
no answers from the author does worse than no post. Check each community's current rules before posting.

## Show HN

**Title** (80 characters max):

```text
Show HN: FxPilot, let an AI agent click through a running JavaFX app
```

**URL:** `https://github.com/dbuedenbender/fxpilot`

**First comment** (post it yourself right after submitting):

```text
I built FxPilot to automate testing and development of JavaFX applications, so that a coding agent can try its
changes in the running app itself instead of handing the clicking back to me.

FxPilot is a Java agent plus an MCP server in one jar. -javaagent:fxpilot.jar=port=8765 starts a loopback
endpoint inside the app; the MCP server gives the agent tools to read the scene graph (not screenshots), click,
type, select table rows by content, answer dialogs and take screenshots. It works with apps that have no fx:ids,
and with any MCP client (VS Code/Copilot, IntelliJ, Cursor, Codex, Claude).

A session can be recorded and replayed without an AI as a smoke test (exit code + JUnit XML); the repo's own CI
replays its demo plans headless that way.

Try it: jbang fxpilot-demo@dbuedenbender/fxpilot starts a demo app with the endpoint; the README has the MCP
config.

Limits: native file dialogs, Canvas and WebView internals are mostly out of reach. Apache 2.0. Happy to answer
questions, especially from people who test JavaFX apps today.
```

## r/JavaFX

**Title:**

```text
FxPilot: an open-source endpoint that lets AI agents drive and test a running JavaFX app
```

**Body:**

```text
I've been working on FxPilot, an Apache-2.0 library and Java agent for JavaFX 11+.

Start your app with -javaagent:fxpilot.jar=port=8765 (no code change) or add the Maven dependency and call
FxPilotServer.startIfEnabled(). An MCP server in the same jar then lets an AI agent (Copilot in VS Code, Junie in
IntelliJ, Cursor, Codex, Claude, ...) read the scene graph, click, fill forms, pick table rows by content, answer
dialogs and take screenshots.

What it is for:
- letting the agent check its own UI changes in the running app
- exploring third-party or legacy apps that have no fx:ids
- recording a session and replaying it in CI without an AI (JUnit XML report)

Safety: loopback only, token by default, read-only mode, deny list for dangerous buttons.

Demo in one command (JBang): jbang fxpilot-demo@dbuedenbender/fxpilot
Repo: https://github.com/dbuedenbender/fxpilot
30-second video: https://cdn.jsdelivr.net/gh/dbuedenbender/fxpilot@main/docs/media/fxpilot-demo.mp4

I'd like to hear what breaks on your apps: custom controls, odd skins, anything.
```

## r/java

r/java is stricter about library announcements than r/JavaFX. If a plain announcement is not allowed, link the
article instead (see [`article-draft.md`](article-draft.md)) once it is published, with a title that describes
the technique rather than the product:

```text
Letting an AI agent test a JavaFX app through its scene graph instead of screenshots
```

Message to the moderators before posting (on r/java: "Message the mods" in the sidebar):

```text
Subject: May I post about an open-source JavaFX tool?

Hi,
I wrote FxPilot (Apache 2.0): https://github.com/dbuedenbender/fxpilot. It lets AI agents drive a running JavaFX
app through MCP and replays recorded sessions in CI. Would a post about it be OK in r/java? I can also share a
technical write-up about how the agent reads the scene graph instead of a plain announcement. If neither fits the
sub I'll skip it.
Thanks
```

## Before posting on Reddit

The rules could not be checked automatically; Reddit blocks the fetch. Check by hand:

- Read the rules in the sidebar of r/JavaFX and r/java (`/about/rules`).
- r/JavaFX: pick the "I made this!" flair if it exists.
- Say in the post that you wrote the project.
- r/java: post only after the moderators have answered.
- Stay in the thread for the first hours and answer questions.
