# Submit FxPilot to Anthropic's plugin directory

The directory is at <https://claude.ai/directory/manage>. Submitting needs a paid claude.ai plan, a GitHub account
connected to claude.ai that can push to the repository, and a public repository before the listing goes live.

Use a personal claude.ai account. Signed in with an organization account, the page lists the organization's
submissions, only organization owners can submit, and the plugin would be listed under the organization's name.

## What is submitted

| Field | Value |
|---|---|
| Repository | `dbuedenbender/fxpilot` |
| Plugin path | `plugins/fxpilot` |
| Tracked branch | `main` (or a tag once releases are stable) |
| Display name | FxPilot |
| Install id after listing | `fxpilot@fxpilot` (or `fxpilot@synced` for claude.ai installs) |
| Summary | MCP server and Java agent that let Claude inspect, click and test a running JavaFX app. |

The plugin folder contains `.claude-plugin/plugin.json`, `README.md`, `LICENSE` via the `license` field, `.mcp.json`,
`server/index.js`, `skills/fxpilot/SKILL.md` and `icon.png`. It declares a local stdio MCP server with `command` and
`args`; it deliberately does **not** use an MCPB bundle. The directory no longer accepts desktop-extension listings,
and a plugin that points at a `.mcpb` URL is blocked. The Claude Desktop MCPB is distributed separately through the
GitHub release and the official MCP Registry.

## Before submitting

1. Run `claude plugin validate --strict ./plugins/fxpilot` in Claude Code. It must print `✔ Validation passed`.
   This repository's CI cannot run the Claude Code binary, so this is the one manual check that has to happen on a
   machine with Claude Code installed.
2. Confirm `plugins/fxpilot/README.md` is at least 40 words (it is much longer), `plugin.json` has
   `description`, `author`, `version`, `homepage`, `repository`, `license` and an icon, and the skill front matter
   parses.
3. Confirm the plugin does not contain a jar, MCPB, symlink, submodule, Git LFS pointer, `.DS_Store` or other binary
   that the directory holds for review.
4. Run the MCP server launcher once from the plugin folder with `CLAUDE_PLUGIN_DATA` pointed at a temporary
   directory; it must download `fxpilot-1.2.0.jar`, verify its SHA-256 and answer MCP `initialize`, `tools/list` and
   `fx_health`.

## Submission steps

1. Open <https://claude.ai/directory/manage> and select **Submit new**.
2. Choose **Plugin bundle**.
3. On **Source**, enter `dbuedenbender/fxpilot` and plugin path `plugins/fxpilot`; leave the branch empty to follow
   `main`, or enter `main`.
4. Select **Validate**. Fix blocking findings, push, then **Re-validate**.
5. On **Listing details**, use the copy from [`listing.md`](listing.md). The short description and README are shown;
   edit them in the repository if needed and validate again.
6. On **Data handling**, answer:
   - Reads personal data: **yes, only the UI of the local app at runtime**.
   - Stores personal data: **no, except files the user explicitly asks FxPilot to record**.
   - Sends data to other services: **no** (apart from the one-time Maven Central jar download).
   - Intended for people under 18: **no**.
7. On **Compliance**, use the maintainer contact email, accept the four acknowledgements and select
   **Submit for review**.
8. Keep the default **GitHub push webhook** or choose **Scheduled check only**; set up the webhook if you want new
   commits scanned immediately.

## Findings to expect

The plugin's launcher downloads a pinned jar from Maven Central and starts Java. The directory checklist may hold
this for a reviewer under **Scripts the validator couldn't follow** or a related launcher finding. It is disclosed
in `plugins/fxpilot/README.md` and should not be a blocker. There are no hooks, no shell command substitutions, no
credentials in files, and no telemetry.

The security scan looks for undisclosed network behavior. The README says exactly what is downloaded, from where,
with which SHA-256, and that nothing else leaves the machine.

## After publishing

- The directory follows the tracked branch. Bump `version` in
  `plugins/fxpilot/.claude-plugin/plugin.json` and the marketplace entry for each release, then merge to `main`.
- Create a plugin tag with `claude plugin tag` from `plugins/fxpilot` (it creates `fxpilot--v<version>`).
- Update the MCPB URL and `server.json` for the matching FxPilot release.
- Keep the README's data-handling section current; the scan compares behavior with the README.
