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

import io.github.dbuedenbender.fxpilot.internal.Json;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** When and in which form the stdio server answers, and what its instructions and schemas promise. */
class McpServerRepliesTest {

    @AfterEach
    void restoreDefaults() {
        ToolCatalog.configure(ToolCatalog.Profile.STANDARD, true);
    }

    /** A running server with a client side to write to and read from. */
    private static final class Session implements AutoCloseable {
        private final PipedOutputStream client = new PipedOutputStream();
        private final BufferedReader replies;

        Session() throws Exception {
            BufferedReader in = new BufferedReader(new InputStreamReader(new PipedInputStream(client, 65536),
                    StandardCharsets.UTF_8));
            PipedOutputStream serverOut = new PipedOutputStream();
            replies = new BufferedReader(new InputStreamReader(new PipedInputStream(serverOut, 1 << 20),
                    StandardCharsets.UTF_8));
            PrintStream out = new PrintStream(serverOut, true, StandardCharsets.UTF_8);
            Thread server = new Thread(() -> {
                try {
                    FxPilotMcpServer.serve(in, out);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            server.setDaemon(true);
            server.start();
        }

        void send(String line) throws Exception {
            client.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            client.flush();
        }

        Object reply() throws Exception {
            return Json.parse(replies.readLine());
        }

        Object id() throws Exception {
            return ((Map<?, ?>) reply()).get("id");
        }

        @Override
        public void close() throws IOException {
            client.close(); // EOF ends the server
        }
    }

    private static String call(int id, String tool, String args) {
        return "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"method\":\"tools/call\",\"params\":{\"name\":\"" + tool
                + "\",\"arguments\":" + args + "}}";
    }

    private static final String PING = "{\"jsonrpc\":\"2.0\",\"id\":99,\"method\":\"ping\"}";

    @Test
    void pingIsAnsweredWhileAnActionRunsAndActionsKeepTheirOrder() throws Exception {
        try (FakeEndpoint app = new FakeEndpoint(r -> {
            if (r.contains("selector=slow")) {
                sleep(1500);
            }
            return FakeEndpoint.ok("{}");
        }); Session session = new Session()) {
            session.send(call(1, "fx_click", "{\"selector\":\"slow\",\"port\":" + app.port() + "}"));
            session.send(call(2, "fx_click", "{\"selector\":\"fast\",\"port\":" + app.port() + "}"));
            long started = System.nanoTime();
            session.send(PING);
            assertEquals(99L, session.id());
            assertTrue(System.nanoTime() - started < TimeUnit.MILLISECONDS.toNanos(1200), "ping waited for the action");
            assertEquals(1L, session.id());
            assertEquals(2L, session.id());
            assertTrue(app.requests.get(0).contains("selector=slow"), app.requests.toString());
        }
    }

    @Test
    void aFastReadIsAnsweredBeforeASlowerEarlierOne() throws Exception {
        try (Session session = new Session()) {
            session.send(call(1, "fx_wait_for", "{\"selector\":\"x\",\"timeoutMs\":1500,\"port\":1}"));
            session.send("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}");
            assertEquals(2L, session.id());
            assertEquals(1L, session.id());
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void batchesAreAnsweredWithOneArrayInTheProtocolThatHasThem() throws Exception {
        String batch = "[" + PING + ",{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"},"
                + "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"nope\"},7,"
                + call(6, "fx_wait_for", "{\"selector\":\"x\",\"timeoutMs\":60000,\"port\":1}") + ","
                + "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\",\"params\":{\"requestId\":6}}]";
        try (Session session = new Session()) {
            session.send("{\"jsonrpc\":\"2.0\",\"id\":0,\"method\":\"initialize\","
                    + "\"params\":{\"protocolVersion\":\"2025-03-26\"}}");
            assertEquals(0L, session.id());
            session.send(batch);
            List<?> replies = (List<?>) session.reply();
            assertEquals(3, replies.size(), Json.write(replies));
            assertEquals(99L, ((Map<?, ?>) replies.get(0)).get("id"));
            assertEquals(5L, ((Map<?, ?>) replies.get(1)).get("id"));
            assertTrue(Json.write(replies.get(2)).contains("-32600"), Json.write(replies));
            session.send("[{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}]"); // no reply
            session.send("[]");
            assertTrue(Json.write(session.reply()).contains("-32600"), "an empty batch is one invalid request");
        }
        try (Session session = new Session()) {
            session.send("{\"jsonrpc\":\"2.0\",\"id\":0,\"method\":\"initialize\","
                    + "\"params\":{\"protocolVersion\":\"2025-06-18\"}}");
            assertEquals(0L, session.id());
            session.send("[" + PING + "]");
            assertTrue(Json.write(session.reply()).contains("-32600"), "2025-06-18 removed batches");
        }
    }

    @Test
    void invalidToolArgumentsAreToolErrorsTheModelCanCorrect() throws Exception {
        for (Map.Entry<String, Map<String, Object>> c : Map.<String, Map<String, Object>>of(
                "fx_assert", Map.of(), "fx_batch", Map.of("calls", "x"), "fx_table", Map.of("action", "nope"),
                "fx_click", Map.of("selector", "x", "port", 70000), "fx_replay", Map.of()).entrySet()) {
            Map<?, ?> r = (Map<?, ?>) FxPilotMcpServer.dispatch("tools/call",
                    Map.of("name", c.getKey(), "arguments", c.getValue()));
            assertEquals(true, r.get("isError"), c.getKey());
        }
    }

    @Test
    void everyArrayInASchemaDescribesItsItems() {
        int arrays = 0;
        for (ToolCatalog.Entry e : ToolCatalog.entries()) {
            arrays += checkArrays(e.name, e.definition.get("inputSchema"));
        }
        assertTrue(arrays > 0, "fx_batch.calls is an array");
    }

    private static int checkArrays(String where, Object schema) {
        int arrays = 0;
        if (schema instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) schema;
            if ("array".equals(m.get("type"))) {
                arrays++;
                assertTrue(m.get("items") instanceof Map && ((Map<?, ?>) m.get("items")).get("type") != null,
                        where + " is an array without items");
            }
            for (Map.Entry<?, ?> e : m.entrySet()) {
                arrays += checkArrays(where + "." + e.getKey(), e.getValue());
            }
        }
        return arrays;
    }

    @Test
    void instructionsRecommendOnlyListedTools() {
        for (int i = 0; i < 6; i++) {
            boolean dangerous = i < 3;
            if (i % 3 == 0) {
                ToolCatalog.configureDefault(dangerous);
            } else {
                ToolCatalog.configure(i % 3 == 1 ? ToolCatalog.Profile.STANDARD : ToolCatalog.Profile.ALL, dangerous);
            }
            String text = FxPilotMcpServer.instructions().split(" This session offers ")[0];
            Set<String> hidden = new HashSet<>();
            Matcher m = Pattern.compile("fx_[a-z_]+").matcher(text);
            while (m.find()) {
                if (!ToolPolicy.listed(ToolCatalog.entry(m.group()))) {
                    hidden.add(m.group());
                }
            }
            assertEquals(Set.of(), hidden, "profile " + ToolCatalog.profile() + ", dangerous=" + dangerous);
            assertFalse(text.contains(", ,") || text.contains("with  "), text);
        }
    }

    @Test
    void pingIsAnsweredWhileARecordingLooksUpAStableSelector() throws Exception {
        try (FakeEndpoint app = new FakeEndpoint(r -> {
            if (r.startsWith("GET /node")) {
                sleep(1500);
            }
            return FakeEndpoint.ok("{}");
        }); Session session = new Session()) {
            session.send(call(1, "fx_record_start", "{}"));
            assertEquals(1L, session.id());
            session.send(call(2, "fx_click", "{\"selector\":\"uid=n1\",\"port\":" + app.port() + "}"));
            while (app.count("GET /node") == 0) {
                sleep(10);
            }
            long started = System.nanoTime();
            session.send(call(3, "fx_list_windows", "{\"port\":" + app.port() + "}"));
            session.send(PING);
            assertEquals(99L, session.id());
            assertTrue(System.nanoTime() - started < TimeUnit.MILLISECONDS.toNanos(1200), "ping waited for the lookup");
        } finally {
            ToolCatalog.callTool("fx_record_discard", new java.util.LinkedHashMap<>());
        }
    }
}
