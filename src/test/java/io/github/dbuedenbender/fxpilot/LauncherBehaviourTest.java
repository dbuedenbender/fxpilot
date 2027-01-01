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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Runs the launchers and installers with stubs for Java and the download, on temporary files only. */
class LauncherBehaviourTest {

    private static final String GOOD = "good jar";
    private static final Path HERE = Path.of("");

    @TempDir
    Path dir;

    // --- fxpilot-mcp.sh

    @Test
    void shStartsAVerifiedCachedJarWithoutDownload() throws Exception {
        Path jar = shCache(GOOD);
        Files.delete(dir.resolve("remote.jar"));
        Scripts.Result result = runSh(Map.of("FXPILOT_SHA256", Scripts.sha256(GOOD)));
        assertEquals(0, result.exitCode, result.err);
        assertEquals(GOOD, result.out);
        assertTrue(Files.exists(jar));
    }

    @Test
    void shDownloadsAgainWhenTheCachedJarWasChanged() throws Exception {
        Path jar = shCache("tampered");
        Scripts.Result result = runSh(Map.of("FXPILOT_SHA256", Scripts.sha256(GOOD)));
        assertEquals(0, result.exitCode, result.err);
        assertEquals(GOOD, result.out);
        assertEquals(GOOD, Files.readString(jar));
    }

    @Test
    void shNeverStartsAJarThatDoesNotMatch() throws Exception {
        shCache("tampered");
        Files.writeString(dir.resolve("remote.jar"), "also tampered");
        Scripts.Result result = runSh(Map.of("FXPILOT_SHA256", Scripts.sha256(GOOD)));
        assertEquals(1, result.exitCode, result.err);
        assertEquals("", result.out);
    }

    @Test
    void shKeepsThePublishedChecksumForLaterStarts() throws Exception {
        Path jar = shCache("tampered");
        assertEquals(GOOD, runSh(Map.of()).out);
        Files.delete(dir.resolve("remote.jar"));
        Files.delete(dir.resolve("remote.jar.sha256"));
        assertEquals(GOOD, runSh(Map.of()).out);
        Files.writeString(jar, "tampered");
        assertNotEquals(0, runSh(Map.of()).exitCode);
    }

    @Test
    void shPrintsThePathOfTheVerifiedJarWithoutStartingIt() throws Exception {
        Path jar = shCache("tampered");
        Scripts.Result result = runSh(Map.of("FXPILOT_SHA256", Scripts.sha256(GOOD)), "--print-jar");
        assertEquals(0, result.exitCode, result.err);
        assertEquals(jar.toString().replace('\\', '/'), result.out.trim());
        assertEquals(GOOD, Files.readString(jar));
    }

    private Path shCache(String cached) throws Exception {
        assumeTrue(Scripts.available("sh"), "sh is not on the PATH");
        Path bin = Files.createDirectories(dir.resolve("bin"));
        // called as: curl -fsSL <url> -o <file>
        executable(bin.resolve("curl"), "#!/bin/sh\ncase \"$2\" in\n*.sha256) cp \"$STUB/remote.jar.sha256\" \"$4\" ;;\n"
                + "*) cp \"$STUB/remote.jar\" \"$4\" ;;\nesac\n");
        executable(bin.resolve("java-stub"), "#!/bin/sh\ncat \"$2\"\n");
        Files.writeString(dir.resolve("remote.jar"), GOOD);
        Files.writeString(dir.resolve("remote.jar.sha256"), Scripts.sha256(GOOD));
        Path jar = Files.createDirectories(dir.resolve("cache/fxpilot")).resolve("fxpilot-0.0.1.jar");
        return Files.writeString(jar, cached);
    }

    private static void executable(Path file, String text) throws Exception {
        Files.writeString(file, text);
        assertTrue(file.toFile().setExecutable(true));
    }

    private Scripts.Result runSh(Map<String, String> extra, String... arguments) throws Exception {
        Map<String, String> env = new HashMap<>(extra);
        String base = dir.toString().replace('\\', '/');
        env.put("STUB", base);
        env.put("XDG_CACHE_HOME", base + "/cache");
        env.put("FXPILOT_VERSION", "0.0.1");
        env.put("FXPILOT_JAVA", base + "/bin/java-stub");
        String path = System.getenv().keySet().stream().filter("PATH"::equalsIgnoreCase).findFirst().orElse("PATH");
        env.put(path, dir.resolve("bin") + File.pathSeparator + System.getenv(path));
        return Scripts.run(HERE, env, Stream.concat(Stream.of("sh", "scripts/fxpilot-mcp.sh"), Stream.of(arguments))
                .toArray(String[]::new));
    }

    // --- fxpilot-mcp.cmd and fxpilot-jar.ps1

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void cmdVerifiesTheCachedJarOnEveryStart() throws Exception {
        Path java = Files.writeString(dir.resolve("java-stub.cmd"), "@type \"%~2\"\r\n");
        Path jar = Files.createDirectories(dir.resolve("FxPilot")).resolve("fxpilot-0.0.1.jar");
        Files.writeString(jar, GOOD);
        // version 0.0.1 is not published, so the download that follows a mismatch fails
        Map<String, String> env = Map.of("LOCALAPPDATA", dir.toString(), "FXPILOT_VERSION", "0.0.1",
                "FXPILOT_SHA256", Scripts.sha256(GOOD), "FXPILOT_JAVA", java.toString());
        String script = Path.of("scripts", "fxpilot-mcp.cmd").toAbsolutePath().toString();
        Scripts.Result verified = Scripts.run(HERE, env, "cmd.exe", "/c", script);
        assertEquals(0, verified.exitCode, verified.err);
        assertEquals(GOOD, verified.out);

        Files.writeString(jar, "tampered");
        Scripts.Result changed = Scripts.run(HERE, env, "cmd.exe", "/c", script);
        assertEquals(1, changed.exitCode, changed.err);
        assertEquals("", changed.out);
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void installerDownloadsAgainWhenTheCachedJarWasChanged() throws Exception {
        Path remote = Files.writeString(dir.resolve("remote.jar"), GOOD);
        Path jar = Files.createDirectories(dir.resolve("FxPilot")).resolve("fxpilot-0.0.1.jar");
        Files.writeString(jar, "tampered");
        Scripts.Result result = powerShell("powershell.exe", "function Invoke-WebRequest { param($Uri, $OutFile, "
                + "[switch]$UseBasicParsing) Copy-Item '" + remote + "' $OutFile }; "
                + "Get-FxPilotJar -Version 0.0.1 -Sha256 " + Scripts.sha256(GOOD));
        assertEquals(0, result.exitCode, result.err);
        assertEquals(GOOD, Files.readString(jar));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void javaCheckSkipsTheNoteAboutJavaOptions() throws Exception {
        Path java = dir.resolve("java-stub.cmd");
        String note = "@echo NOTE: Picked up JDK_JAVA_OPTIONS: -Dx=y 1>&2\r\n";
        Files.writeString(java, note + "@echo openjdk version \"17.0.1\" 2021-10-19 1>&2\r\n");
        Scripts.Result current = powerShell("powershell.exe", "Assert-Java11 '" + java + "'");
        assertEquals(0, current.exitCode, current.err);
        Files.writeString(java, note + "@echo java version \"1.8.0_402\" 1>&2\r\n");
        Scripts.Result old = powerShell("powershell.exe", "Assert-Java11 '" + java + "'");
        assertEquals(1, old.exitCode);
        assertTrue(old.err.contains("is Java 8"), old.err);
    }

    private Scripts.Result powerShell(String shell, String command) throws Exception {
        return Scripts.run(HERE, Map.of("LOCALAPPDATA", dir.toString(), "PSModulePath", ""), shell, "-NoProfile",
                "-ExecutionPolicy", "Bypass", "-Command",
                "$ErrorActionPreference = 'Stop'; . scripts/fxpilot-jar.ps1; " + command);
    }

    // --- install-claude-desktop

    @ParameterizedTest
    @ValueSource(strings = {"powershell.exe", "pwsh.exe"})
    @EnabledOnOs(OS.WINDOWS)
    void desktopInstallersKeepTheRestOfTheConfig(String shell) throws Exception {
        assumeTrue(shell.equals("powershell.exe") || Scripts.available(shell), shell + " is not on the PATH");
        Path java = Files.writeString(dir.resolve("java-stub.cmd"), "@echo openjdk version \"17.0.1\" 1>&2\r\n");
        Path jar = Files.writeString(dir.resolve("fxpilot.jar"), GOOD);
        String deep = "{\"x\":".repeat(20) + "[[1]]" + "}".repeat(20);
        String original = "{\"path\":\"C:\\\\Users\\\\J\u00f6rg\\\\\u65e5\u672c\",\"one\":[\"x\"],\"empty\":[],\"none\":null,"
                + "\"date\":\"2024-05-06T07:08:09.120+02:00\",\"deep\":" + deep + ","
                + "\"mcpServers\":{\"other\":{\"command\":\"npx\",\"args\":[\"-y\"]}}}";
        String[][] installers = {
            {"scripts/install-claude-desktop.ps1", "-Jar", jar.toString(), "-Java", java.toString()},
            {"scripts/install-claude-desktop-ssh.ps1", "-SshHost", "user@host", "-Ssh", java.toString()}};
        for (String[] installer : installers) {
            Path folder = Files.createDirectories(dir.resolve(Path.of(installer[0]).getFileName().toString()));
            Path config = Files.writeString(folder.resolve("config.json"), original);
            for (int run = 0; run < 2; run++) {
                List<String> command = Stream.concat(
                        Stream.of(shell, "-NoProfile", "-ExecutionPolicy", "Bypass", "-File"),
                        Stream.concat(Stream.of(installer), Stream.of("-ConfigPath", config.toString())))
                        .collect(Collectors.toList());
                Scripts.Result result = Scripts.run(HERE, Map.of("PSModulePath", ""), command.toArray(new String[0]));
                assertEquals(0, result.exitCode, result.err);
            }

            Map<?, ?> written = (Map<?, ?>) Json.parse(Files.readString(config, StandardCharsets.UTF_8));
            Object added = ((Map<?, ?>) written.get("mcpServers")).remove("fxpilot");
            assertTrue(((Map<?, ?>) added).get("args") instanceof List, String.valueOf(added));
            assertEquals(Json.parse(original), written);
            try (Stream<Path> files = Files.list(folder)) {
                List<Path> backups = files.filter(f -> f.toString().endsWith(".bak")).sorted().collect(Collectors.toList());
                assertEquals(2, backups.size());
                assertTrue(backups.stream().anyMatch(b -> original.equals(read(b))), "the first config is lost");
            }
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    // --- Claude Code plugin launcher

    @Test
    void pluginLauncherFollowsRedirects() throws Exception {
        assumeTrue(Scripts.available("node"), "node is not on the PATH");
        Scripts.Result result = Scripts.run(HERE, Map.of(), "node", "--test", "src/test/node/plugin-launcher.test.js");
        assertEquals(0, result.exitCode, result.out + result.err);
    }
}
