# Contributing to FxPilot

Thanks for helping improve FxPilot.

## Development setup

Requirements:

- JDK 21 to run the tests (the library itself targets JDK 11)
- JDK 17 is enough to build/package the library
- Maven 3.8 or newer, or the wrapper in this repository (`mvnw.cmd` on Windows, `./mvnw` elsewhere), which pins the Maven version that CI uses
- JavaFX 11 or newer for running examples

The UI tests run headless with Monocle on JavaFX 21. Monocle 21 is compiled for Java 21, so `mvnw.cmd verify` on JDK 17 fails with `UnsupportedClassVersionError`. Point `JAVA_HOME` at a JDK 21, or use `mvnw.cmd -DskipTests clean package` on JDK 17. CI does both: `package` on JDK 17 and `verify` on JDK 21. A separate Windows job runs the same `clean verify` on `windows-latest`.

On Debian/Ubuntu the headless tests also need Pango's FreeType backend, which Monocle links against:

```bash
sudo apt-get install -y libpangoft2-1.0-0
```

Without it the tests fail with a JavaFX `NoClassDefFoundError` in its font code (for example `GlyphLayout`), which does not mention the missing native library. The CI image already has it.

The compiler runs with `-Werror` and an explicit list of `-Xlint` categories (`pom.xml`); warnings fail the build. `verify` also enforces limits for line and branch coverage per package and per class; [docs/development.md](docs/development.md#build-and-test) names them.

`project.build.outputTimestamp` in `pom.xml` fixes the archive entry timestamps, so two builds of the same commit with the same JDK produce the same `target/fxpilot.jar`. Compare only builds made with the same JDK; different JDKs write different bytecode and manifest values.

Build and test:

```bat
mvnw.cmd clean verify
```

Build the example app:

```bat
mvnw.cmd -f examples\demo-app\pom.xml package
```

## Project structure

```text
src/main/java/io/github/dbuedenbender/fxpilot/       endpoint and agent
    FxPilotServer, FxThread, DenyList, Policy           HTTP, FX thread, deny list, dangerous switch
    Selectors, NodeInfo, Actions, Screenshots           lookup, snapshots, core actions
    Operations + *Ops                                   registry and handlers of the /exec operations
src/main/java/io/github/dbuedenbender/fxpilot/internal/  JSON and token-file location, shared by both (not exported)
src/main/java/io/github/dbuedenbender/fxpilot/mcp/   MCP server
    ToolCatalog, ToolHandlers, Recorder, EndpointClient tool registry, handlers, record/replay, HTTP
src/test/java/                                       unit, HTTP, headless UI and MCP tests (TestUi is the fixture)
examples/                                            demo app, MCP configs and replay plans
docs/                                                setup, configuration, tool, security, troubleshooting and release documentation
```

## Pull requests

- Keep changes focused and explain the user-visible behavior.
- Keep the API small: only `FxPilotServer`, `FxPilotAgent` and `FxPilotMcpServer` are public API. Code that both packages need goes into `internal` (public classes, not exported by `module-info.java`).
- Add or update tests for behavior changes. A new endpoint operation goes into `Operations` with its kind; a new MCP tool into `ToolCatalog` with profile, kind and recording flag.
- Run `mvnw.cmd clean verify` before opening a PR.
- Update `README.md`, `CHANGELOG.md` or examples when the change affects users.
- Do not commit `target/`, `.idea/`, private keys, tokens or replay plans containing sensitive data.

## Security-sensitive changes

FxPilot can control JavaFX applications. Changes to authentication, selector matching, file writes, reflection, WebView execution or window actions should include a short security note in the pull request.

Report vulnerabilities privately as described in [`SECURITY.md`](SECURITY.md), not in a public issue.

## Releases

Build, test and release details are in [`docs/development.md`](docs/development.md).

Versioning follows the [release policy](docs/compatibility.md#release-policy): within a major version the
public API, tool names, existing arguments and plans stay compatible, while an unsafe security default may change in
a minor release if the old behaviour stays available as an explicit setting. The release process is documented in
[`docs/maven-central.md`](docs/maven-central.md).
