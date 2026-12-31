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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Recording against the real endpoint: uid= selectors become stable, pending answers name their target. */
class RecordingUidUiTest {

    private int port;

    @BeforeEach
    void start() throws Exception {
        ToolCatalog.configure(ToolCatalog.Profile.STANDARD, true);
        System.setProperty("fxpilot.token", "none");
        TestUi.show();
        FxPilotServer.start(0, "none");
        port = TestEndpoint.port();
    }

    @AfterEach
    void stop() throws Exception {
        if (Recorder.isRecording()) {
            Recorder.discardRecording(Map.of());
        }
        FxPilotServer.stop();
        System.clearProperty("fxpilot.token");
    }

    private String ok(String tool, Object... kv) throws Exception {
        Map<String, Object> args = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            args.put((String) kv[i], kv[i + 1]);
        }
        args.put("port", port);
        Map<String, Object> r = ToolCatalog.callTool(tool, args);
        assertFalse(Boolean.TRUE.equals(r.get("isError")), tool + ": " + Results.textOf(r));
        return Results.textOf(r);
    }

    private String uid(String selector) throws Exception {
        return "uid=" + ((Map<?, ?>) Json.parse(ok("fx_get_node", "selector", selector))).get("uid");
    }

    @Test
    void uidSelectorsAreRecordedAsSelectorsThatSurviveARestart() throws Exception {
        String okButton = uid("okButton");
        String twinB = uid("id=twin@1");
        String icon = uid("tooltip=Move up");
        ok("fx_record_start");
        ok("fx_click", "selector", okButton, "within", uid("buttons"));
        ok("fx_click", "selector", twinB);
        ok("fx_click", "selector", icon);
        ok("fx_assert", "selector", okButton, "enabled", true);
        ok("fx_wait_for", "selector", okButton);
        Map<?, ?> plan = (Map<?, ?>) Json.parse(ok("fx_record_stop"));
        String json = Json.write(plan);
        assertFalse(json.contains("uid="), json);
        List<?> steps = (List<?>) plan.get("steps");
        assertEquals(Map.of("selector", "id=okButton"), ((Map<?, ?>) steps.get(0)).get("args"));
        assertEquals(Map.of("selector", "id=twin@1"), ((Map<?, ?>) steps.get(1)).get("args"));
        assertEquals("id=okButton", ((Map<?, ?>) ((Map<?, ?>) steps.get(3)).get("args")).get("selector"));

        TestUi.show();
        java.nio.file.Path file = java.nio.file.Path.of("target", "mcp-test", "uid-ui-plan.json");
        java.nio.file.Files.createDirectories(file.getParent());
        java.nio.file.Files.writeString(file, json);
        assertTrue(ok("fx_replay", "file", file.toString(), "delayMs", 0).contains("status=PASS"));
    }

    /** The form of the next version may put another field next to the label, so the guess must not end up in a plan. */
    @Test
    void anInferredLabelIsRecordedAsAStableSelector() throws Exception {
        TestUi.onFx(() -> {
            javafx.scene.control.TextField street = new javafx.scene.control.TextField();
            street.setId("street");
            javafx.stage.Stage extra = new javafx.stage.Stage();
            extra.setScene(new javafx.scene.Scene(new javafx.scene.layout.VBox(
                    new javafx.scene.layout.HBox(new javafx.scene.control.Label("Street:"), street),
                    new javafx.scene.layout.HBox(new javafx.scene.control.Label("City:"),
                            new javafx.scene.control.TextField())), 300, 100));
            extra.show();
        });
        ok("fx_record_start");
        ok("fx_wait_for", "selector", "label=Street");
        ok("fx_set_text", "selector", "label=Street", "nth", 0, "text", "Main St");
        ok("fx_set_text", "selector", "label=City", "text", "Bern");
        ok("fx_set_text", "selector", "label=Name", "text", "Ada");
        Map<?, ?> plan = (Map<?, ?>) Json.parse(ok("fx_record_stop"));
        List<?> steps = (List<?>) plan.get("steps");
        assertEquals("id=street", selectorOf(steps.get(0)));
        assertEquals(Map.of("selector", "id=street", "text", "Main St"), ((Map<?, ?>) steps.get(1)).get("args"));
        assertTrue(selectorOf(steps.get(2)).startsWith("ref="), String.valueOf(steps));
        assertTrue(String.valueOf(plan.get("warnings")).contains("setLabelFor"), String.valueOf(plan));
        // linked with setLabelFor()
        assertEquals("label=Name", selectorOf(steps.get(3)));
    }

    private static String selectorOf(Object step) {
        return String.valueOf(((Map<?, ?>) ((Map<?, ?>) step).get("args")).get("selector"));
    }

    @Test
    void aPendingAnswerSaysWhetherItsTargetIsAPasswordField() throws Exception {
        Map<?, ?> pending = (Map<?, ?>) Json.parse(ok("fx_click", "selector", "openAlert"));
        assertEquals("pending", pending.get("status"));
        assertEquals(false, ((Map<?, ?>) pending.get("node")).get("redacted"));
        ok("fx_window", "window", "title:Please confirm", "action", "dismiss");
    }
}
