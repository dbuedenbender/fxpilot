---
name: verify
description: Verify FxPilot endpoint and Java agent changes against the running Order Desk demo app, headless.
---

# Build

`mvnw.cmd -DskipTests package` writes `target/fxpilot.jar`. If a running MCP server locks that jar, compile and
pack `target/classes` into a temp jar with the manifest of the existing jar (it needs `Premain-Class` and `Agent-Class`).
The demo classes come from `mvnw.cmd -f examples\demo-app\pom.xml package`.

# Launch headless

    java --enable-native-access=ALL-UNNAMED -Dglass.platform=Monocle -Dmonocle.platform=Headless
         -Dprism.order=sw -Dheadless.geometry=1920x1200-32
         -javaagent:<fxpilot.jar>=port=<free port>,token=t
         -cp <fxpilot.jar>;examples/demo-app/target/classes;<javafx-base, -graphics, -controls 21.0.6 win>;<openjfx-monocle 21.0.2>
         io.github.dbuedenbender.fxpilot.demo.Launcher

The JavaFX and Monocle jars are in the local Maven repository (`localRepository` in `~/.m2/settings.xml`).
Wait for `[fxpilot] listening on` on stderr, then call `GET /health` with the header `X-FxPilot-Token: t`.

# Flows worth driving

- Restart: start a second JVM on the same port, kill the first; the second must log `listening`.
- Second agent load while a port is busy: free port, busy port, other token, invalid port.

# Gotchas

- Load the agent into a running JVM with `VirtualMachine.loadAgent(jar, "port=...,token=...")`.
  `jcmd <pid> JVMTI.agent_load <jar> port=...` drops the arguments.
- Use an explicit token, otherwise the run writes a token file into the user profile.
- Do not use port 8765; a real app may be listening there.
