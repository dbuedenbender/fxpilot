/*
 * Copyright 2026 FxPilot contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.dbuedenbender.fxpilot;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The launchers, the plugin, server.json, the docs and the examples name the pinned release and its SHA-256 values;
 * scripts/pin-release must update all of them.
 */
class LauncherScriptsTest {

    private static String value(String script, String regex) throws Exception {
        String text = Files.readString(Path.of("scripts", script), StandardCharsets.UTF_8);
        Matcher m = Pattern.compile(regex, Pattern.MULTILINE).matcher(text);
        assertTrue(m.find(), script + " has no match for " + regex);
        return m.group(1);
    }

    @Test
    void launchersPinTheSameVersionAndChecksum() throws Exception {
        String version = value("fxpilot-mcp.sh", "^DEFAULT_VERSION=\"([^\"]+)\"");
        String sha256 = value("fxpilot-mcp.sh", "^DEFAULT_SHA256=\"([0-9a-f]{64})\"");
        assertEquals(version, value("fxpilot-mcp.cmd", "^set \"DEFAULT_VERSION=([^\"]+)\""));
        assertEquals(sha256, value("fxpilot-mcp.cmd", "^set \"DEFAULT_SHA256=([0-9a-f]{64})\""));
        assertEquals(version, value("fxpilot-jar.ps1", "^\\$FxPilotDefaultVersion = \"([^\"]+)\""));
        assertEquals(sha256, value("fxpilot-jar.ps1", "^\\$FxPilotDefaultSha256 = \"([0-9a-f]{64})\""));
    }

    @Test
    void pluginLauncherPinsTheSameVersionAndChecksum() throws Exception {
        Path file = Path.of("plugins", "fxpilot", "server", "index.js");
        String text = Files.readString(file, StandardCharsets.UTF_8);
        Matcher version = Pattern.compile("^const VERSION = \"([^\"]+)\"", Pattern.MULTILINE).matcher(text);
        Matcher sha256 = Pattern.compile("^const SHA256 = \"([0-9a-f]{64})\"", Pattern.MULTILINE).matcher(text);
        assertTrue(version.find(), "plugin launcher has no VERSION");
        assertTrue(sha256.find(), "plugin launcher has no SHA256");
        assertEquals(value("fxpilot-mcp.sh", "^DEFAULT_VERSION=\"([^\"]+)\""), version.group(1));
        assertEquals(value("fxpilot-mcp.sh", "^DEFAULT_SHA256=\"([0-9a-f]{64})\""), sha256.group(1));
    }

    /** pin-release does not update these; they take the version and its SHA-256 from fxpilot-mcp.sh. */
    @Test
    void shellInstallersPinNothingThemselves() throws Exception {
        for (String script : List.of("install-common.sh", "install-claude-code.sh", "install-claude-desktop.sh")) {
            String text = Files.readString(Path.of("scripts", script), StandardCharsets.UTF_8);
            assertFalse(text.contains(value("fxpilot-mcp.sh", "^DEFAULT_VERSION=\"([^\"]+)\"")), script);
            assertFalse(Pattern.compile("[0-9a-f]{64}").matcher(text).find(), script);
        }
    }

    @Test
    void readmeNamesThePinnedLauncherVersion() throws Exception {
        String version = value("fxpilot-mcp.sh", "^DEFAULT_VERSION=\"([^\"]+)\"");
        String readme = Files.readString(Path.of("scripts", "README.md"), StandardCharsets.UTF_8);
        assertTrue(readme.contains("fxpilot-" + version + ".jar"), "scripts/README.md names another default jar version");
        assertTrue(readme.contains("Both scripts use `" + version + "` by default"),
                "scripts/README.md names another default launcher version");
    }

    @Test
    void pinnedFilesNameOnlyThePinnedVersion() throws Exception {
        assertPinned(Path.of(""), value("fxpilot-mcp.sh", "^DEFAULT_VERSION=\"([^\"]+)\""));
    }

    @Test
    void pluginReadmeNamesThePinnedChecksum() throws Exception {
        String readme = Files.readString(Path.of("plugins", "fxpilot", "README.md"), StandardCharsets.UTF_8);
        String sha256 = value("fxpilot-mcp.sh", "^DEFAULT_SHA256=\"([0-9a-f]{64})\"");
        assertTrue(readme.contains("SHA-256 (`" + sha256 + "`)"), "plugins/fxpilot/README.md names another SHA-256");
    }

    /**
     * A file with CRLF in its blob and a text attribute shows up as modified in every fresh clone. Dependabot commits
     * wrapper scripts like that; give such a file "-text" in .gitattributes.
     */
    @Test
    void noTextFileIsStoredWithCrlf() throws Exception {
        assumeTrue(Files.exists(Path.of(".git")), "not a Git checkout");
        assumeTrue(Scripts.available("git"), "git is not on the PATH");
        Scripts.Result result = Scripts.run(Path.of(""), Map.of(), "git", "ls-files", "--eol");
        assertEquals(0, result.exitCode, result.err);
        assertTrue(result.out.contains("i/lf"), result.out);
        List<String> wrong = result.out.lines()
                .filter(line -> line.matches("i/(crlf|mixed)\\s.*\\sattr/text\\b.*")).collect(Collectors.toList());
        assertEquals(List.of(), wrong);
    }

    @Test
    void pinReleaseShUpdatesEveryPinnedFile(@TempDir Path root) throws Exception {
        assumeTrue(Scripts.available("sh"), "sh is not on the PATH");
        assertPinReleaseUpdates(root, "sh", "scripts/pin-release.sh", "98.7.6", JAR_SHA256, MCPB_SHA256);
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void pinReleasePs1UpdatesEveryPinnedFile(@TempDir Path root) throws Exception {
        assertPinReleaseUpdates(root, "powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
                "scripts/pin-release.ps1", "-Version", "98.7.6", "-Sha256", JAR_SHA256, "-McpbSha256", MCPB_SHA256);
    }

    private static final String JAR_SHA256 = "a".repeat(64);
    private static final String MCPB_SHA256 = "b".repeat(64);

    private static void assertPinReleaseUpdates(Path root, String... command) throws Exception {
        List<String> files = new ArrayList<>(Files.readAllLines(Path.of("scripts", "pinned-files.txt")));
        files.addAll(List.of("scripts/pinned-files.txt", "scripts/pin-release.sh", "scripts/pin-release.ps1",
                "scripts/fxpilot-mcp.sh", "scripts/fxpilot-mcp.cmd", "scripts/fxpilot-jar.ps1",
                "plugins/fxpilot/server/index.js"));
        for (String file : files) {
            Files.createDirectories(root.resolve(file).getParent());
            Files.copy(Path.of(file), root.resolve(file));
        }
        Scripts.Result result = Scripts.run(root, Map.of(), command);
        assertEquals(0, result.exitCode, result.err);

        assertPinned(root, "98.7.6");
        for (String launcher : List.of("scripts/fxpilot-mcp.sh", "scripts/fxpilot-mcp.cmd", "scripts/fxpilot-jar.ps1",
                "plugins/fxpilot/server/index.js")) {
            String text = Files.readString(root.resolve(launcher), StandardCharsets.UTF_8);
            assertTrue(text.contains("\"98.7.6\"") || text.contains("DEFAULT_VERSION=98.7.6\""), launcher);
            assertTrue(text.contains(JAR_SHA256), launcher);
        }
        assertTrue(Files.readString(root.resolve("plugins/fxpilot/README.md")).contains("(`" + JAR_SHA256 + "`)"));
        assertTrue(Files.readString(root.resolve("server.json")).contains("\"fileSha256\": \"" + MCPB_SHA256 + "\""));
    }

    /** Every listed file names {@code version} and refers to no other FxPilot release. */
    private static void assertPinned(Path root, String version) throws Exception {
        Pattern release = Pattern.compile("(?i)(?:fxpilot[:/ -]|fxpilot-modular-demo-|\"version\": \"|/v)([0-9]+\\.[0-9]+\\.[0-9]+)");
        for (String file : Files.readAllLines(Path.of("scripts", "pinned-files.txt"))) {
            String text = Files.readString(root.resolve(file), StandardCharsets.UTF_8);
            assertTrue(text.contains(version), file + " does not name " + version);
            Matcher m = release.matcher(text);
            while (m.find()) {
                // examples of a non-default version and of older releases, not references to the current one
                boolean example = file.equals("scripts/README.md") && m.group(1).equals("1.0.0")
                        || file.equals("docs/compatibility.md") && m.group(1).equals("1.2.0");
                assertTrue(example || m.group(1).equals(version), file + " refers to " + m.group());
            }
        }
    }
}
