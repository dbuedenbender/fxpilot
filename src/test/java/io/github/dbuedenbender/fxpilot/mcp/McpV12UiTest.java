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
import javafx.scene.control.TableView;
import javafx.stage.Window;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The 1.2.0 tools against the real endpoint and the headless fixture UI. */
class McpV12UiTest {

    private int port;

    @BeforeEach
    void start() throws Exception {
        TestUi.show();
        FxPilotServer.start(0, "none");
        System.setProperty("fxpilot.token", "none");
        port = TestEndpoint.port();
        TableSnapshots.clear();
    }

    @AfterEach
    void stop() {
        FxPilotServer.stop();
        System.clearProperty("fxpilot.token");
    }

    private Map<String, Object> call(String tool, Object... kv) throws Exception {
        Map<String, Object> args = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            args.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        args.put("port", port);
        return ToolCatalog.callTool(tool, args);
    }

    private Map<?, ?> ok(String tool, Object... kv) throws Exception {
        Map<String, Object> r = call(tool, kv);
        assertFalse(Boolean.TRUE.equals(r.get("isError")), tool + ": " + Results.textOf(r));
        return (Map<?, ?>) Json.parse(Results.textOf(r));
    }

    private String status() throws Exception {
        return String.valueOf(ok("fx_get_node", "selector", "status").get("text"));
    }

    @Test
    void tableRowsSnapshotAndDiff() throws Exception {
        Map<?, ?> rows = ok("fx_table", "selector", "customers", "action", "rows", "where", "Country=DE");
        assertEquals(List.of(1L), rows.get("matches"));
        assertEquals("DE", ok("fx_table", "selector", "customers", "action", "cell", "row", "Name=Acme",
                "column", "Country").get("value"));

        Map<?, ?> snap = ok("fx_table", "selector", "customers", "action", "rows", "snapshot", "before");
        assertEquals("before", snap.get("snapshot"));
        assertNull(snap.get("cells"), "cells only on request");
        customers(t -> {
            t.getItems().get(1)[1] = "FR";
            t.getItems().remove(0);
            t.getItems().add(new String[]{"Gamma", "IT"});
        });
        Map<?, ?> diff = ok("fx_table", "selector", "customers", "action", "diff", "snapshot", "before", "key", "Name");
        assertEquals(1, ((List<?>) diff.get("added")).size(), Json.write(diff));
        assertEquals(1, ((List<?>) diff.get("removed")).size());
        assertEquals(1, ((List<?>) diff.get("changed")).size());
        assertEquals(1L, ((Number) diff.get("unchanged")).longValue());

        Map<String, Object> missing = call("fx_table", "selector", "customers", "action", "diff", "snapshot", "nope");
        assertTrue(Results.textOf(missing).contains("No snapshot 'nope'"), Results.textOf(missing));
        Map<String, Object> notATable = call("fx_table", "selector", "okButton", "action", "rows", "snapshot", "x");
        assertEquals(true, notATable.get("isError"));
        assertEquals(true, call("fx_table", "selector", "okButton", "action", "diff", "snapshot", "before").get("isError"));
    }

    private static void customers(java.util.function.Consumer<TableView<String[]>> change) throws Exception {
        TestUi.onFx(() -> {
            for (Window w : Window.getWindows()) {
                Object node = w.getScene().getRoot().lookup("#customers");
                if (node instanceof TableView) {
                    @SuppressWarnings("unchecked")
                    TableView<String[]> table = (TableView<String[]>) node;
                    change.accept(table);
                    table.refresh();
                }
            }
        });
    }

    @Test
    void setTextCommitsThroughTheTool() throws Exception {
        ok("fx_set_text", "selector", "commitField", "text", "abc", "commit", "enter");
        assertEquals("committed abc", status());
        ok("fx_type", "selector", "commitField", "text", "d", "commit", "tab");
        assertEquals("blurred abcd", status());
        Map<String, Object> bad = call("fx_set_text", "selector", "commitField", "text", "x", "commit", "later");
        assertTrue(Results.textOf(bad).startsWith("INVALID_VALUE"), Results.textOf(bad));
    }

    @Test
    void settleMsAndPendingDialogsReachTheAgent() throws Exception {
        Map<?, ?> settled = ok("fx_click", "selector", "laterDialog", "settleMs", 300);
        assertEquals("Confirm", ((Map<?, ?>) ((List<?>) settled.get("dialogs")).get(0)).get("title"));
        ok("fx_click", "selector", "closeDialog");
        Map<?, ?> pending = ok("fx_click", "selector", "openAlert");
        assertEquals("pending", pending.get("status"));
        ok("fx_window", "window", "title:Please confirm", "action", "dismiss");
    }

    @Test
    void retryStopsAfterAnErrorThatMayHaveActed() throws Exception {
        Map<String, Object> notFound = ToolHandlers.retryTool(Map.of("tool", "fx_click", "attempts", 2, "delayMs", 0,
                "args", Map.of("selector", "missingNode", "port", port)));
        assertTrue(Results.textOf(notFound).startsWith("NODE_NOT_FOUND"), Results.textOf(notFound));
        assertFalse(Results.textOf(notFound).contains("fx_retry stopped"));
        assertTrue(Results.textOf(notFound).contains("details: "), "similar nodes reach the agent");

        Map<String, Object> invalid = ToolHandlers.retryTool(Map.of("tool", "fx_set_value", "attempts", 3,
                "delayMs", 0, "args", Map.of("selector", "okButton", "value", "x", "port", port)));
        assertTrue(Results.textOf(invalid).contains("fx_retry stopped after attempt 1"), Results.textOf(invalid));

        Map<String, Object> forced = ToolHandlers.retryTool(Map.of("tool", "fx_set_value", "attempts", 2,
                "delayMs", 0, "force", true, "args", Map.of("selector", "okButton", "value", "x", "port", port)));
        assertEquals(true, forced.get("isError"));
        assertFalse(Results.textOf(forced).contains("fx_retry stopped"));

        Map<String, Object> read = ToolHandlers.retryTool(Map.of("tool", "fx_get_node", "attempts", 2,
                "delayMs", 0, "args", Map.of("selector", "status", "port", port)));
        assertFalse(Boolean.TRUE.equals(read.get("isError")));
    }

    @Test
    void uidAndTooltipSelectorsWorkThroughTheTools() throws Exception {
        Object uid = ok("fx_get_node", "selector", "tooltip=Move up").get("uid");
        assertNotNull(uid);
        ok("fx_click", "selector", "uid=" + uid);
    }
}
