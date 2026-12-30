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
package io.github.dbuedenbender.fxpilot.mcp;

import io.github.dbuedenbender.fxpilot.internal.EndpointProof;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Argument validation and batch handling of the MCP tool wrappers, without a running app. */
class ToolHandlersTest {

    @TempDir
    java.nio.file.Path tokenDir;

    @BeforeEach
    void acceptTheFakeEndpointsWithoutToken() {
        System.setProperty("fxpilot.tokenDir", tokenDir.toString());
        System.setProperty("fxpilot.token", "none");
    }

    @AfterEach
    void resetTokenSettings() {
        System.clearProperty("fxpilot.tokenDir");
        System.clearProperty("fxpilot.token");
    }

    @Test
    void retryRejectsMissingNestedAndUnknownTools() {
        rpcError(() -> ToolHandlers.retryTool(Map.of()));
        rpcError(() -> ToolHandlers.retryTool(Map.of("tool", " ")));
        rpcError(() -> ToolHandlers.retryTool(Map.of("tool", "fx_retry")));
        rpcError(() -> ToolHandlers.retryTool(Map.of("tool", "fx_unknown")));
    }

    @Test
    void execGenericRequiresAnOperation() {
        rpcError(() -> ToolHandlers.execGeneric(Map.of(), "http://127.0.0.1:1"));
        rpcError(() -> ToolHandlers.execGeneric(Map.of("op", " "), "http://127.0.0.1:1"));
    }

    @Test
    void selectionTablePropertyWebMediaAndCanvasValidateTheirAction() {
        rpcError(() -> ToolHandlers.selection(Map.of(), "http://127.0.0.1:1"));
        rpcError(() -> ToolHandlers.selection(Map.of("action", "nope"), "http://127.0.0.1:1"));
        rpcError(() -> ToolHandlers.table(Map.of(), "http://127.0.0.1:1"));
        rpcError(() -> ToolHandlers.table(Map.of("action", "nope"), "http://127.0.0.1:1"));
        rpcError(() -> ToolHandlers.property(Map.of(), "http://127.0.0.1:1"));
        rpcError(() -> ToolHandlers.web(Map.of(), "http://127.0.0.1:1"));
        rpcError(() -> ToolHandlers.web(Map.of("action", "nope"), "http://127.0.0.1:1"));
        rpcError(() -> ToolHandlers.media(Map.of(), "http://127.0.0.1:1"));
        rpcError(() -> ToolHandlers.canvas(Map.of(), "http://127.0.0.1:1"));
    }

    @Test
    void menuAndWindowWaitsRequireTheirTarget() {
        rpcError(() -> ToolHandlers.clickMenu(Map.of(), "http://127.0.0.1:1"));
        rpcError(() -> ToolHandlers.waitForWindow(Map.of(), "http://127.0.0.1:1"));
        rpcError(() -> ToolHandlers.waitForWindow(Map.of("title", " "), "http://127.0.0.1:1"));
    }

    @Test
    void screenshotDiffRequiresABaseline() {
        rpcError(() -> ToolHandlers.screenshotDiff(Map.of(), "http://127.0.0.1:1"));
    }

    @Test
    void batchRejectsNonArraysAndReportsEachFailure() throws Exception {
        rpcError(() -> ToolHandlers.batch(Map.of("calls", "not-a-list")));

        Map<String, Object> empty = ToolHandlers.batch(Map.of("calls", List.of()));
        assertFalse(Boolean.TRUE.equals(empty.get("isError")));
        assertTrue(Results.textOf(empty).contains("failed=0"), Results.textOf(empty));

        Map<String, Object> nested = ToolHandlers.batch(Map.of("calls", List.of(Map.of("tool", "fx_batch"))));
        assertEquals(true, nested.get("isError"));
        assertTrue(Results.textOf(nested).contains("nested fx_batch is not supported"), Results.textOf(nested));

        Map<String, Object> unknown = ToolHandlers.batch(Map.of("calls",
                List.of(Map.of("tool", "fx_unknown", "args", Map.of()), Map.of("tool", "fx_also_unknown")),
                "port", 1));
        assertEquals(true, unknown.get("isError"));
        assertTrue(Results.textOf(unknown).contains("failed=2"), Results.textOf(unknown));
        assertTrue(Results.textOf(unknown).contains("Unknown tool"), Results.textOf(unknown));
    }

    @Test
    void retryPropagatesTheTopLevelPortToTheInnerTool() throws Exception {
        AtomicBoolean requested = new AtomicBoolean();
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread worker = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
                    String line;
                    while ((line = reader.readLine()) != null && !line.isEmpty()) {
                        if (line.startsWith("GET /health")) {
                            requested.set(true);
                        }
                    }
                    byte[] body = "{\"status\":\"ok\"}".getBytes(StandardCharsets.UTF_8);
                    OutputStream out = socket.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "
                            + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.write(body);
                    out.flush();
                } catch (Exception ignored) {
                    // assertions below fail if the request never arrived
                }
            });
            worker.setDaemon(true);
            worker.start();
            Map<String, Object> result = ToolHandlers.retryTool(Map.of("tool", "fx_health", "attempts", 1,
                    "port", server.getLocalPort()));
            worker.join(5000);
            assertFalse(Boolean.TRUE.equals(result.get("isError")), Results.textOf(result));
            assertTrue(requested.get(), "fx_retry did not call the endpoint on the top-level port");
        }
    }

    @Test
    void waitForTurnsAnUnreachableAppIntoAToolError() throws Exception {
        Map<String, Object> result = ToolHandlers.waitFor(
                Map.of("selector", "#x", "timeoutMs", 0), "http://127.0.0.1:1");
        assertEquals(true, result.get("isError"));
        assertTrue(Results.textOf(result).contains("Timeout after 0 ms"), Results.textOf(result));
    }

    @Test
    void waitForWindowKeepsWaitingWhileTheFxThreadIsBusy() throws Exception {
        String busy = "{\"error\":\"FX thread did not respond within 10000 ms\",\"code\":\"FX_THREAD_TIMEOUT\"}";
        String noToolkit = "{\"error\":\"JavaFX toolkit is not running (yet): Toolkit not initialized\",\"code\":\"TOOLKIT_NOT_RUNNING\"}";
        String windows = "[{\"index\":0,\"type\":\"Stage\",\"title\":\"Main window\"}]";
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread worker = answer(server, List.of(503, 504, 504, 200), List.of(noToolkit, busy, busy, windows));
            Map<String, Object> result = ToolHandlers.waitForWindow(Map.of("title", "main", "timeoutMs", 5000),
                    "http://127.0.0.1:" + server.getLocalPort());
            worker.join(5000);
            assertFalse(Boolean.TRUE.equals(result.get("isError")), Results.textOf(result));
            assertTrue(Results.textOf(result).contains("Main window"), Results.textOf(result));
        }
    }

    @Test
    void waitForWindowReportsABusyFxThreadOnlyAfterItsTimeout() throws Exception {
        String busy = "{\"error\":\"FX thread did not respond within 10000 ms\",\"code\":\"FX_THREAD_TIMEOUT\"}";
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread worker = answer(server, List.of(504), List.of(busy));
            Map<String, Object> result = ToolHandlers.waitForWindow(Map.of("title", "main", "timeoutMs", 0),
                    "http://127.0.0.1:" + server.getLocalPort());
            worker.join(5000);
            assertEquals(true, result.get("isError"));
            assertTrue(Results.textOf(result).contains("Timeout after 0 ms"), Results.textOf(result));
            assertTrue(Results.textOf(result).contains("FX_THREAD_TIMEOUT"), Results.textOf(result));
        }
    }

    @Test
    void waitForWindowStillFailsAtOnceOnOtherEndpointErrors() throws Exception {
        String unauthorized = "{\"error\":\"missing token\",\"code\":\"UNAUTHORIZED\"}";
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread worker = answer(server, List.of(401), List.of(unauthorized));
            assertThrows(HttpFailure.class, () -> ToolHandlers.waitForWindow(Map.of("title", "main", "timeoutMs", 5000),
                    "http://127.0.0.1:" + server.getLocalPort()));
            worker.join(5000);
        }
    }

    @Test
    void aRequestRejectedWithTheStaleTokenIsRepeatedWithTheNewOne() throws Exception {
        String unauthorized = "{\"error\":\"missing or wrong X-FxPilot-Token\",\"code\":\"UNAUTHORIZED\"}";
        String windows = "[{\"index\":0,\"type\":\"Stage\",\"title\":\"Main window\"}]";
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            java.nio.file.Path tokenFile = io.github.dbuedenbender.fxpilot.internal.TokenFiles.file(server.getLocalPort());
            java.nio.file.Files.deleteIfExists(tokenFile);
            List<String> heads = new java.util.concurrent.CopyOnWriteArrayList<>();
            // the app writes its token file while the first request (sent without a token) is still in flight
            Thread worker = answer(server, List.of(401, 200), List.of(unauthorized, windows), heads, () -> {
                try {
                    java.nio.file.Files.createDirectories(tokenFile.getParent());
                    java.nio.file.Files.writeString(tokenFile, "fresh-token");
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            });
            try {
                Map<String, Object> result = ToolHandlers.waitForWindow(Map.of("title", "main", "timeoutMs", 5000),
                        "http://127.0.0.1:" + server.getLocalPort());
                worker.join(5000);
                assertFalse(Boolean.TRUE.equals(result.get("isError")), Results.textOf(result));
                assertEquals(2, heads.size(), heads.toString());
                assertFalse(heads.get(0).contains("X-FxPilot-Token"), heads.get(0));
                assertTrue(heads.get(1).contains("X-FxPilot-Token: fresh-token"), heads.get(1));
            } finally {
                java.nio.file.Files.deleteIfExists(tokenFile);
            }
        }
    }

    @Test
    void aRequestRejectedWithTheCurrentTokenIsNotRepeated() throws Exception {
        String unauthorized = "{\"error\":\"missing or wrong X-FxPilot-Token\",\"code\":\"UNAUTHORIZED\"}";
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            java.nio.file.Files.deleteIfExists(io.github.dbuedenbender.fxpilot.internal.TokenFiles.file(server.getLocalPort()));
            List<String> heads = new java.util.concurrent.CopyOnWriteArrayList<>();
            Thread worker = answer(server, List.of(401, 401), List.of(unauthorized, unauthorized), heads, null);
            assertThrows(HttpFailure.class, () -> ToolHandlers.waitForWindow(Map.of("title", "main", "timeoutMs", 5000),
                    "http://127.0.0.1:" + server.getLocalPort()));
            worker.join(500);
            assertEquals(1, heads.size(), heads.toString());
        }
    }

    @Test
    void aScreenshotRejectedWithTheStaleTokenIsRepeatedWithTheNewOne() throws Exception {
        String unauthorized = "{\"error\":\"missing or wrong X-FxPilot-Token\",\"code\":\"UNAUTHORIZED\"}";
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            java.nio.file.Path tokenFile = io.github.dbuedenbender.fxpilot.internal.TokenFiles.file(server.getLocalPort());
            java.nio.file.Files.deleteIfExists(tokenFile);
            List<String> heads = new java.util.concurrent.CopyOnWriteArrayList<>();
            Thread worker = answer(server, List.of(401, 200), List.of(unauthorized, "png-bytes"), heads, () -> {
                try {
                    java.nio.file.Files.createDirectories(tokenFile.getParent());
                    java.nio.file.Files.writeString(tokenFile, "fresh-token");
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            });
            try {
                byte[] png = ScreenshotTools.capture(Map.of(), "http://127.0.0.1:" + server.getLocalPort());
                assertEquals("png-bytes", new String(png, StandardCharsets.UTF_8));
                worker.join(5000);
                assertEquals(2, heads.size(), heads.toString());
                assertFalse(heads.get(0).contains("X-FxPilot-Token"), heads.get(0));
                assertTrue(heads.get(1).contains("X-FxPilot-Token: fresh-token"), heads.get(1));
            } finally {
                java.nio.file.Files.deleteIfExists(tokenFile);
            }
        }
    }

    @Test
    void aSnapshotOfATableTooSlowToRenderKeepsTheModelValuesAndTheDiffComparesThem() throws Exception {
        String tooSlow = "{\"error\":\"Reading the shown cell text took longer than 5 s\",\"code\":\"TABLE_TOO_SLOW\"}";
        String rows = "{\"columns\":[\"Order\",\"State\"],\"rowCount\":1,\"from\":0,\"to\":0,\"complete\":true,"
                + "\"rows\":[\"1 | UNFINISHED\"],\"cells\":[[\"1\",\"UNFINISHED\"]]}";
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            String base = "http://127.0.0.1:" + server.getLocalPort();
            List<String> heads = new java.util.concurrent.CopyOnWriteArrayList<>();
            Thread worker = answer(server, List.of(422, 200, 200), List.of(tooSlow, rows, rows), heads, null);
            Map<String, Object> a = Map.of("selector", "orders", "action", "rows", "snapshot", "slowTable");
            Map<String, Object> snapshot = Results.asMap(io.github.dbuedenbender.fxpilot.internal.Json.parse(
                    Results.textOf(TableSnapshots.snapshot(a, base))));
            assertEquals(Boolean.TRUE, snapshot.get("raw"));
            assertTrue(String.valueOf(snapshot.get("warning")).contains("model values"));
            Map<String, Object> diff = Results.asMap(io.github.dbuedenbender.fxpilot.internal.Json.parse(Results.textOf(
                    TableSnapshots.diff(Map.of("selector", "orders", "action", "diff", "snapshot", "slowTable"), base))));
            worker.join(5000);
            assertEquals(1L, ((Number) diff.get("unchanged")).longValue());
            assertEquals(3, heads.size(), heads.toString());
            assertTrue(heads.get(0).contains("raw=false"), heads.get(0));
            assertTrue(heads.get(1).contains("raw=true"), heads.get(1));
            assertTrue(heads.get(2).contains("raw=true"), "the diff reads like the snapshot: " + heads.get(2));
        }
    }

    /** Answers one request per connection with the given status codes and JSON bodies, in order. */
    private static Thread answer(ServerSocket server, List<Integer> statuses, List<String> bodies) {
        return answer(server, statuses, bodies, new java.util.ArrayList<>(), null);
    }

    /** Like {@link #answer(ServerSocket, List, List)}; keeps each request head and runs beforeFirstAnswer once. */
    private static Thread answer(ServerSocket server, List<Integer> statuses, List<String> bodies, List<String> heads,
            Runnable beforeFirstAnswer) {
        Thread worker = new Thread(() -> {
            for (int i = 0; i < statuses.size(); i++) {
                try (Socket socket = server.accept()) {
                    BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
                    StringBuilder head = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null && !line.isEmpty()) {
                        head.append(line).append('\n');
                    }
                    OutputStream out = socket.getOutputStream();
                    if (head.indexOf("GET /proof?nonce=") == 0) {
                        // the challenge before a request with a token; the request follows on this connection
                        String nonce = head.substring(17, head.indexOf(" HTTP/"));
                        byte[] proof = ("{\"auth\":\"token\",\"proof\":\"" + EndpointProof.compute("fresh-token",
                                server.getLocalPort(), nonce) + "\"}").getBytes(StandardCharsets.US_ASCII);
                        out.write(("HTTP/1.1 200 X\r\nContent-Length: " + proof.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                        out.write(proof);
                        head.setLength(0);
                        while ((line = reader.readLine()) != null && !line.isEmpty()) {
                            head.append(line).append('\n');
                        }
                    }
                    heads.add(head.toString());
                    if (i == 0 && beforeFirstAnswer != null) {
                        beforeFirstAnswer.run();
                    }
                    byte[] body = bodies.get(i).getBytes(StandardCharsets.UTF_8);
                    out.write(("HTTP/1.1 " + statuses.get(i) + " X\r\nContent-Type: application/json\r\nContent-Length: "
                            + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.write(body);
                    out.flush();
                } catch (Exception ignored) {
                    return; // the assertions of the test fail if an answer is missing
                }
            }
        });
        worker.setDaemon(true);
        worker.start();
        return worker;
    }

    @Test
    void waitTimeoutsAreCappedSoOneCallCannotBlockTheServer() {
        assertEquals(5000L, ToolHandlers.timeoutMs(Map.of()));
        assertEquals(0L, ToolHandlers.timeoutMs(Map.of("timeoutMs", -5)));
        assertEquals(ToolHandlers.MAX_TIMEOUT_MS, ToolHandlers.timeoutMs(Map.of("timeoutMs", Long.MAX_VALUE)));
    }

    @Test
    void selectorAndPickHelpersKeepOnlyPresentArguments() {
        Map<String, Object> source = Map.of("selector", "#x", "within", "#p", "nth", 2, "extra", "v",
                "requireVisible", true, "requireEnabled", false);
        Map<String, Object> selected = ToolHandlers.withSelector(source, "extra", "missing");
        assertEquals("#x", selected.get("selector"));
        assertEquals("#p", selected.get("within"));
        assertEquals(2, selected.get("nth"));
        assertEquals("v", selected.get("extra"));
        assertEquals(true, selected.get("requireVisible"));
        assertEquals(false, selected.get("requireEnabled"));
        assertFalse(selected.containsKey("missing"));

        Map<String, Object> picked = ToolHandlers.pick(source, "selector", "missing");
        assertEquals(Map.of("selector", "#x"), picked);
    }

    @Test
    void actionWrappersValidateUnknownActions() {
        rpcError(() -> ToolHandlers.property(Map.of("action", "gett"), "http://127.0.0.1:1"));
        rpcError(() -> ToolHandlers.clipboard(Map.of("action", "clear"), "http://127.0.0.1:1"));
        rpcError(() -> ToolHandlers.canvas(Map.of("action", "draw"), "http://127.0.0.1:1"));
        rpcError(() -> ToolHandlers.media(Map.of("action", "boom"), "http://127.0.0.1:1"));
    }

    private static void rpcError(Executable executable) {
        assertThrows(RpcError.class, executable);
    }
}
