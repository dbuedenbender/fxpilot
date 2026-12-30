# Remote access over SSH

FxPilot's endpoint stays on `127.0.0.1`. To drive an application on another machine, run the MCP server on
that machine and carry its stdio protocol over SSH:

```text
MCP client (Claude Code, Claude Desktop, IDE ...)
   |  ssh, stdio
   v
fxpilot.jar (MCP server)   on the application host, Java 11+
   |  HTTP on 127.0.0.1 + token
   v
fxpilot.jar (endpoint)     inside the JavaFX application
```

SSH provides encryption, server authentication and user authentication. The endpoint is not exposed on the
network and needs no HTTPS. This is not a new MCP transport: MCP stdio remains the transport, and SSH is the
pipe that carries it.

Do not solve remote access by binding the endpoint to `0.0.0.0` or by publishing its port. The endpoint was
designed for loopback and its Host/Origin checks assume that.

## Requirements

- OpenSSH client on the machine that runs the MCP client.
- Java 11 or newer on the application host. Point the wrapper at a specific JDK with `FXPILOT_JAVA` when `java`
  on `PATH` is older.
- `fxpilot.jar` and the wrapper scripts on the application host, for example in `/opt/fxpilot` or
  `C:\FxPilot`. Without a local jar the wrapper downloads the pinned release from Maven Central.

## Run the MCP server on the application host

The wrappers set a working directory and safe defaults and then start the existing stdio server:

| Script | Platform |
|---|---|
| `scripts/fxpilot-mcp-ssh.sh` | Linux, macOS, Git Bash, WSL |
| `scripts/fxpilot-mcp-ssh.cmd` | Windows |

They use these variables:

| Variable | Default | Meaning |
|---|---|---|
| `FXPILOT_JAVA` | `java` | Java 11+ executable. |
| `FXPILOT_JAR` | `fxpilot.jar` next to the wrapper or one level up | The MCP server jar. If none is found, the wrapper falls back to `fxpilot-mcp.sh`/`.cmd`, which downloads the pinned release. |
| `FXPILOT_WORKDIR` | `~/.fxpilot` | Working directory for plans, baselines and reports; relative tool paths resolve here. |
| `FXPILOT_URL` | `http://127.0.0.1:8765` | Endpoint of the application on the application host. |
| `FXPILOT_TOOLS` | `standard` | Tool profile (`core`, `standard` or `all`). |
| `FXPILOT_EXEC` | `false` | The remote wrapper hides the raw `fx_exec` tool unless this is set to `true`. |
| `FXPILOT_DANGEROUS` | `false` | The remote wrapper hides JavaScript, reflective setters and window closing, and confines file tools to the working directory, unless this is set to `true`. |
| `FXPILOT_TOKEN` | unset | Static token when the application uses `fxpilot.token=<secret>` instead of the generated default. |
| `FXPILOT_TOKEN_DIR` | per-user default | Directory of the token file when the application uses a custom `fxpilot.tokenDir`. |

A minimal wrapper invocation looks like this:

```sh
ssh -T appuser@apphost /opt/fxpilot/scripts/fxpilot-mcp-ssh.sh
```

Set `FXPILOT_JAVA` and `FXPILOT_JAR` in a small site wrapper or in the remote environment:

```sh
export FXPILOT_JAVA=/opt/jdk-17/bin/java
export FXPILOT_JAR=/opt/fxpilot/fxpilot.jar
exec /opt/fxpilot/scripts/fxpilot-mcp-ssh.sh
```

Keep the wrapper silent. Any line a shell profile, MOTD or wrapper writes to stdout corrupts the JSON-RPC
stream. Send diagnostics to stderr only.

## SSH configuration

Use key authentication and verify the host key. A prompt on the terminal is fine during setup, but the MCP
client starts `ssh` as a child process without a terminal: an unknown host key or a password prompt makes the
server hang.

`~/.ssh/config`:

```sshconfig
Host fxpilot-app
    HostName apphost.example.com
    User fxpilot
    IdentityFile ~/.ssh/fxpilot_ed25519
    IdentitiesOnly yes
    BatchMode yes
    RequestTTY no
    ServerAliveInterval 30
    ServerAliveCountMax 3
    StrictHostKeyChecking yes
```

- `RequestTTY no` is the same as `-T`; no PTY means no echo and no line-ending translation.
- `BatchMode yes` prevents password and passphrase prompts from reaching the protocol stream.
- `ServerAliveInterval` keeps long `fx_wait_for` calls and replays alive through NAT and firewalls.
- Add the host key to `known_hosts` after checking its fingerprint out of band, for example with
  `ssh-keyscan -t ed25519 apphost.example.com`.

### Restrict the key to the MCP server

If the key is only meant to start FxPilot, use a forced command in `~/.ssh/authorized_keys`:

```text
command="/opt/fxpilot/scripts/fxpilot-mcp-ssh.sh",no-agent-forwarding,no-port-forwarding,no-pty,no-X11-forwarding ssh-ed25519 AAAA... fxpilot-mcp
```

The key can then start nothing but the MCP server. Use a separate key when you also need `scp` or an
interactive shell.

## MCP client configuration

### Claude Code

```bat
scripts\install-claude-code-ssh.cmd -SshHost fxpilot-app
```

or, without the installer:

```sh
claude mcp add --scope user fxpilot -- \
  ssh -T -o BatchMode=yes fxpilot-app /opt/fxpilot/scripts/fxpilot-mcp-ssh.sh
```

With a forced command the remote command can be omitted:

```sh
claude mcp add --scope user fxpilot -- ssh -T fxpilot-app
```

### Claude Desktop

```bat
scripts\install-claude-desktop-ssh.cmd -SshHost fxpilot-app
```

The installer writes an entry like this to `claude_desktop_config.json`:

```json
{
  "mcpServers": {
    "fxpilot": {
      "command": "ssh",
      "args": [
        "-T",
        "-o", "BatchMode=yes",
        "fxpilot-app",
        "/opt/fxpilot/scripts/fxpilot-mcp-ssh.sh"
      ]
    }
  }
}
```

On Windows the SSH executable is often `C:\Windows\System32\OpenSSH\ssh.exe`; pass it with `-Ssh`. For a
Windows application host, use the `.cmd` wrapper as the remote command:

```bat
scripts\install-claude-code-ssh.cmd -SshHost appuser@apphost -RemoteWrapper "C:\FxPilot\scripts\fxpilot-mcp-ssh.cmd"
scripts\install-claude-desktop-ssh.cmd -SshHost appuser@apphost -RemoteWrapper "C:\FxPilot\scripts\fxpilot-mcp-ssh.cmd"
```

Use a different `-Name` per host to drive several machines from one client.

## Token

The endpoint token remains part of authentication; SSH does not replace it.

- **Application and MCP server run as the same OS user:** leave `fxpilot.token` unset (the default is
  `auto`). The MCP server reads the per-user token file and picks up a new token when the application restarts.
- **Different OS users:** use a static token on both sides, or a shared `fxpilot.tokenDir` with
  `FXPILOT_TOKEN_DIR`. The token file is created readable by the current user only (POSIX permissions or a
  Windows ACL), so group access needs an explicit ACL change; a static token is usually simpler.
- **No token:** `token=none` turns authentication off; the endpoint then accepts POSTs with only the
  `X-FxPilot-Client` header and warns about it on stderr. From 1.4 the MCP server connects
  to such an endpoint only with `FXPILOT_TOKEN=none`. Do not use that mode for remote access.

Keep the token out of the SSH command line: process lists, shell history and logs may record it. Put it in the
remote wrapper, a file with owner-only permissions, or the remote user's service environment. `FXPILOT_TOKEN`
in the MCP process environment is used when `FXPILOT_URL` names the same endpoint.

## Files and paths

When the MCP server runs on the application host, these are written and read **there**:

- recorded plans (`fx_record_stop file=...`)
- replayed plans and JUnit reports
- screenshot baselines and diff images
- failure screenshots

The default working directory is `~/.fxpilot`; with the wrapper's `FXPILOT_DANGEROUS=false`, file operations
are confined to that directory. Create it writable for the SSH user. Use `scp`/`rsync` or a shared mount to
move plans between machines.

If the files must stay on the client, use the port-forwarding variant below.

## Alternative: local MCP server with port forwarding

Run the MCP server locally and forward the loopback endpoint through SSH:

```sh
ssh -N -L 127.0.0.1:8765:127.0.0.1:8765 appuser@apphost
```

Then the local MCP server uses:

```text
FXPILOT_URL=http://127.0.0.1:8765
FXPILOT_TOKEN=<static token>
```

The endpoint still sees `Host: 127.0.0.1:8765` and accepts the request. The local MCP server cannot read the
remote `token=auto` file, so this variant needs a static token or a copied token file. Its advantage is that
plans, baselines and reports stay on the client machine.

Do not forward the port to `0.0.0.0`; binding the local side to `127.0.0.1` is enough.

## Security checklist

- Keep the endpoint on loopback. Never publish its port or bind it to a network interface.
- Use SSH key authentication and verify the host key before the first MCP start.
- Run `ssh` with `-T`/`RequestTTY no` and `BatchMode yes`.
- Do not merge stderr into stdout (`2>&1`); stdout belongs to JSON-RPC.
- Restrict the key with a forced command and `no-agent-forwarding,no-port-forwarding,no-pty`.
- Run the MCP server and the application as the same least-privileged user, or use a static token.
- Keep the wrapper's defaults `FXPILOT_EXEC=false` and `FXPILOT_DANGEROUS=false` unless the workflow needs them.
- Set `fxpilot.auditFile` on the application host when you need a record of remote write actions; the log
  stays on that host and holds metadata only, never typed text.
- Treat SSH access as equivalent to sitting at the application's keyboard. Restrict who can use the key.

## Smoke test

The repository includes a small check for the stdio path. It does not need the application to be running; a
successful ping only proves that SSH and the MCP server work:

```sh
scripts/ssh-smoke.sh appuser@apphost /opt/fxpilot/scripts/fxpilot-mcp-ssh.sh
```

Expected:

```text
[fxpilot] MCP stdio ping OK via appuser@apphost
```

After the ping, call `fx_health` from the agent to test the endpoint and the token.

## Troubleshooting

### The client reports a JSON parse error or closes immediately

Something wrote to stdout. Check the remote shell profile, MOTD, wrapper and SSH invocation. Use `ssh -T`, keep
all diagnostics on stderr, and never use `2>&1`.

### `UnsupportedClassVersionError`

`FXPILOT_JAVA` (or `java` on `PATH`) is older than Java 11. Use an absolute path to a Java 11+ executable.

### `ENDPOINT_UNVERIFIED` (up to 1.3: `401 UNAUTHORIZED`)

The endpoint cannot prove the token the MCP server knows, usually because the MCP server cannot read the
application's token file. Run both as the same user, set `FXPILOT_TOKEN_DIR`
to the application's token directory, or configure the same static token on both sides. For an application that embeds FxPilot 1.3 or older, update it or
set `FXPILOT_ALLOW_UNVERIFIED=true`.

### `403 HOST_REJECTED`

The request reached the endpoint with a non-loopback `Host` header. With SSH stdio this should not happen; with
a reverse proxy, rewrite `Host` to `127.0.0.1:<port>` or keep the endpoint behind an SSH tunnel. The proxy or
tunnel must listen on the same port as the endpoint: the identity check covers the port, so another one ends with
`ENDPOINT_UNVERIFIED`.

### The first connection hangs

An unknown host key or a password/passphrase prompt is waiting. Add the host key to `known_hosts`, use
`BatchMode yes`, and load the key into `ssh-agent` if it is encrypted.

### Long waits or replays fail

Raise the MCP client's tool timeout and set `ServerAliveInterval` in the SSH configuration. `fx_wait_for`
allows up to 120 seconds; a replay can take longer.

## Limits

- The MCP server is stdio-only. There is no MCP HTTP/SSE transport and no OAuth support.
- The endpoint has no HTTPS server and no remote bind. That is intentional.
- SSH carries the protocol but does not add per-token scopes, per-client audit or rate limits. Use OS users,
  SSH restrictions, the deny list and read-only mode for the same protections as local operation.
