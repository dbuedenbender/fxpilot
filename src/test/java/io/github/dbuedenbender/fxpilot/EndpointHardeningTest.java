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

import io.github.dbuedenbender.fxpilot.internal.EndpointProof;
import io.github.dbuedenbender.fxpilot.internal.Json;
import javafx.application.Platform;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.ConnectException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static io.github.dbuedenbender.fxpilot.EndpointHttp.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a local process without the token can do to the endpoint, and startIfEnabled(). */
class EndpointHardeningTest {

    private static final String NONCE = "0123456789abcdefghijkl";

    @TempDir
    Path dir;

    private final long readTimeout = RequestWatchdog.readTimeoutMs;

    @AfterEach
    void stop() {
        FxPilotServer.stop();
        RequestWatchdog.readTimeoutMs = readTimeout;
        for (String p : new String[]{"fxpilot.port", "fxpilot.token", "fxpilot.auditFile"}) {
            System.clearProperty(p);
        }
    }

    @Test
    void halfSentRequestsDoNotBlockTheEndpoint() throws Exception {
        RequestWatchdog.readTimeoutMs = 500;
        FxPilotServer.start(0, "none");
        List<Socket> idle = new ArrayList<>();
        try {
            for (int i = 0; i < 100; i++) {
                Socket socket = connect();
                idle.add(socket);
                String half = i % 2 == 0 ? "GET /hea" : "POST /click HTTP/1.1\r\nHost: 127.0.0.1:" + FxPilotServer.port()
                        + "\r\nX-FxPilot-Client: test\r\nContent-Length: 100\r\n\r\nselector=";
                socket.getOutputStream().write(half.getBytes(StandardCharsets.US_ASCII));
            }
            Thread.sleep(200);
            assertError(get("/does-not-exist"), 404, "UNKNOWN_ENDPOINT");
        } finally {
            for (Socket socket : idle) {
                socket.close();
            }
        }
        assertError(get("/does-not-exist"), 404, "UNKNOWN_ENDPOINT");
    }

    /** The system refuses connections while the accept queue (50) is full, which happens on a slow machine. */
    private static Socket connect() throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (true) {
            try {
                return new Socket("127.0.0.1", FxPilotServer.port());
            } catch (ConnectException e) {
                if (System.nanoTime() - end > 0) {
                    throw e;
                }
                Thread.sleep(10);
            }
        }
    }

    @Test
    void theReadLimitDoesNotInterruptARequestThatIsBeingWorkedOn() throws Exception {
        TestUi.show();
        RequestWatchdog.readTimeoutMs = 200;
        FxPilotServer.start(0, "none");
        CountDownLatch blocked = new CountDownLatch(1);
        Platform.runLater(() -> {
            blocked.countDown();
            try {
                Thread.sleep(1_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertTrue(blocked.await(10, TimeUnit.SECONDS));
        assertTrue(read("/windows").contains(TestUi.TITLE));
    }

    @Test
    void theProofNeedsNoTokenAndDependsOnTokenPortAndNonce() throws Exception {
        FxPilotServer.start(0, "secret");
        int port = FxPilotServer.port();
        Map<?, ?> answer = (Map<?, ?>) Json.parse(read("/proof", "nonce", NONCE));
        assertEquals("token", answer.get("auth"));
        String proof = (String) answer.get("proof");
        assertTrue(EndpointProof.matches(proof, "secret", port, NONCE));
        assertFalse(EndpointProof.matches(proof, "other", port, NONCE));
        assertFalse(EndpointProof.matches(proof, "secret", port + 1, NONCE));
        assertFalse(EndpointProof.matches(proof, "secret", port, EndpointProof.newNonce()));
        assertFalse(EndpointProof.matches(null, "secret", port, NONCE));
        assertNotEquals(EndpointProof.newNonce(), EndpointProof.newNonce());
        assertError(get("/proof", "nonce", "a\nb"), 400, "BAD_REQUEST");
        assertError(get("/proof"), 400, "BAD_REQUEST");
        assertError(post("/proof", "nonce", NONCE), 401, "UNAUTHORIZED");
    }

    @Test
    void anEndpointWithoutTokenSaysSo() throws Exception {
        FxPilotServer.start(0, "none");
        String body = read("/proof", "nonce", NONCE);
        assertTrue(body.contains("\"auth\":\"none\""), body);
        assertFalse(body.contains("\"proof\""), body);
    }

    @Test
    void rejectedRequestsAreCountedInTheAuditLogNotListed() throws Exception {
        Path log = dir.resolve("audit.jsonl");
        System.setProperty("fxpilot.auditFile", log.toString());
        FxPilotServer.start(0, "secret");
        for (int i = 0; i < 50; i++) {
            assertEquals(401, get("/" + "x".repeat(5_000)).statusCode());
        }
        assertEquals(1, Files.readAllLines(log).size());
        FxPilotServer.stop();
        List<String> lines = Files.readAllLines(log);
        assertEquals(2, lines.size(), lines.toString());
        assertTrue(lines.get(1).contains("\"count\":49"), lines.get(1));
        assertTrue(lines.get(1).contains("\"code\":\"UNAUTHORIZED\""), lines.get(1));
        assertTrue(lines.get(0).length() < 600, lines.get(0));
    }

    @Test
    void aLongFloodOfRejectedRequestsWritesFewAndFewerLines() throws Exception {
        Path log = dir.resolve("flood.jsonl");
        AtomicLong clock = new AtomicLong(5);
        AuditLog audit = new AuditLog(log.toString(), clock::get);
        for (int second = 0; second < 24 * 3600; second++) {
            audit.rejected("/health", "UNAUTHORIZED");
            clock.addAndGet(1_000);
        }
        int rejected = Files.readAllLines(log).size();
        assertTrue(rejected > 10 && rejected < 40, "lines in a day: " + rejected);
        audit.request("POST", "/click", Map.of("selector", "ok"));
        assertTrue(Files.readString(log).contains("\"selector\":\"ok\""));
        audit.error("/click", "NODE_NOT_FOUND");
        audit.error("/click", "NODE_NOT_FOUND");
        assertEquals(2, Files.readAllLines(log).stream().filter(l -> l.contains("NODE_NOT_FOUND")).count());
        long total = 0;
        audit.close();
        for (String line : Files.readAllLines(log)) {
            Object count = ((Map<?, ?>) Json.parse(line)).get("count");
            total += count == null ? 0 : (Long) count;
        }
        assertEquals(24 * 3600, total, "every rejected request is counted");
    }

    @Test
    void startIfEnabledNeedsAValidPort() {
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getenv("FXPILOT_PORT") == null);
        FxPilotServer.startIfEnabled();
        assertFalse(FxPilotServer.isRunning());
        for (String port : new String[]{" ", "abc", "70000"}) {
            System.setProperty("fxpilot.port", port);
            FxPilotServer.startIfEnabled();
            assertFalse(FxPilotServer.isRunning(), port);
        }
    }

    @Test
    void startIfEnabledUsesPortAndTokenOfTheProperties() throws Exception {
        System.setProperty("fxpilot.port", " 0 ");
        System.setProperty("fxpilot.token", "secret");
        FxPilotServer.startIfEnabled();
        assertTrue(FxPilotServer.isRunning());
        assertEquals(401, get("/does-not-exist").statusCode());
        int port = FxPilotServer.port();
        FxPilotServer.startIfEnabled();
        assertEquals(port, FxPilotServer.port(), "a second call changes nothing");
    }
}
