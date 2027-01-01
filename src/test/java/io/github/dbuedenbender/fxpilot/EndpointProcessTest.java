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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Behaviour that needs a second JVM: the end of the JVM, a missing toolkit and the lock between processes. */
class EndpointProcessTest {

    @TempDir
    Path dir;

    private Process child;

    @BeforeEach
    void useTempDir() {
        System.setProperty("fxpilot.tokenDir", dir.toString());
    }

    @AfterEach
    void stop() throws Exception {
        System.clearProperty("fxpilot.tokenDir");
        if (child != null) {
            child.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
        }
    }

    /** Runs in the child JVM, which has no JavaFX toolkit. */
    public static final class Child {
        public static void main(String[] args) throws Exception {
            switch (args[0]) {
                case "exit":
                    FxPilotServer.start(0, "auto");
                    System.out.println(FxPilotServer.port() + " " + Files.exists(TokenFile.path(FxPilotServer.port())));
                    break;
                case "switches":
                    FxPilotServer.start(0, "none");
                    System.out.println(FxPilotServer.isRunning() ? "started " + EndpointSwitches.read() : "not started");
                    System.exit(0);
                    break;
                case "toolkit":
                    FxPilotServer.start(0, "none");
                    HttpResponse<String> r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                            URI.create("http://127.0.0.1:" + FxPilotServer.port() + "/windows")).build(),
                            HttpResponse.BodyHandlers.ofString());
                    System.out.println(r.statusCode() + " " + r.body());
                    System.exit(0);
                    break;
                default:
                    try (FileChannel channel = FileChannel.open(Path.of(args[1]), StandardOpenOption.CREATE,
                            StandardOpenOption.WRITE);
                         FileLock lock = channel.lock()) {
                        System.out.println("locked " + lock.isValid());
                        System.in.read();
                    }
            }
        }
    }

    private BufferedReader start(String... args) throws Exception {
        return start(Map.of(), args);
    }

    private BufferedReader start(Map<String, String> environment, String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of(
                System.getProperty("java.home") + File.separator + "bin" + File.separator + "java"));
        String unixTmp = System.getProperty("jdk.net.unixdomain.tmpdir");
        if (unixTmp != null) {
            command.add("-Djdk.net.unixdomain.tmpdir=" + unixTmp);
        }
        command.addAll(List.of("-Dfxpilot.tokenDir=" + dir, "-cp",
                System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")), Child.class.getName()));
        command.addAll(List.of(args));
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.environment().keySet().removeIf(k -> k.startsWith("FXPILOT_"));
        pb.environment().putAll(environment);
        pb.redirectError(ProcessBuilder.Redirect.DISCARD);
        child = pb.start();
        return new BufferedReader(new InputStreamReader(child.getInputStream(), StandardCharsets.UTF_8));
    }

    @Test
    void theJvmEndsWithMainAndRemovesItsTokenFile() throws Exception {
        String[] answer = start("exit").readLine().split(" ");
        assertEquals("true", answer[1], "the child must have written its token file");
        assertTrue(child.waitFor(30, TimeUnit.SECONDS), "the endpoint keeps the JVM alive");
        assertEquals(0, child.exitValue());
        assertFalse(Files.exists(dir.resolve(answer[0] + ".token")));
    }

    @Test
    void theEnvironmentSetsTheSwitches() throws Exception {
        assertEquals("started readonly=true dangerous=false strictSelectors=true", start(Map.of("FXPILOT_READONLY", "True",
                "FXPILOT_DANGEROUS", " false ", "FXPILOT_STRICT", "TRUE"), "switches").readLine());
    }

    @Test
    void anInvalidEnvironmentVariableKeepsTheEndpointFromStarting() throws Exception {
        for (String name : List.of("FXPILOT_READONLY", "FXPILOT_DANGEROUS", "FXPILOT_STRICT")) {
            assertEquals("not started", start(Map.of(name, "yes"), "switches").readLine(), name);
        }
    }

    @Test
    void requestsWithoutAToolkitAreAnsweredWithItsCode() throws Exception {
        String answer = start("toolkit").readLine();
        assertTrue(answer.startsWith("503 ") && answer.contains("\"code\":\"TOOLKIT_NOT_RUNNING\""), answer);
    }

    @Test
    void aTokenWriteWaitsForTheLockOfAnotherProcess() throws Exception {
        assertEquals("locked true", start("lock", dir.resolve(".4713.token.lock").toString()).readLine());
        CompletableFuture<Path> write = CompletableFuture.supplyAsync(() -> {
            try {
                return TokenFile.write(4713, "mine");
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        assertThrows(TimeoutException.class, () -> write.get(500, TimeUnit.MILLISECONDS));
        assertFalse(Files.exists(dir.resolve("4713.token")));
        child.getOutputStream().write('\n');
        child.getOutputStream().flush();
        assertEquals("mine", Files.readString(write.get(20, TimeUnit.SECONDS)));
    }
}
