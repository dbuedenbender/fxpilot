# Java and JavaFX community channels

Status as of 2026-12-07. Nothing here has been submitted or posted. Everything goes out from your own accounts. MCP
directories are tracked in [`directories.md`](directories.md).

Push `main` first. The JBang alias `fxpilot-demo@dbuedenbender/fxpilot`, `jbang-catalog.json` and the link to
`docs/use-with-other-clients.md` only exist on GitHub after the push, and every channel below links to them.

| Channel | Route | Status | Material |
|---|---|---|---|
| JFX Central library page | Pull request to `dlsc-software-consulting-gmbh/jfxcentral-data`, branch `live` | Submitted 2026-12-07: [pull request #424](https://github.com/dlsc-software-consulting-gmbh/jfxcentral-data/pull/424) | [`jfxcentral/`](jfxcentral/), entry below |
| JFX Central "Links of the Week" | Email to links@jfx-central.com | Ready | Email below |
| AwesomeJavaFX | Pull request to `mhrimaz/AwesomeJavaFX`, branch `master` | Ready | Line below |
| awesome-mcp-servers | Pull request to `punkpeye/awesome-mcp-servers` | Ready | Line in [`directories.md`](directories.md#awesome-mcp-servers-entry) |
| Java Annotated Monthly (JetBrains) | Email to JAM@jetbrains.com | Ready, **deadline 2026-12-20** for the January issue | Email below |
| foojay.io | Pull request to `foojayio/website` | Ready to review | [`article-draft.md`](article-draft.md), [`foojay/`](foojay/) |
| Show HN | news.ycombinator.com/submit | Draft; needs your own first sentence | [`posts.md`](posts.md) |
| r/JavaFX | Post with "I made this!" flair | Draft; rules not checked | [`posts.md`](posts.md) |
| r/java | Only with moderator permission | Ask the moderators first, or link the foojay article later | [`posts.md`](posts.md) |

Suggested order: JFX Central and AwesomeJavaFX first (slow review), then the JAM email before 20 December, then the
foojay article. Post Show HN and Reddit on a day when you can answer questions for a few hours.

Not worth it right now: openjfx-discuss is for OpenJFX itself and gets one thread a month; the CFPs for JavaLand 2027
and JCON Europe 2027 are closed. Baeldung Java Weekly has no submission route and mostly links foojay articles.

## JFX Central library page

Repository: <https://github.com/dlsc-software-consulting-gmbh/jfxcentral-data>. Fork it and open the pull request
against `live`, not `main`. Unit tests check the data, then the maintainer reviews it. The site is rebuilt by hand,
so a merged entry can take a while to appear.

1. Append the entry below to `libraries/libraries.json`. The file starts with a UTF-8 BOM; keep it.
2. Create `libraries/fxpilot/` and copy `readme.md`, `info.json`, `logo.png` (256x256) and `featured.png` from
   [`jfxcentral/`](jfxcentral/).
3. Pull request title: `Add FxPilot library`.

```json
{
  "id": "fxpilot",
  "name": "FxPilot",
  "summary": "Lets AI agents inspect, drive and test a running JavaFX application through MCP.",
  "tags": "testing, automation, ai, mcp, java agent",
  "description": "FxPilot starts a loopback endpoint inside a JavaFX app, either as a Java agent without code changes or through a Maven dependency. Its MCP server lets agents such as Copilot, Junie, Cursor, Codex and Claude read the scene graph, click, type, select table rows, answer dialogs, take screenshots and record sessions for replay in CI.",
  "documentation": "https://github.com/dbuedenbender/fxpilot#readme",
  "license": "APACHE2",
  "homepage": "https://github.com/dbuedenbender/fxpilot",
  "repository": "https://github.com/dbuedenbender/fxpilot",
  "issueTracker": "https://github.com/dbuedenbender/fxpilot/issues",
  "githubAccount": "dbuedenbender",
  "githubProject": "fxpilot",
  "javadocs": "https://dbuedenbender.github.io/fxpilot/",
  "createdOn": "2026-12-07",
  "modifiedOn": "2026-12-07",
  "groupId": "io.github.dbuedenbender",
  "artifactId": "fxpilot",
  "logoAvailable": "true",
  "ensemble": "false",
  "featuredImageName": "featured.png"
}
```

Optional: a `peopleIds` entry links the page to you. It needs a person entry in `people/people.json` plus
`people/<id>/photo.jpeg` and `people/<id>/readme.md`.

TestFX is listed under `tools/tools.json`, not under libraries. FxPilot has a Maven artifact, so `libraries/` fits;
if the maintainer prefers `tools/`, the same files move there.

## JFX Central "Links of the Week"

To: links@jfx-central.com

```text
Subject: Link suggestion: FxPilot, AI agents driving a running JavaFX app

Hi,
I'd like to suggest FxPilot for the libraries and tools section of Links of the Week. FxPilot is an Apache 2.0
library that lets AI agents inspect and drive a running JavaFX application through the Model Context Protocol. A Java
agent or a Maven dependency starts a loopback endpoint inside the app. The MCP server in the same jar gives clients
such as Copilot or Claude tools to read the scene graph and to click and type in the app. Recorded sessions replay in
CI without an AI.
Repository: https://github.com/dbuedenbender/fxpilot
Demo with JBang: jbang fxpilot-demo@dbuedenbender/fxpilot
Thanks,
[Name]
```

## AwesomeJavaFX

Pull request to <https://github.com/mhrimaz/AwesomeJavaFX> against `master`. Insert the line in "Libraries, Tools and
Projects" in alphabetical order (TestFX sits in the same section). Rules from `CONTRIBUTING.md`: description with a
capital letter and a full stop, no trailing whitespace, one suggestion per pull request.

```markdown
[FxPilot](https://github.com/dbuedenbender/fxpilot) - Lets AI agents inspect, drive and test a running JavaFX app through MCP, as a Java agent or Maven dependency.
```

Pull request title: `Add FxPilot`. Description:

```text
FxPilot (https://github.com/dbuedenbender/fxpilot) is an Apache-2.0 library and Java agent for JavaFX 11+. It lets
AI agents read the scene graph of a running app, click, type, select table rows and answer dialogs through the Model
Context Protocol, and replays recorded sessions in CI. It is on Maven Central (io.github.dbuedenbender:fxpilot),
documented in the README and tested in CI against two demo apps.
```

## Java Annotated Monthly

To: JAM@jetbrains.com. The December 2026 issue asks for suggestions by 20 December.

```text
Subject: Suggestion for Java Annotated Monthly: FxPilot

Hi,
here is a suggestion for the next issue. FxPilot is an open-source library and Java agent (Apache 2.0) that exposes
a running JavaFX application to AI agents through MCP. It works with Junie and AI Assistant in IntelliJ IDEA as well
as with other MCP clients. The agent reads the scene graph and clicks and types in the app. A recorded session can be
replayed in CI without an AI.
Repository: https://github.com/dbuedenbender/fxpilot
IntelliJ setup: https://github.com/dbuedenbender/fxpilot/blob/main/docs/use-with-other-clients.md
Best regards,
[Name]
```
