# Launcher and installer scripts

Java cannot execute a jar directly from an HTTP URL. `-jar` and `-javaagent` require a local file. These scripts download the published jar from Maven Central into a local cache and then start the MCP server.

## One-command setup for Claude

Windows, Claude Desktop:

```bat
scripts\install-claude-desktop.cmd
```

Windows, Claude Code:

```bat
scripts\install-claude-code.cmd
```

Linux and macOS, from a checkout of this repository:

```sh
sh scripts/install-claude-desktop.sh
sh scripts/install-claude-code.sh
```

The installers download `fxpilot-1.3.0.jar` into `%LOCALAPPDATA%\FxPilot` (Linux and macOS: `${XDG_CACHE_HOME:-$HOME/.cache}/fxpilot`) and register the MCP server with the default endpoint `http://127.0.0.1:8765`.

Optional arguments:

```bat
scripts\install-claude-desktop.cmd -Version 1.3.0 -Url http://127.0.0.1:8766 -Token your-token
scripts\install-claude-code.cmd -Jar C:\build\fxpilot.jar -Java "C:\Program Files\Eclipse Adoptium\jdk-17\bin\java.exe"
```

```sh
sh scripts/install-claude-desktop.sh --version 1.3.0 --url http://127.0.0.1:8766 --token your-token
sh scripts/install-claude-code.sh --jar ~/build/fxpilot.jar --java /opt/jdk-17/bin/java
```

`-Jar` (`--jar`) registers a local jar (e.g. your own build) instead of downloading one. `-Java` (`--java`) picks the Java that runs the MCP server; the installers check that it is Java 11 or newer, because machines that run an older application often have an old `java` on `PATH`.

The Claude Desktop installer copies an existing `claude_desktop_config.json` to a new `claude_desktop_config.json.<timestamp>.bak` and merges the `fxpilot` entry without removing other MCP servers. It stops without a change if the file is not valid JSON.

### Linux and macOS

- `install-claude-code.sh` and `install-claude-desktop.sh` need `install-common.sh` and `fxpilot-mcp.sh` in the same folder. Without `--jar` they register `fxpilot-mcp.sh` by its full path, so every start of the MCP server verifies the jar. Keep the checkout where it is, or run the installer again after moving it.
- `install-claude-desktop.sh` edits the config with `python3` or `node`. If neither works, it leaves the file alone, prints the entry to add and exits with 1.
- The default config paths are the ones in the [MCP documentation](https://modelcontextprotocol.io/docs/develop/connect-local-servers): `~/Library/Application Support/Claude/claude_desktop_config.json` on macOS and `~/.config/Claude/claude_desktop_config.json` on Linux. Pass `--config-path <file>` for another one.
- `--help` lists all options.

## Remote application host over SSH

To drive an application on another machine, run the MCP server there and carry its stdio over SSH:

```bat
scripts\install-claude-code-ssh.cmd -SshHost appuser@apphost
scripts\install-claude-desktop-ssh.cmd -SshHost appuser@apphost -RemoteWrapper "C:\FxPilot\scripts\fxpilot-mcp-ssh.cmd"
```

| Script | Runs on | Purpose |
|---|---|---|
| `fxpilot-mcp-ssh.sh` / `.cmd` | application host | starts the MCP server with a working directory and the safe defaults `FXPILOT_EXEC=false`, `FXPILOT_DANGEROUS=false` |
| `install-claude-code-ssh.ps1` / `.cmd` | client | registers `ssh ... fxpilot-mcp-ssh` with Claude Code |
| `install-claude-desktop-ssh.ps1` / `.cmd` | client | adds the same entry to `claude_desktop_config.json` |
| `ssh-smoke.sh` | client | sends an MCP ping over SSH and checks the reply |

See [docs/remote-access.md](../docs/remote-access.md) for SSH keys, forced commands, tokens and file paths.

## Launcher only

If you prefer to manage the MCP configuration yourself:

### Windows

```bat
scripts\fxpilot-mcp.cmd
```

The jar is cached under:

```text
%LOCALAPPDATA%\FxPilot\fxpilot-1.3.0.jar
```

### Linux and macOS

```sh
chmod +x scripts/fxpilot-mcp.sh
./scripts/fxpilot-mcp.sh
```

The jar is cached under `${XDG_CACHE_HOME:-$HOME/.cache}/fxpilot/`.

Both launchers start the server with `java` from `PATH`; set `FXPILOT_JAVA` to the full path of a Java 11+
executable when that one is older.

### MCP configuration

Point the MCP client at the launcher instead of the jar:

```json
{
  "mcpServers": {
    "fxpilot": {
      "command": "cmd",
      "args": ["/c", "C:\\path\\to\\fxpilot-mcp.cmd"],
      "env": {
        "FXPILOT_URL": "http://127.0.0.1:8765"
      }
    }
  }
}
```

On Linux/macOS use the absolute path to `fxpilot-mcp.sh` as `command`.

### Version pinning

Both scripts use `1.3.0` by default. Set `FXPILOT_VERSION` to use another published version:

```bat
set FXPILOT_VERSION=1.0.1
scripts\fxpilot-mcp.cmd
```

### Checksums

Every download is checked before it goes into the cache; a failed or interrupted download leaves nothing behind.

- The default version is checked against a SHA-256 stored in the scripts, so a jar changed on the server or on the way is rejected.
- Another version is checked against `FXPILOT_SHA256` (installers: `-Sha256`, `--sha256`) if set, otherwise against the `.sha256` file Maven Central publishes next to the jar. That file comes from the same server, so it only catches broken downloads; set `FXPILOT_SHA256` where that matters.

```bat
set FXPILOT_VERSION=1.0.0
set FXPILOT_SHA256=<sha256 of fxpilot-1.0.0.jar>
scripts\fxpilot-mcp.cmd
```

Every start checks the cached jar again and downloads it anew if it does not match. For a version without a stored or given hash, the checksum file stays in the cache next to the jar; without it the first start needs network access. The Windows launcher downloads with PowerShell, not `curl.exe`, whose schannel backend fails on networks where the certificate revocation server is unreachable.

Maintainers pin a new release with `scripts\pin-release.ps1 -Version <version>` or `scripts/pin-release.sh <version>`. It writes the version, the SHA-256 of the jar (from Maven Central) and that of the Claude Desktop bundle (from the GitHub release) into the launchers, the plugin, `server.json` and the files listed in `pinned-files.txt`; run it after the deployment and the GitHub release are published, see [docs/maven-central.md](../docs/maven-central.md).

### Agent mode

`-javaagent` cannot load a remote jar. For library/agent mode, use the Maven dependency or keep the jar locally:

```bat
java -javaagent:C:\path\to\fxpilot.jar=port=8765 -jar YourApp.jar
```

The MCP launcher handles only the MCP server side. The JavaFX application still runs locally and exposes its HTTP endpoint on `127.0.0.1`.
