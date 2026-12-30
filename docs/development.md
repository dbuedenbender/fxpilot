# Development and releases

## Build and test

```bat
mvnw.cmd test          :: unit, HTTP and headless UI tests
mvnw.cmd clean verify  :: full build with coverage report and gate, no signing
mvnw.cmd -Prelease,sbom deploy  :: release build, GPG-signs, uploads to Central and writes the SBOM
java -jar fxpilot.jar --replay plan.json  :: replay a recorded plan in CI
```

`mvnw.cmd` and `./mvnw` run the Maven wrapper in this repository (Maven 3.10.3, downloaded on the first run and checked against `distributionSha256Sum` in `.mvn/wrapper/maven-wrapper.properties`; a new Maven version needs the new hash there). A local Maven installation works too, but the wrapper is what CI uses.

The code compiles against JavaFX 11, the oldest supported version. The UI tests start a real scene graph headless with Monocle on JavaFX 21, because JavaFX 11 crashes in its native font code there; running the tests with the defaults therefore needs **JDK 21**. On JDK 17 pass `-Djavafx.test.version=17.0.21 -Dmonocle.version=17.0.10`; otherwise the UI tests fail with `UnsupportedClassVersionError`. CI runs the full suite on JDK 17 with JavaFX 17, JDK 21 with JavaFX 21 and JDK 25 with JavaFX 25 (`-Djavafx.test.version=25.0.5`). `.github/endpoint-smoke.sh <javafx-version>` starts the agent in a small app with a real window; CI runs it on JDK 11, which Monocle does not support. The tests write token files below `target/test-home`, not into the user profile. Tests of the scripts need `node`, `sh` or PowerShell and are skipped without them.

The compiler runs with `-Werror` and an explicit list of `-Xlint` categories (see `pom.xml`), so a warning fails the build; fix warnings instead of suppressing them. `mvnw.cmd verify` fails if the line coverage drops below 78 % or the branch coverage below 63 % per package, or the line coverage of a class below 38 % (85 % of the lines for the `internal` package; `Codes` is covered by a unit test; JaCoCo report in `target/site/jacoco`). Extra JVM options for the tests go into `-Dsurefire.jvmArgs=...`.

The MCP server is part of the jar, so `mvnw.cmd verify` compiles and tests it.

### Releases

`mvnw.cmd -Prelease,sbom deploy` signs the artifacts, writes a CycloneDX SBOM (`target/bom.json`) and uploads everything to the Central Portal. `autoPublish` is `false`, so review the deployment in the portal and release it there. Versioning follows the [release policy](compatibility.md#release-policy).

The workflow `.github/workflows/release.yml` does the same for `v*` tags and publishes only on the tag that matches `project.version` (`v1.3.0` for `1.3.0`); a manual dispatch from a branch fails before anything is deployed. It runs the whole build workflow on the tagged commit first and never replaces the assets of a published GitHub release. It also builds the `fxpilot-<version>.mcpb` Claude Desktop extension and attaches the jar, sources, Javadoc, SBOM, MCPB and SHA-256 checksums to a draft GitHub release, signs them with cosign and attests their build provenance. The `mcp-registry` workflow publishes `server.json` to the official MCP Registry. The build workflow runs a gitleaks secret scan over the full history. The `codeql` workflow scans the Java sources (`security-extended` queries) on pushes, pull requests and weekly; fix its findings in code instead of dismissing them. `dependency-review` fails a pull request that adds a dependency with a high or critical advisory, and `scorecard` publishes the OpenSSF Scorecard results to code scanning. Required repository secrets:

| Secret | Purpose |
|---|---|
| `MAVEN_CENTRAL_USERNAME` | Central Portal token user |
| `MAVEN_CENTRAL_PASSWORD` | Central Portal token |
| `MAVEN_GPG_PRIVATE_KEY` | ASCII-armored GPG private key |
| `MAVEN_GPG_PASSPHRASE` | Key passphrase |

If the Central secrets are missing, the tag workflow succeeds and skips the Central upload. See [maven-central.md](maven-central.md) for namespace verification, GPG setup, token creation and the publish step.

```bat
git tag -a v1.3.0 -m "FxPilot 1.3.0"
git push origin v1.3.0
```

Once the deployment in the portal and the GitHub release are published, point the launchers, the plugin, `server.json` and the version numbers in the docs and examples at it. The script also pins the SHA-256 values, and `LauncherScriptsTest` checks that all files agree:

```bat
scripts\pin-release.ps1 -Version 1.3.0
```

```sh
scripts/pin-release.sh 1.3.0
```

