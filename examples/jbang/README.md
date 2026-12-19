# FxPilot with JBang

[JBang](https://www.jbang.dev) runs Java programs straight from Maven coordinates or source files. It resolves the
dependencies itself, adds JavaFX to the module path and installs a JDK if none is found, so trying FxPilot needs no
clone and no build.

Install JBang on Windows (PowerShell):

```powershell
iex "& { $(iwr -useb https://ps.jbang.dev) } app setup"
```

Other systems and package managers: <https://www.jbang.dev/download/>.

## Demo app

```bat
jbang fxpilot-demo@dbuedenbender/fxpilot
```

`fxpilot-demo` is an alias in [`jbang-catalog.json`](../../jbang-catalog.json) at the repository root. It runs
[`FxPilotDemo.java`](FxPilotDemo.java), which compiles the "Order Desk" demo from [`../demo-app`](../demo-app/)
against `io.github.dbuedenbender:fxpilot:1.2.0` and JavaFX 21, and starts it with `-Dfxpilot.port=8765`. JBang asks
once whether you trust the repository, because the sources are downloaded from GitHub.

From a clone, the script runs without the catalog:

```bat
jbang examples\jbang\FxPilotDemo.java
```

## MCP server

The jar on Maven Central is executable, so JBang can start the MCP server from its coordinates:

```bat
jbang io.github.dbuedenbender:fxpilot:1.2.0
```

In a client config, `jbang` is the command and the coordinates are the only argument:

```json
{
  "mcpServers": {
    "fxpilot": {
      "command": "jbang",
      "args": ["io.github.dbuedenbender:fxpilot:1.2.0"],
      "env": { "FXPILOT_URL": "http://127.0.0.1:8765" }
    }
  }
}
```

On Windows, some clients start the command without a shell and do not find `jbang`; use `jbang.cmd` or the full path
to it there. The catalog alias `fxpilot@dbuedenbender/fxpilot` starts the same server.

## Your own app

`--javaagent` takes Maven coordinates, so an app that JBang runs gets the endpoint without downloading the jar first:

```bat
jbang --javaagent=io.github.dbuedenbender:fxpilot:1.2.0=port=8765 YourApp.jar
```
