# Article draft: foojay.io and similar Java blogs

Status: draft, not submitted. About 1,000 words.

For foojay.io (Hugo repository `github.com/foojayio/website`, guide:
<https://foojay.io/today/how-to-submit-your-next-article-on-foojay-io/>):

- Copy everything below the line to `draft/let-an-ai-agent-drive-your-javafx-app/index.md`. The folder name is the
  URL slug. The title stays in the frontmatter; foojay renders it as H1, so the article starts at `##`.
- `image`: [`foojay/draft/let-an-ai-agent-drive-your-javafx-app/featured.jpg`](foojay/draft/let-an-ai-agent-drive-your-javafx-app/featured.jpg)
  (1600x900, 89 KB), built from a frame of the demo video.
- `authors`: the profile is in [`foojay/authors/daniel-buedenbender/`](foojay/authors/daniel-buedenbender/)
  (`_index.md` and a 192x192 avatar from GitHub). Copy it to `content/authors/daniel-buedenbender/` in the same pull
  request. The GitHub link verifies you; a LinkedIn link helps.
- foojay declines marketing-only articles; product articles need Java code. The draft has the `startIfEnabled()`
  example for that.
- Leave `date` as it is; a maintainer sets it.

---

```yaml
---
title: "Let an AI agent drive your JavaFX app, without writing test code"
date: "2026-01-01"
description: "FxPilot exposes a running JavaFX application to MCP clients such as Copilot, Junie, Cursor and Claude, so an agent can click through it and check its own changes."
authors:
  - "daniel-buedenbender"
image: "featured.jpg"
categories:
  - "JavaFX"
  - "AI"
  - "Developer Tools"
related_posts: []
---
```

## Let an AI agent drive your JavaFX app, without writing test code

Many JavaFX applications are business apps: forms, tables, master-detail views and dialogs that
ask "Are you sure?". They were not written with automation in mind. Many of their controls have no `fx:id`, and
the people who test them do it by hand, release after release.

AI coding agents can already read and change the code of such an app. What they cannot do out of the box is look
at the running application, click through it and check whether the change works. FxPilot closes that gap. It is an
open-source library and Java agent (Apache 2.0) that exposes a running JavaFX app to any agent that speaks the
Model Context Protocol (MCP): GitHub Copilot in VS Code, Junie and AI Assistant in IntelliJ IDEA, Cursor, Codex,
Claude and others.

### How it works

FxPilot has two parts, and both live in the same jar.

Inside the app, an endpoint listens on `127.0.0.1`. You start it either with a VM option, which needs no code
change at all:

```text
java -javaagent:fxpilot.jar=port=8765 -jar YourApp.jar
```

or with the Maven dependency `io.github.dbuedenbender:fxpilot` and one call after `stage.show()`:

```java
import io.github.dbuedenbender.fxpilot.FxPilotServer;

@Override
public void start(Stage stage) {
    stage.setScene(new Scene(createRoot(), 900, 600));
    stage.show();
    FxPilotServer.setNotes("'Delete all' removes every customer; do not click it.");
    FxPilotServer.startIfEnabled(); // only starts with -Dfxpilot.port=8765
}

@Override
public void stop() {
    FxPilotServer.stop();
}
```

Without `-Dfxpilot.port` or the `FXPILOT_PORT` variable, `startIfEnabled()` does nothing, so the call can stay in the
production build.

On the agent's side, `java -jar fxpilot.jar` is a stdio MCP server. It offers tools such as `fx_get_view`,
`fx_click`, `fx_set_text`, `fx_table`, `fx_assert` and `fx_screenshot` and forwards them to the endpoint.

The agent does not guess from screenshots. It reads the scene graph: control types, texts, labels, tooltips,
enabled and focus state, table rows. It addresses controls by `fx:id`, CSS selector, visible text or the label
next to a text field, so it also works on apps that never got `fx:id`s. Table rows can be addressed by content
(`row=Order=4711`) instead of by index, which keeps working when the table is sorted.

### Trying it in two minutes

With [JBang](https://www.jbang.dev) installed, this starts a small demo app ("Order Desk") with the endpoint:

```text
jbang fxpilot-demo@dbuedenbender/fxpilot
```

Then register the MCP server in your agent. In VS Code, `.vscode/mcp.json`:

```json
{
  "servers": {
    "fxpilot": {
      "type": "stdio",
      "command": "jbang",
      "args": ["io.github.dbuedenbender:fxpilot:1.2.0"],
      "env": { "FXPILOT_URL": "http://127.0.0.1:8765" }
    }
  }
}
```

Snippets for IntelliJ, Cursor, Codex and Gemini CLI are in the
[setup guide](https://github.com/dbuedenbender/fxpilot/blob/main/docs/use-with-other-clients.md).

### A session

The first prompt is deliberately boring:

> Call `fx_health` and `fx_get_view`. Tell me what window is open and list the main controls.

From there you can ask for real work:

> Add the customer Acme Tools from Austria, wholesale, credit limit 20,000, save it and check that the new row is
> in the customer table.

The agent fills the customer form, picks `AT` in the country combo box, clicks "Save" and then reads the table to
verify the new row. If the app opens a modal dialog, the tool call returns `pending` with the
dialog's title, text and buttons, and the agent has to answer it before it continues. The
[demo video](https://cdn.jsdelivr.net/gh/dbuedenbender/fxpilot@main/docs/media/fxpilot-demo.mp4) shows exactly
this run.

Where this helps most is the loop after a code change. The agent edits a controller, restarts the app and clicks
through the affected screen itself, instead of telling you "please verify manually".

### Keeping it safe

Letting an agent click through an application that is connected to real systems needs limits, so FxPilot has
them built in:

- The endpoint binds to loopback only and requires a token by default. The token is generated at startup and
  written to a per-user file, where the MCP server picks it up.
- `-Dfxpilot.readonly=true` rejects every action and leaves only reading.
- `-Dfxpilot.deny=#deleteAll,.danger` blocks individual controls by selector.
- `FxPilotServer.setNotes("...")` passes operator notes to the agent, for example which buttons print or write to
  production. The agent sees them in `fx_health`.
- An optional audit log records every request without typed text or values.

### From exploration to regression test

An agent session is exploratory by nature. To keep what worked, FxPilot records it:

```text
fx_record_start(name="checkout")
... the agent works ...
fx_record_stop(file="fxpilot/checkout.json")
```

The plan replays without any AI involved:

```text
java -jar fxpilot.jar --replay fxpilot/checkout.json --report replay.xml
```

Exit code 0 means pass. `--report` writes JUnit XML for CI, `--var` fills placeholders and
`--screenshot-on-failure` saves a picture of the failing step. The repository's own CI starts the demo apps
headless with Monocle and replays its plans this way.

### How it relates to TestFX

TestFX is a test library: you write JUnit tests that drive the app from inside the test JVM. FxPilot is not a test
framework. It is a runtime endpoint for an agent, needs no test code and works on third-party apps you cannot
change. The two fit together: FxPilot for exploring and checking while you develop, TestFX for a maintained
regression suite, and recorded FxPilot plans for the smoke tests in between.

### Limits

FxPilot automates what JavaFX exposes. Native OS dialogs such as the file chooser are out of reach, `Canvas` is
pixel based, WebView content is only reachable through an optional JavaScript bridge, and charts are read-only.
The full list is in the [compatibility notes](https://github.com/dbuedenbender/fxpilot/blob/main/docs/compatibility.md).

### Links

- Source and documentation: <https://github.com/dbuedenbender/fxpilot>
- Maven Central: `io.github.dbuedenbender:fxpilot:1.2.0` (Java 11+, JavaFX 11+)
- Official MCP Registry: `io.github.dbuedenbender/fxpilot`

Feedback and issues are welcome on GitHub, especially from apps that FxPilot does not handle well yet.
