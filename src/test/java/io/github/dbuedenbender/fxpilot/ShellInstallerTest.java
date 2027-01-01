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

import io.github.dbuedenbender.fxpilot.internal.Json;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Runs install-claude-code.sh and install-claude-desktop.sh with stubs for claude, java, curl and uname and with a
 * temporary HOME, so neither the configuration of the user nor the network is touched.
 */
class ShellInstallerTest {

    private static final String GOOD = "good jar";
    private static final String CODE = "install-claude-code.sh";
    private static final String DESKTOP = "install-claude-desktop.sh";
    private static final String JAVA_17 = "echo 'openjdk version \"17.0.1\" 2021-10-19' >&2";

    @TempDir
    Path temp;

    private Path dir;
    private Path bin;
    private Path scripts;
    private Path home;
    private final Map<String, String> env = new HashMap<>();

    @BeforeEach
    void copyScriptsAndCreateStubs() throws Exception {
        assumeTrue(Scripts.available("sh"), "sh is not on the PATH");
        dir = Files.createDirectories(temp.resolve("with space"));
        bin = Files.createDirectories(dir.resolve("bin"));
        scripts = Files.createDirectories(dir.resolve("my scripts"));
        home = Files.createDirectories(dir.resolve("home"));
        for (String script : List.of("fxpilot-mcp.sh", "install-common.sh", CODE, DESKTOP)) {
            Files.copy(Path.of("scripts", script), scripts.resolve(script));
        }
        java(JAVA_17);
        // one argument per line; "mcp add" fails on request
        stub("claude", "for arg in \"$@\"; do printf '%s\\n' \"$arg\" >> \"$STUB/claude.log\"; done\n"
                + "[ \"$2\" = add ] || exit 1\nexit \"${STUB_ADD_EXIT:-0}\"");
        // called as: curl -fsSL <url> -o <file>
        stub("curl", "echo \"$2\" >> \"$STUB/curl.log\"\ncase \"$2\" in\n"
                + "*.sha256) cp \"$STUB/remote.jar.sha256\" \"$4\" ;;\n*) cp \"$STUB/remote.jar\" \"$4\" ;;\nesac");
        stub("uname", "echo \"$STUB_OS\"");
        Files.writeString(dir.resolve("remote.jar"), GOOD);
        Files.writeString(dir.resolve("remote.jar.sha256"), Scripts.sha256(GOOD));
        env.put("STUB", slashes(dir));
        env.put("STUB_OS", "Linux");
        env.put("HOME", slashes(home));
        env.put("XDG_CACHE_HOME", slashes(dir.resolve("cache")));
        String path = System.getenv().keySet().stream().filter("PATH"::equalsIgnoreCase).findFirst().orElse("PATH");
        env.put(path, bin + File.pathSeparator + System.getenv(path));
    }

    // --- both installers

    @ParameterizedTest
    @ValueSource(strings = {CODE, DESKTOP})
    void refusesAnOldJavaDespiteANoteAboutJavaOptions(String installer) throws Exception {
        java("echo 'NOTE: Picked up JDK_JAVA_OPTIONS: -Dx=\"version \"17\"\"' >&2\necho 'java version \"1.8.0_402\"' >&2");
        Scripts.Result result = install(installer);
        assertEquals(1, result.exitCode, result.out);
        assertTrue(result.err.contains("is Java 8") && result.err.contains("--java"), result.err);
        assertNothingInstalled();
    }

    @ParameterizedTest
    @ValueSource(strings = {CODE, DESKTOP})
    void refusesAJavaThatDoesNotRun(String installer) throws Exception {
        java("echo 'No Java runtime present' >&2\nexit 1");
        Scripts.Result result = install(installer);
        assertEquals(1, result.exitCode, result.out);
        assertTrue(result.err.contains("cannot run"), result.err);
        assertNothingInstalled();
    }

    @ParameterizedTest
    @ValueSource(strings = {CODE, DESKTOP})
    void refusesAJarThatDoesNotMatch(String installer) throws Exception {
        Scripts.Result result = install(installer, "--version", "0.0.1", "--sha256", "a".repeat(64));
        assertEquals(1, result.exitCode, result.out);
        assertTrue(result.err.contains("checksum mismatch"), result.err);
        assertNothingInstalled();
    }

    @ParameterizedTest
    @CsvSource({"--version", "--version ../1", "--sha256 abc", "--unknown", "--jar missing.jar",
        "--jar missing.jar --version 1.0.0"})
    void refusesWrongArguments(String arguments) throws Exception {
        for (String installer : List.of(CODE, DESKTOP)) {
            Scripts.Result result = install(installer, arguments.split(" "));
            assertTrue(result.exitCode == 1 || result.exitCode == 2, result.exitCode + result.err);
            assertTrue(result.err.startsWith("[fxpilot] "), result.err);
            assertNothingInstalled();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {CODE, DESKTOP})
    void pointsWindowsUsersToTheCmdInstaller(String installer) throws Exception {
        env.put("STUB_OS", "MINGW64_NT-10.0");
        Scripts.Result result = install(installer);
        assertEquals(1, result.exitCode, result.out);
        assertTrue(result.err.contains(installer.replace(".sh", ".cmd")), result.err);
        assertNothingInstalled();
    }

    private void assertNothingInstalled() throws IOException {
        assertFalse(Files.exists(dir.resolve("claude.log")));
        try (Stream<Path> files = Files.list(home)) {
            assertEquals(List.of(), files.collect(Collectors.toList()));
        }
    }

    // --- install-claude-code.sh

    @Test
    void codeRegistersTheVerifyingLauncher() throws Exception {
        String sha256 = Scripts.sha256(GOOD);
        String[] arguments = {"--version", "0.0.1", "--sha256", sha256, "--url", "http://127.0.0.1:8766", "--token",
            "my $token"};
        for (int run = 0; run < 2; run++) {
            Files.deleteIfExists(dir.resolve("claude.log"));
            Scripts.Result result = install(CODE, arguments);
            assertEquals(0, result.exitCode, result.err);
            assertFalse(result.out.contains("my $token"), result.out);
            List<String> log = Files.readAllLines(dir.resolve("claude.log"));
            assertEquals(List.of("mcp", "remove", "--scope", "user", "fxpilot",
                    "mcp", "add", "--scope", "user", "fxpilot"), log.subList(0, 10));
            assertEquals(List.of("-e", "FXPILOT_URL=http://127.0.0.1:8766", "-e", "FXPILOT_JAVA=<java>",
                    "-e", "FXPILOT_TOKEN=my $token", "-e", "FXPILOT_VERSION=0.0.1", "-e", "FXPILOT_SHA256=" + sha256,
                    "--", "/bin/sh", "<launcher>"), placeholders(log.subList(10, log.size())));
        }
        assertEquals(1, Files.readAllLines(dir.resolve("curl.log")).size(), "the cached jar was downloaded again");
        assertEquals(GOOD, Files.readString(dir.resolve("cache/fxpilot/fxpilot-0.0.1.jar")));
    }

    @Test
    void codeRegistersALocalJarAsItIs() throws Exception {
        Files.writeString(dir.resolve("own build.jar"), GOOD);
        Scripts.Result result = install(CODE, "--jar", "own build.jar", "--java", "bin/java");
        assertEquals(0, result.exitCode, result.err);
        List<String> log = Files.readAllLines(dir.resolve("claude.log"));
        assertEquals(List.of("-e", "FXPILOT_URL=http://127.0.0.1:8765", "--"), log.subList(10, 13));
        assertTrue(isFile(log.get(13), "bin/java"), log.get(13));
        assertEquals("-jar", log.get(14));
        assertTrue(isFile(log.get(15), "own build.jar"), log.get(15));
        assertFalse(Files.exists(dir.resolve("curl.log")));
    }

    @Test
    void codeReportsAFailedRegistration() throws Exception {
        env.put("STUB_ADD_EXIT", "3");
        Scripts.Result result = install(CODE, "--version", "0.0.1");
        assertEquals(1, result.exitCode, result.out);
        assertTrue(result.err.contains("claude mcp add failed"), result.err);
    }

    // --- install-claude-desktop.sh

    @ParameterizedTest
    @CsvSource({"Linux,.config/Claude", "Darwin,Library/Application Support/Claude"})
    void desktopCreatesTheConfigInTheDocumentedPlace(String os, String folder) throws Exception {
        useJsonTool("node");
        env.put("STUB_OS", os);
        Scripts.Result result = install(DESKTOP, "--version", "0.0.1");
        assertEquals(0, result.exitCode, result.err);
        Path file = home.resolve(folder).resolve("claude_desktop_config.json");
        Map<?, ?> config = parse(file);
        Map<?, ?> server = (Map<?, ?>) ((Map<?, ?>) config.get("mcpServers")).get("fxpilot");
        assertEquals("/bin/sh", server.get("command"));
        assertEquals(List.of("<launcher>"), placeholders(strings(server.get("args"))));
        assertEquals("0.0.1", ((Map<?, ?>) server.get("env")).get("FXPILOT_VERSION"));
        assertEquals(List.of(), backups(home.resolve(folder)));
        if (File.separatorChar == '/') {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"python3", "node"})
    void desktopKeepsTheRestOfTheConfig(String tool) throws Exception {
        useJsonTool(tool);
        String original = "{\"path\":\"/home/J\u00f6rg/\u65e5\u672c \\\"x\\\\\",\"one\":[\"x\"],\"empty\":[],\"none\":null,"
                + "\"date\":\"2024-05-06T07:08:09.120+02:00\",\"deep\":" + "{\"x\":".repeat(200) + "1" + "}".repeat(200)
                + ",\"mcpServers\":{\"other\":{\"command\":\"npx\",\"args\":[\"-y\"]},\"fxpilot\":{\"command\":\"old\"}}}";
        Path folder = Files.createDirectories(dir.resolve("config"));
        Path config = Files.writeString(folder.resolve("config.json"), original);
        // Windows does not pass quotes, double backslashes and umlauts from Java to sh unchanged
        String token = File.separatorChar == '/' ? "a\"b\\c $d `e` \u00fc" : "a\\b $c `d`";
        for (int run = 0; run < 2; run++) {
            Scripts.Result result = install(DESKTOP, "--version", "0.0.1", "--token", token, "--config-path",
                    "config/config.json");
            assertEquals(0, result.exitCode, result.err);
            Map<?, ?> written = parse(config);
            Map<?, ?> server = (Map<?, ?>) ((Map<?, ?>) written.get("mcpServers")).get("fxpilot");
            assertEquals(token, ((Map<?, ?>) server.get("env")).get("FXPILOT_TOKEN"));
            assertEquals("/bin/sh", server.get("command"));
            Map<?, ?> expected = (Map<?, ?>) Json.parse(original);
            ((Map<?, ?>) expected.get("mcpServers")).remove("fxpilot");
            ((Map<?, ?>) written.get("mcpServers")).remove("fxpilot");
            assertEquals(expected, written);
        }
        List<Path> backups = backups(folder);
        assertEquals(2, backups.size());
        assertEquals(original, Files.readString(backups.get(0)));
        try (Stream<Path> files = Files.list(folder)) {
            assertEquals(3, files.count(), "a temporary file was left behind");
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '\0', value = {"python3|{\"secret\": oops}", "python3|[]",
        "python3|{\"mcpServers\":[]}", "node|{\"secret\": oops}", "node|[]", "node|{\"mcpServers\":[]}"})
    void desktopLeavesAConfigItCannotReadUnchanged(String tool, String content) throws Exception {
        useJsonTool(tool);
        Path folder = Files.createDirectories(dir.resolve("config"));
        Path config = Files.writeString(folder.resolve("config.json"), content);
        Scripts.Result result = install(DESKTOP, "--version", "0.0.1", "--config-path", "config/config.json");
        assertEquals(1, result.exitCode, result.out);
        assertTrue(result.err.contains("left unchanged"), result.err);
        assertFalse(result.err.contains("oops"), result.err);
        assertEquals(content, Files.readString(config));
        try (Stream<Path> files = Files.list(folder)) {
            assertEquals(1, files.count());
        }
    }

    @Test
    void desktopPrintsTheEntryWithoutAJsonTool() throws Exception {
        useJsonTool("none");
        Path config = Files.writeString(dir.resolve("config.json"), "{}");
        Scripts.Result result = install(DESKTOP, "--version", "0.0.1", "--token", "secret", "--config-path", "config.json");
        assertEquals(1, result.exitCode, result.out);
        assertEquals("{}", Files.readString(config));
        assertFalse((result.out + result.err).contains("secret"), result.out);
        Map<?, ?> snippet = (Map<?, ?>) Json.parse(result.out.substring(result.out.indexOf('{')));
        Map<?, ?> server = (Map<?, ?>) ((Map<?, ?>) snippet.get("mcpServers")).get("fxpilot");
        assertEquals(List.of("<launcher>"), placeholders(strings(server.get("args"))));
    }

    // --- helpers

    private Scripts.Result install(String installer, String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of("sh", slashes(scripts.resolve(installer))));
        command.addAll(List.of(arguments));
        return Scripts.run(dir, env, command.toArray(new String[0]));
    }

    private void java(String body) throws Exception {
        stub("java", body);
    }

    private void stub(String name, String body) throws Exception {
        Path file = Files.writeString(bin.resolve(name), "#!/bin/sh\n" + body + "\n");
        assertTrue(file.toFile().setExecutable(true));
    }

    /** Leaves only {@code tool} usable; the others fail like the python3 placeholder of macOS and Windows. */
    private void useJsonTool(String tool) throws Exception {
        for (String other : List.of("python3", "node")) {
            if (!other.equals(tool)) {
                stub(other, "exit 1");
            }
        }
        if (tool.equals("node")) {
            assumeTrue(Scripts.available("node"), "node is not on the PATH");
        } else if (tool.equals("python3") && File.separatorChar == '\\') {
            assumeTrue(Scripts.available("python"), "python is not on the PATH");
            stub("python3", "exec python \"$@\"");
        } else if (tool.equals("python3")) {
            assumeTrue(Scripts.available("python3"), "python3 is not on the PATH");
        }
    }

    /** Git Bash reports files as /c/..., so paths are compared by the file they name. */
    private List<String> placeholders(List<String> values) {
        return values.stream()
                .map(v -> v.startsWith("FXPILOT_JAVA=") && isFile(v.substring(13), "bin/java") ? "FXPILOT_JAVA=<java>" : v)
                .map(v -> isFile(v, "my scripts/fxpilot-mcp.sh") ? "<launcher>" : v)
                .collect(Collectors.toList());
    }

    private static boolean isFile(String path, String expected) {
        boolean absolute = path.startsWith("/") || path.matches("[A-Za-z]:/.*");
        return absolute && path.endsWith("/with space/" + expected);
    }

    private static List<String> strings(Object list) {
        return ((List<?>) list).stream().map(String::valueOf).collect(Collectors.toList());
    }

    private static Map<?, ?> parse(Path config) throws IOException {
        return (Map<?, ?>) Json.parse(Files.readString(config, StandardCharsets.UTF_8));
    }

    private static List<Path> backups(Path folder) throws IOException {
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(f -> f.toString().endsWith(".bak")).sorted((a, b) -> {
                int byLength = Integer.compare(a.toString().length(), b.toString().length());
                return byLength != 0 ? byLength : a.compareTo(b);
            }).collect(Collectors.toList());
        }
    }

    private static String slashes(Path path) {
        return path.toString().replace('\\', '/');
    }
}
