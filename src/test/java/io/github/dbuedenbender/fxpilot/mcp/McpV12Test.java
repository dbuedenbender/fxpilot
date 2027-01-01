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
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** The MCP side of 1.2.0 without a running app: concurrency, replay checks, sensitive text, retry and policy. */
class McpV12Test {

    @TempDir
    Path work;

    @AfterEach
    void restoreDefaults() throws Exception {
        ToolCatalog.configure(ToolCatalog.Profile.STANDARD, true);
        ToolCatalog.configureExec(true);
        if (Recorder.isRecording()) {
            Recorder.stopRecording(Map.of());
        }
    }

    // ---- concurrency

    @Test
    void gateAdmitsInOrderAndLetsReadsShare() throws Exception {
        FxPilotMcpServer.Gate gate = new FxPilotMcpServer.Gate();
        FxPilotMcpServer.Gate.Ticket read1 = gate.ticket(true);
        FxPilotMcpServer.Gate.Ticket read2 = gate.ticket(true);
        FxPilotMcpServer.Gate.Ticket write = gate.ticket(false);
        FxPilotMcpServer.Gate.Ticket read3 = gate.ticket(true);
        gate.enter(read1);
        gate.enter(read2); // reads share the gate
        List<String> order = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch done = new CountDownLatch(2);
        Thread late = new Thread(() -> enter(gate, read3, "read3", order, done));
        late.start();
        Thread.sleep(150);
        Thread writer = new Thread(() -> enter(gate, write, "write", order, done));
        writer.start();
        Thread.sleep(150);
        assertTrue(order.isEmpty(), "the write waits for the reads, the later read waits for the write: " + order);
        gate.release(read1);
        gate.release(read2);
        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertEquals(List.of("write", "read3"), order, "a read never overtakes an earlier write");
        gate.release(read3);
        gate.release(read3); // a second release does nothing
        assertTrue(gate.idle());
    }

    private static void enter(FxPilotMcpServer.Gate gate, FxPilotMcpServer.Gate.Ticket t, String name,
            List<String> order, CountDownLatch done) {
        try {
            gate.enter(t);
            order.add(name);
            if (!t.read) {
                Thread.sleep(100);
                gate.release(t);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            done.countDown();
        }
    }

    @Test
    void releasedTicketGivesUpItsPlace() throws Exception {
        FxPilotMcpServer.Gate gate = new FxPilotMcpServer.Gate();
        FxPilotMcpServer.Gate.Ticket cancelled = gate.ticket(false);
        FxPilotMcpServer.Gate.Ticket next = gate.ticket(false);
        gate.release(cancelled); // cancelled before its task ran
        gate.enter(next);
        gate.release(next);
        assertThrows(InterruptedException.class, () -> gate.enter(cancelled), "a released ticket cannot enter");
        assertTrue(gate.idle());
    }

    @Test
    void cancelWaitingDoesNotReleaseAnEnteredTicket() throws Exception {
        FxPilotMcpServer.Gate gate = new FxPilotMcpServer.Gate();
        FxPilotMcpServer.Gate.Ticket running = gate.ticket(false);
        FxPilotMcpServer.Gate.Ticket next = gate.ticket(false);
        gate.enter(running);
        gate.cancelWaiting(running);
        assertFalse(gate.idle(), "an entered ticket must keep the gate until its finally releases it");
        Thread waiter = new Thread(() -> {
            try {
                gate.enter(next);
            } catch (InterruptedException ignored) {
                // not expected in this test
            }
        });
        waiter.start();
        Thread.sleep(100);
        assertTrue(waiter.isAlive(), "the next writer must still wait for the entered ticket");
        gate.release(running);
        waiter.join(5000);
        gate.release(next);
        assertTrue(gate.idle());
    }

    @Test
    void onlyReadToolsOutsideARecordingMayOverlap() throws Exception {
        assertTrue(FxPilotMcpServer.readOnlyRequest(call("fx_get_view")));
        assertTrue(FxPilotMcpServer.readOnlyRequest(Map.of("method", "ping")));
        assertFalse(FxPilotMcpServer.readOnlyRequest(call("fx_click")));
        assertFalse(FxPilotMcpServer.readOnlyRequest(call("fx_nope")));
        assertFalse(FxPilotMcpServer.readOnlyRequest(Map.of("method", "initialize")));
        assertFalse(FxPilotMcpServer.readOnlyRequest(Map.of("method", "tools/call", "params", Map.of("name", 5))));
        assertFalse(FxPilotMcpServer.readOnlyRequest("text"));
        Recorder.startRecording(Map.of());
        assertFalse(FxPilotMcpServer.readOnlyRequest(call("fx_assert")), "fx_assert records itself");
        assertFalse(FxPilotMcpServer.readOnlyRequest(call("fx_get_view")));
    }

    private static Map<String, Object> call(String tool) {
        return Map.of("method", "tools/call", "params", Map.of("name", tool));
    }

    @Test
    void readOnlyCallsRunInParallel() throws Exception {
        // nothing listens on port 1: each fx_wait_for polls for its whole timeout
        String wait = "{\"jsonrpc\":\"2.0\",\"id\":%d,\"method\":\"tools/call\",\"params\":{\"name\":\"fx_wait_for\","
                + "\"arguments\":{\"selector\":\"x\",\"timeoutMs\":%d,\"port\":1}}}\n";
        String input = String.format(wait, 1, 1500) + String.format(wait, 2, 1500) + String.format(wait, 3, 200)
                + "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"ping\"}\n";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        long started = System.nanoTime();
        try (BufferedReader in = new BufferedReader(new StringReader(input));
             PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8)) {
            FxPilotMcpServer.serve(in, out);
        }
        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        assertTrue(ms < 2900, "two 1.5 s waits overlapped, took " + ms + " ms");
        BufferedReader replies = new BufferedReader(new InputStreamReader(
                new ByteArrayInputStream(bytes.toByteArray()), StandardCharsets.UTF_8));
        java.util.Set<Object> ids = new java.util.TreeSet<>();
        for (int i = 0; i < 4; i++) {
            ids.add(((Map<?, ?>) Json.parse(replies.readLine())).get("id"));
        }
        assertEquals(java.util.Set.of(1L, 2L, 3L, 4L), ids);
        assertNull(replies.readLine());
    }

    // ---- replay

    @Test
    void recordedPlansCarryThePlanVersion() throws Exception {
        Recorder.startRecording(Map.of("name", "v"));
        Map<?, ?> plan = (Map<?, ?>) Json.parse(Results.textOf(Recorder.stopRecording(Map.of())));
        assertEquals((long) Recorder.PLAN_VERSION, plan.get("planVersion"));
    }

    @Test
    void unsupportedPlanVersionIsRejected() throws Exception {
        Map<String, Object> r = Recorder.replay(Map.of("file", write("v9.json", "{\"planVersion\":9,\"steps\":[]}")));
        assertEquals(true, r.get("isError"));
        assertTrue(Results.textOf(r).contains("unsupported planVersion 9"), Results.textOf(r));
        assertEquals("FAIL", structured(r).get("status"));
        assertFalse(isError(Recorder.replay(Map.of("file", write("v1.json",
                "{\"planVersion\":1,\"steps\":[{\"tool\":\"fx_click\"}]}"), "dryRun", true))));
    }

    @Test
    void unknownVariablesFailBeforeTheFirstStep() throws Exception {
        String plan = write("vars.json", "{\"steps\":[{\"tool\":\"fx_set_text\",\"args\":{\"selector\":\"a\","
                + "\"text\":\"${customer} ${order}\"}},{\"tool\":\"fx_batch\",\"args\":{\"calls\":[{\"tool\":\"fx_click\","
                + "\"args\":{\"selector\":\"${button}\"}}]}}]}");
        Map<String, Object> r = Recorder.replay(Map.of("file", plan, "port", 1, "variables", Map.of("customer", "x")));
        assertEquals(true, r.get("isError"));
        assertTrue(Results.textOf(r).contains("without a value: order, button"), Results.textOf(r));
        assertFalse(Results.textOf(r).contains("step 1"), "no step ran: " + Results.textOf(r));
    }

    @Test
    void dryRunAndListStepsTouchNothing() throws Exception {
        String plan = write("dry.json", "{\"steps\":[{\"tool\":\"fx_click\",\"args\":{\"selector\":\"okButton\"}},"
                + "{\"tool\":\"fx_set_text\",\"args\":{\"selector\":\"name\",\"text\":\"${who}\"}}]}");
        // port 1 has no app: a real replay would fail at step 1
        Map<String, Object> dry = Recorder.replay(Map.of("file", plan, "port", 1, "dryRun", true,
                "variables", Map.of("who", "me")));
        assertFalse(isError(dry), Results.textOf(dry));
        assertTrue(Results.textOf(dry).contains("2 step(s), variables OK"), Results.textOf(dry));
        assertEquals(true, structured(dry).get("dryRun"));

        Map<String, Object> list = Recorder.replay(Map.of("file", plan, "listSteps", true, "variables", Map.of("who", "me")));
        assertEquals("1 fx_click okButton\n2 fx_set_text name\n", Results.textOf(list));
        assertEquals(2, structured(list).get("steps"));

        assertEquals(0, Recorder.replayMain(new String[] {"--replay", plan, "--dry-run", "--var", "who=me"}));
        assertEquals(0, Recorder.replayMain(new String[] {"--replay", plan, "--list-steps", "--var", "who=me"}));
        assertEquals(1, Recorder.replayMain(new String[] {"--replay", plan, "--dry-run"}), "missing variable");
    }

    @Test
    void replayReportsStructuredResults() throws Exception {
        Map<String, Object> r = Recorder.replay(Map.of("file", write("fail.json",
                "{\"steps\":[{\"tool\":\"fx_click\",\"args\":{\"selector\":\"x\"}}]}"), "port", 1, "delayMs", 0));
        assertEquals(true, r.get("isError"));
        Map<?, ?> s = structured(r);
        assertEquals("FAIL", s.get("status"));
        assertEquals(1, s.get("failed"));
        Map<?, ?> failure = (Map<?, ?>) ((List<?>) s.get("failures")).get(0);
        assertEquals("fx_click", failure.get("tool"));
        assertEquals(1, failure.get("step"));
    }

    // ---- recording of secrets

    @Test
    void sensitiveTextIsRecordedAsAVariable() throws Exception {
        Recorder.startRecording(Map.of());
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", "pinField");
        args.put("text", "4711");
        args.put("sensitive", true);
        Recorder.recordStep("fx_set_text", args, Results.text("{\"status\":\"done\"}"));
        Recorder.recordStep("fx_type", Map.of("selector", "pinField", "text", "0815", "sensitive", true),
                Results.text("{}"));
        Recorder.recordStep("fx_set_text", Map.of("selector", "name", "text", "visible"), Results.text("{}"));
        String json = Results.textOf(Recorder.stopRecording(Map.of()));
        assertFalse(json.contains("4711") || json.contains("0815"), json);
        assertTrue(json.contains("\"text\":\"${password}\""), json);
        assertTrue(json.contains("\"text\":\"${password2}\""), json);
        assertTrue(json.contains("\"text\":\"visible\""), json);
        assertTrue(json.contains("\"secrets\":[\"password\",\"password2\"]"), json);
    }

    @Test
    void pendingActionsNeverRecordPasswordOrTextInClear() throws Exception {
        Recorder.startRecording(Map.of());
        Recorder.recordStep("fx_set_text", Map.of("selector", "password", "text", "s3cret-pending"),
                Results.text("{\"status\":\"pending\",\"pendingReason\":\"modal-dialog\"}"));
        Recorder.recordStep("fx_type", Map.of("selector", "password", "text", "s3cret-typed"),
                Results.text("{\"status\":\"pending\",\"node\":{\"ref\":\"VBox[0]/PasswordField[0]\",\"redacted\":true}}"));
        Recorder.recordStep("fx_exec", Map.of("op", "textAction",
                        "args", Map.of("selector", "password", "action", "replace", "value", "s3cret-exec")),
                Results.text("{\"status\":\"pending\"}"));
        String json = Results.textOf(Recorder.stopRecording(Map.of()));
        assertFalse(json.contains("s3cret"), json);
        assertTrue(json.contains("\"secrets\":["), json);
    }

    @Test
    void failedStopKeepsTheRecordingForRetry() throws Exception {
        ToolCatalog.configure(ToolCatalog.Profile.ALL, false);
        Recorder.startRecording(Map.of());
        Recorder.recordStep("fx_click", Map.of("selector", "okButton"), Results.text("{\"status\":\"done\"}"));
        Path outside = work.resolve("outside-plan.json");
        assertThrows(ToolError.class, () -> Recorder.stopRecording(Map.of("file", outside.toString())));
        assertTrue(Recorder.isRecording(), "the failed stop must not discard the recording");
        String json = Results.textOf(Recorder.stopRecording(Map.of()));
        assertTrue(json.contains("fx_click"), json);
        assertFalse(Recorder.isRecording());
    }

    @Test
    void replayRejectsMalformedStepsEvenInDryRun() throws Exception {
        String plan = write("bad-dry.json", "{\"steps\":[1]}");
        assertThrows(RpcError.class, () -> Recorder.replay(Map.of("file", plan, "dryRun", true)));
        assertThrows(RpcError.class, () -> Recorder.replay(Map.of("file", plan, "listSteps", true)));
    }

    @Test
    void replayChecksTheToolProfile() throws Exception {
        ToolCatalog.configure(ToolCatalog.Profile.CORE, true);
        String plan = write("profile.json", "{\"steps\":[{\"tool\":\"fx_robot_click\",\"args\":{\"x\":1,\"y\":1}}]}");
        Map<String, Object> result = Recorder.replay(Map.of("file", plan, "port", 1, "delayMs", 0));
        assertEquals(true, result.get("isError"));
        assertTrue(Results.textOf(result).contains("not enabled"), Results.textOf(result));
        assertTrue(Results.textOf(result).contains("FXPILOT_TOOLS"), Results.textOf(result));
    }

    @Test
    void mcpRejectsNonBooleanBooleanArguments() throws Exception {
        ToolCatalog.configure(ToolCatalog.Profile.ALL, true);
        Map<String, Object> result = ToolCatalog.invoke("fx_set_text",
                Map.of("selector", "pin", "text", "secret", "sensitive", "true"), "http://127.0.0.1:1");
        assertEquals(true, result.get("isError"));
        assertTrue(Results.textOf(result).contains("INVALID_VALUE"), Results.textOf(result));
    }

    // ---- retry

    @Test
    void retryKnowsWhichErrorsProveNothingHappened() {
        assertTrue(ToolHandlers.nothingHappened("NODE_NOT_FOUND: No node matches x"));
        assertTrue(ToolHandlers.nothingHappened("Cannot reach the app at http://127.0.0.1:1"));
        assertFalse(ToolHandlers.nothingHappened("FX_THREAD_TIMEOUT: the action did not finish"));
        assertFalse(ToolHandlers.nothingHappened("ACTION_FAILED: handler threw"));
        assertFalse(ToolHandlers.nothingHappened("no code at all"));
    }

    @Test
    void retryRepeatsUnreachableActionsButNotForeignErrors() throws Exception {
        long started = System.nanoTime();
        Map<String, Object> r = ToolHandlers.retryTool(Map.of("tool", "fx_click", "attempts", 3, "delayMs", 0,
                "args", Map.of("selector", "x", "port", 1)));
        assertEquals(true, r.get("isError"));
        assertFalse(Results.textOf(r).contains("fx_retry stopped"), "the app was not reachable, so nothing happened");
        assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(20));
        assertThrows(RpcError.class, () -> ToolHandlers.retryTool(Map.of("tool", "fx_retry")));
    }

    @Test
    void theStatusOfAPendingActionIsNotRecorded() throws Exception {
        // its id exists only in this run of the application, so a replayed step could only fail
        Recorder.startRecording(Map.of("name", "status"));
        Recorder.recordStep("fx_exec", Map.of("op", "actionStatus", "args", Map.of("actionId", "x-1")), Results.text("{}"));
        Recorder.recordStep("fx_exec", Map.of("op", "focus", "args", Map.of("selector", "okButton")), Results.text("{}"));
        String json = Results.textOf(Recorder.stopRecording(Map.of()));
        assertFalse(json.contains("actionStatus"), json);
        assertTrue(json.contains("focus"), json);
    }

    // ---- fx_exec opt-out and policy

    @Test
    void theInstructionsNameTheStatusOfAPendingActionWhileExecIsOn() {
        assertTrue(FxPilotMcpServer.instructions().contains("fx_exec op=actionStatus"));
    }

    @Test
    void execCanBeSwitchedOff() throws Exception {
        ToolCatalog.configureExec(false);
        assertTrue(ToolCatalog.list().stream().noneMatch(t -> "fx_exec".equals(((Map<?, ?>) t).get("name"))));
        Map<String, Object> r = ToolCatalog.callTool("fx_exec", Map.of("op", "idle", "port", 1));
        assertEquals(true, r.get("isError"));
        assertTrue(Results.textOf(r).contains("FXPILOT_EXEC=false"), Results.textOf(r));
        assertNotNull(ToolCatalog.dangerousBlocked("fx_exec", Map.of()));
        assertTrue(FxPilotMcpServer.instructions().contains("fx_exec is disabled"));
        assertFalse(FxPilotMcpServer.instructions().contains("actionStatus"));
        assertTrue(FxPilotMcpServer.instructions().contains("failedActions"));
        ToolCatalog.configure(ToolCatalog.Profile.CORE, true);
        assertTrue(Results.textOf(ToolCatalog.callTool("fx_tab", Map.of("port", 1))).endsWith("use FXPILOT_TOOLS=all"));
        ToolCatalog.configure(ToolCatalog.Profile.ALL, true);
        assertTrue(FxPilotMcpServer.instructions().contains("fx_exec is disabled"));
    }

    @Test
    void endpointErrorDetailsReachTheAgent() {
        HttpFailure f = EndpointClient.failure(409, "{\"error\":\"2 nodes match\",\"code\":\"NODE_AMBIGUOUS\","
                + "\"details\":{\"candidates\":[{\"uid\":\"n1\"}]}}");
        assertEquals("NODE_AMBIGUOUS", f.code);
        assertTrue(f.getMessage().startsWith("NODE_AMBIGUOUS: 2 nodes match\ndetails: "), f.getMessage());
        assertTrue(f.getMessage().contains("\"uid\":\"n1\""), f.getMessage());
        assertEquals("NODE_NOT_FOUND: x", EndpointClient.failure(404,
                "{\"error\":\"x\",\"code\":\"NODE_NOT_FOUND\",\"details\":{}}").getMessage());
    }

    @Test
    void tableSnapshotsCompareByIndexOrKey() {
        TableSnapshots.Snapshot before = new TableSnapshots.Snapshot(List.of("Order", "State"),
                List.of(List.of("1", "new"), List.of("2", "new"), List.of("3", "new")));
        TableSnapshots.Snapshot after = new TableSnapshots.Snapshot(List.of("Order", "State"),
                List.of(List.of("3", "new"), List.of("1", "done"), List.of("4", "new")));
        Map<String, Object> byKey = TableSnapshots.compare(before, after, "Order", "s");
        assertEquals(1, ((List<?>) byKey.get("added")).size());
        assertEquals(1, ((List<?>) byKey.get("removed")).size());
        assertEquals(1, byKey.get("unchanged"), "row 3 moved but did not change");
        assertEquals("{\"key\":\"1\",\"cells\":{\"State\":{\"before\":\"new\",\"after\":\"done\"}}}",
                Json.write(((List<?>) byKey.get("changed")).get(0)));

        Map<String, Object> byIndex = TableSnapshots.compare(before, after, null, "s");
        assertEquals(3, ((List<?>) byIndex.get("changed")).size(), "by index every row looks changed");

        TableSnapshots.Snapshot renamed = new TableSnapshots.Snapshot(List.of("Id", "State"), List.of(List.of("1", "x"),
                List.of("1", "y")));
        Map<String, Object> columns = TableSnapshots.compare(before, renamed, null, "s");
        assertEquals(true, columns.get("columnsChanged"));
        assertEquals(1, ((List<?>) columns.get("removed")).size());
        assertThrows(ToolError.class, () -> TableSnapshots.compare(before, renamed, "Order", "s"));
        Map<String, Object> duplicate = TableSnapshots.compare(renamed, renamed, "Id", "s");
        assertTrue(String.valueOf(duplicate.get("warning")).contains("not unique"));
    }

    // ---- helpers

    private String write(String name, String json) throws Exception {
        Path path = work.resolve(name);
        Files.writeString(path, json, StandardCharsets.UTF_8);
        return path.toString();
    }

    private static boolean isError(Map<String, Object> r) {
        return Boolean.TRUE.equals(r.get("isError"));
    }

    private static Map<?, ?> structured(Map<String, Object> r) {
        return (Map<?, ?>) r.get("structuredContent");
    }
}
