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

import io.github.dbuedenbender.fxpilot.FxPilotServer;
import io.github.dbuedenbender.fxpilot.TestEndpoint;
import io.github.dbuedenbender.fxpilot.TestUi;
import io.github.dbuedenbender.fxpilot.internal.Json;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** MCP tools for human-interaction recording against the real endpoint and the headless fixture UI. */
class HumanRecorderMcpTest {

    @TempDir
    Path tokenDir;

    @TempDir
    Path work;

    private int port;

    @BeforeEach
    void start() throws Exception {
        System.setProperty("fxpilot.tokenDir", tokenDir.toString());
        TestUi.show();
        FxPilotServer.start(0, "auto");
        port = TestEndpoint.port();
        assertTrue(Files.exists(tokenDir.resolve(port + ".token")));
    }

    @AfterEach
    void stop() throws Exception {
        if (Recorder.isRecording()) {
            Recorder.stopRecording(Map.of());
        }
        FxPilotServer.stop();
        System.clearProperty("fxpilot.tokenDir");
        ToolCatalog.configure(ToolCatalog.Profile.STANDARD, true);
    }

    private Map<String, Object> call(String tool, Object... kv) throws Exception {
        Map<String, Object> args = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            args.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        args.put("port", port);
        return ToolCatalog.callTool(tool, args);
    }

    private String ok(String tool, Object... kv) throws Exception {
        Map<String, Object> result = call(tool, kv);
        assertFalse(Boolean.TRUE.equals(result.get("isError")), tool + ": " + Results.textOf(result));
        return Results.textOf(result);
    }

    private static Map<String, Object> asMap(Object value) {
        if (value instanceof String) {
            value = Json.parse((String) value);
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) value;
        return map;
    }

    private static List<?> stepsOf(String planJson) {
        return (List<?>) asMap(planJson).get("steps");
    }

    @Test
    void userRecordingReplaysThroughMcpAndCliWithRedactedPassword() throws Exception {
        Path plan = work.resolve("user-plan.json");
        ok("fx_record_start", "name", "user-flow", "source", "user");
        TestEndpoint.setText("nameField", "Sam", "Sample Inc.");
        TestEndpoint.setText("password", "hunter2");
        TestEndpoint.click("okButton");
        String stopped = ok("fx_record_stop", "file", plan.toString());

        String json = Files.readString(plan);
        assertFalse(json.contains("hunter2"), json);
        assertTrue(json.contains("\"source\":\"user\""), json);
        assertTrue(json.contains("\"secrets\":[\"password\"]"), json);
        assertTrue(json.contains("Sample Inc."), json);
        assertTrue(stopped.contains("${password}"), stopped);
        assertFalse(Recorder.isRecording());
        List<Object> tools = new ArrayList<>();
        for (Object step : stepsOf(json)) {
            tools.add(((Map<?, ?>) step).get("tool"));
        }
        assertEquals(List.of("fx_set_text", "fx_set_text", "fx_click"), tools);

        TestUi.show();
        assertEquals("", TestEndpoint.text("status"));
        Map<String, Object> missing = call("fx_replay", "file", plan.toString(), "delayMs", 0);
        assertEquals(true, missing.get("isError"));
        assertTrue(Results.textOf(missing).contains("needs the password variable(s) password"),
                Results.textOf(missing));
        assertEquals("", TestEndpoint.text("status"), "nothing ran without the password variable");

        String replay = ok("fx_replay", "file", plan.toString(), "delayMs", 0,
                "variables", Map.of("password", "pw-replay"));
        assertTrue(replay.contains("status=PASS"), replay);
        assertEquals("Saved Sample Inc.", TestEndpoint.text("status"));
        assertEquals("pw-replay", TestEndpoint.text("password"));

        TestUi.show();
        int code = Recorder.replayMain(new String[]{"--replay", plan.toString(), "--port", String.valueOf(port),
                "--delay", "0", "--var", "password=cli-pw"});
        assertEquals(0, code);
        assertEquals("Saved Sample Inc.", TestEndpoint.text("status"));
        assertEquals("cli-pw", TestEndpoint.text("password"));
    }

    @Test
    void menuButtonEntryRecordsAndReplaysThroughClickMenu() throws Exception {
        Path plan = work.resolve("menu.json");
        ok("fx_record_start", "source", "user");
        TestEndpoint.fireMenuButtonItem("actionsMenu", "Nuke");
        ok("fx_record_stop", "file", plan.toString());
        String json = Files.readString(plan);
        assertTrue(json.contains("\"fx_click_menu\""), json);
        assertTrue(json.contains("\"selector\":\"actionsMenu\""), json);
        assertTrue(json.contains("\"path\":\"Nuke\""), json);
        assertFalse(json.contains("\"skipped\""), json);

        TestUi.show();
        assertEquals("", TestEndpoint.text("status"));
        String replay = ok("fx_replay", "file", plan.toString(), "delayMs", 0);
        assertTrue(replay.contains("status=PASS"), replay);
        assertEquals("nuked", TestEndpoint.text("status"));
    }

    @Test
    void multiSelectionRecordsAndReplaysThroughSelectionTool() throws Exception {
        Path plan = work.resolve("multi.json");
        ok("fx_record_start", "source", "user");
        TestEndpoint.setSelection("list", 1, 2);
        TestEndpoint.setSelection("customers", 0, 2);
        TestEndpoint.clearSelection("list");
        ok("fx_record_stop", "file", plan.toString());
        String json = Files.readString(plan);
        assertTrue(json.contains("\"tool\":\"fx_selection\""), json);
        assertTrue(json.contains("\"indices\":\"1,2\""), json);
        assertTrue(json.contains("\"indices\":\"0,2\""), json);
        assertTrue(json.contains("\"action\":\"clear\""), json);

        TestUi.show();
        String replay = ok("fx_replay", "file", plan.toString(), "delayMs", 0);
        assertTrue(replay.contains("status=PASS"), replay);
        assertEquals(List.of(), TestEndpoint.selectedIndices("list"));
        assertEquals(List.of(0, 2), TestEndpoint.selectedIndices("customers"));
    }

    @Test
    void canvasDragReportsCoordinateFallbackWarning() throws Exception {
        Path plan = work.resolve("drag.json");
        ok("fx_record_start", "source", "user");
        TestEndpoint.dragOnCanvas("canvas");
        String stopped = ok("fx_record_stop", "file", plan.toString());
        String json = Files.readString(plan);
        assertTrue(json.contains("\"fx_robot_drag\""), json);
        assertTrue(json.contains("\"warnings\""), json);
        assertTrue(stopped.contains("Warnings 1 best-effort action(s)"), stopped);
    }

    @Test
    void pauseResumeAndDiscardWorkInBothModesAndRejectInvalidSources() throws Exception {
        ok("fx_record_start", "name", "ctl", "source", "user");
        TestEndpoint.click("okButton");
        assertTrue(ok("fx_record_pause").toLowerCase(java.util.Locale.ROOT).contains("paused"));
        TestEndpoint.click("deleteAll");
        assertTrue(ok("fx_record_resume").toLowerCase(java.util.Locale.ROOT).contains("resumed"));
        TestEndpoint.click("dupA");
        String userPlan = ok("fx_record_stop");
        List<?> userSteps = stepsOf(userPlan);
        assertEquals(2, userSteps.size(), userPlan);
        assertEquals("okButton", asMap(((Map<?, ?>) userSteps.get(0)).get("args")).get("selector"));
        assertEquals("dupA", asMap(((Map<?, ?>) userSteps.get(1)).get("args")).get("selector"));
        assertFalse(userPlan.contains("deleteAll"), "paused click was not recorded: " + userPlan);
        assertTrue(userPlan.contains("\"planVersion\":1"), userPlan);

        ok("fx_record_start", "source", "user");
        TestEndpoint.click("okButton");
        assertTrue(ok("fx_record_discard").contains("1"));
        assertTrue(Results.textOf(call("fx_record_stop")).contains("Not recording"));
        assertTrue(Results.textOf(call("fx_record_pause")).contains("Not recording"));
        assertTrue(Results.textOf(call("fx_record_resume")).contains("Not recording"));
        assertTrue(Results.textOf(call("fx_record_discard")).contains("Not recording"));

        ok("fx_record_start");
        ok("fx_set_text", "selector", "nameField", "text", "first");
        assertTrue(Results.textOf(call("fx_record_pause")).contains("paused"));
        ok("fx_set_text", "selector", "nameField", "text", "ignored");
        assertTrue(Results.textOf(call("fx_record_resume")).contains("resumed"));
        ok("fx_click", "selector", "okButton");
        String agentPlan = ok("fx_record_stop");
        List<?> agentSteps = stepsOf(agentPlan);
        assertEquals(2, agentSteps.size(), agentPlan);
        assertFalse(agentPlan.contains("ignored"), agentPlan);

        ok("fx_record_start");
        ok("fx_click", "selector", "okButton");
        assertTrue(ok("fx_record_discard").contains("1"));
        assertTrue(Results.textOf(call("fx_record_stop")).contains("Not recording"));

        assertThrows(RpcError.class, () -> call("fx_record_start", "source", "bogus"));
        ok("fx_record_start", "source", "user");
        assertTrue(Results.textOf(call("fx_record_start", "source", "agent")).contains("Already recording"));
        ok("fx_record_discard");
        ok("fx_record_start");
        assertTrue(Results.textOf(call("fx_record_start", "source", "user")).contains("Already recording"));
        ok("fx_record_stop");
    }

    @Test
    void failedUserStopKeepsThePendingPlanForRetry() throws Exception {
        ToolCatalog.configure(ToolCatalog.Profile.ALL, false);
        ok("fx_record_start", "source", "user", "name", "pending");
        TestEndpoint.click("okButton");
        Path outside = work.resolve("outside.json");
        Map<String, Object> failed = call("fx_record_stop", "file", outside.toString());
        assertEquals(true, failed.get("isError"), Results.textOf(failed));
        assertTrue(Results.textOf(failed).contains("FXPILOT_DANGEROUS=false"), Results.textOf(failed));
        assertTrue(Recorder.isRecording(), "the stopped plan is kept until it is written");
        assertFalse(Files.exists(outside));

        Path inside = Path.of("target", "mcp-test", "user-plan.json");
        Files.deleteIfExists(inside);
        String stopped = ok("fx_record_stop", "file", inside.toString(), "name", "final-name");
        assertTrue(stopped.contains("final-name"), stopped);
        String json = Files.readString(inside);
        assertTrue(json.contains("okButton"), json);
        assertTrue(json.contains("\"name\":\"final-name\""), json);
        assertFalse(Recorder.isRecording());
    }

    @Test
    void pendingPlanCanBeDiscardedOrReturnedWithoutAFile() throws Exception {
        ToolCatalog.configure(ToolCatalog.Profile.ALL, false);
        ok("fx_record_start", "source", "user");
        TestEndpoint.click("okButton");
        Path outside = work.resolve("outside.json");
        assertTrue(Boolean.TRUE.equals(call("fx_record_stop", "file", outside.toString()).get("isError")));
        assertTrue(Results.textOf(call("fx_record_pause")).contains("already stopped"));
        assertTrue(Results.textOf(call("fx_record_resume")).contains("already stopped"));
        String json = ok("fx_record_stop");
        assertTrue(stepsOf(json).size() == 1, json);
        assertFalse(Recorder.isRecording());

        ok("fx_record_start", "source", "user");
        TestEndpoint.click("okButton");
        assertTrue(Boolean.TRUE.equals(call("fx_record_stop", "file", outside.toString()).get("isError")));
        assertTrue(ok("fx_record_discard").contains("1"));
        assertFalse(Recorder.isRecording());
    }
}
