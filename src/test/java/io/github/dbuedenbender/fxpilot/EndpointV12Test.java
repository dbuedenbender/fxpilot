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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static io.github.dbuedenbender.fxpilot.EndpointHttp.*;
import static org.junit.jupiter.api.Assertions.*;

/** Endpoint features of 1.2: health, operations, details, uid, dialogs, settle, commit, tables and audit. */
class EndpointV12Test extends UiTestBase {

    @TempDir
    static Path temp;

    private static final String AUDIT = "fxpilot.auditFile";

    @Override
    void configure() {
        System.setProperty("fxpilot.actionTimeoutMs", "400");
        System.setProperty(AUDIT, temp.resolve("audit.jsonl").toString());
    }

    @AfterEach
    void clear() throws Exception {
        System.clearProperty("fxpilot.actionTimeoutMs");
        System.clearProperty(AUDIT);
        System.clearProperty("fxpilot.strictSelectors");
        TestUi.show(); // closes dialogs a failed test left open
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> json(String body) {
        return (Map<String, Object>) Json.parse(body);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object o) {
        return (List<Object>) o;
    }

    @Test
    void healthReportsVersionCountersAndSecurityPosture() throws Exception {
        Map<String, Object> h = json(read("/health"));
        assertEquals("1", h.get("apiVersion"));
        assertNotNull(h.get("version"));
        assertNotNull(h.get("java"));
        assertEquals(false, h.get("readonly"));
        assertEquals(true, h.get("dangerous"));
        assertEquals(false, h.get("token"));
        assertEquals(true, h.get("audit"));
        assertEquals(400L, ((Number) h.get("actionTimeoutMs")).longValue());
        assertTrue(((Number) h.get("requests")).longValue() >= 1);
        assertError(post("/click", "selector", "nope"), 404, Codes.NODE_NOT_FOUND);
        assertEquals(Codes.NODE_NOT_FOUND, json(read("/health")).get("lastError"));
    }

    @Test
    void operationsListsTheKinds() throws Exception {
        Map<String, Object> ops = json(read("/operations"));
        assertTrue(list(ops.get("read")).contains("tableRows"));
        assertTrue(list(ops.get("write")).contains("click"));
        assertTrue(list(ops.get("dangerous")).contains("propertySet"));
    }

    @Test
    void booleansAreStrict() throws Exception {
        assertError(post("/check", "selector", "agree", "checked", "yes"), 400, Codes.INVALID_VALUE);
        assertError(post("/click", "selector", "okButton", "requireVisible", "1"), 400, Codes.INVALID_VALUE);
        ok("/check", "selector", "agree", "checked", "TRUE");
        assertEquals("agree=true", status());
    }

    @Test
    void checkUsesTheSelectedPropertyOfSwitchLikeControls() throws Exception {
        ok("/check", "selector", "lights", "checked", "true");
        assertEquals("lights=true", status());
        assertEquals(true, json(read("/node", "selector", "lights")).get("selected"));
        ok("/check", "selector", "lights", "checked", "false");
        assertEquals("lights=false", status());
        assertEquals(false, json(read("/node", "selector", "lights")).get("selected"));
        assertError(post("/check", "selector", "okButton", "checked", "true"), 400, Codes.UNSUPPORTED_NODE);
    }

    @Test
    void typeSelectorsMatchAnonymousSubclasses() throws Exception {
        Map<String, Object> found = json(read("/matches", "selector", "FlowPane"));
        assertEquals(1, ((Number) found.get("count")).intValue());
        assertEquals("FlowPane", json(read("/node", "selector", "FlowPane")).get("type"));
    }

    @Test
    void nestedColumnsAreReadThroughTheirChildren() throws Exception {
        Map<String, Object> node = json(read("/node", "selector", "people"));
        assertEquals("Ada | Lovelace | London", list(node.get("items")).get(0));
        assertEquals(List.of("First", "Last"), map(list(node.get("columns")).get(0)).get("columns"));
        assertTrue(read("/exec", "op", "tableCell", "selector", "people", "row", "0", "column", "Last")
                .contains("\"value\":\"Lovelace\""));
        assertTrue(read("/exec", "op", "tableCell", "selector", "people", "row", "0", "column", "2")
                .contains("\"value\":\"London\""));
        ok("/exec", "op", "tableColumn", "selector", "people", "column", "Full Name", "action", "width", "value", "150");
        assertError(post("/exec", "op", "tableColumn", "selector", "people", "column", "Last", "action", "order",
                "value", "0"), 400, Codes.UNSUPPORTED_ACTION);
        Map<String, Object> rows = json(read("/exec", "op", "tableRows", "selector", "people"));
        assertTrue(String.valueOf(rows).contains("Lovelace"), String.valueOf(rows));
    }

    @Test
    void listViewsReportTheirRowCount() throws Exception {
        assertEquals(3, ((Number) json(read("/node", "selector", "list")).get("rowCount")).intValue());
    }

    @Test
    void acceptWithoutWindowGoesToTheModalDialogEvenWithoutFocus() throws Exception {
        assertTrue(ok("/click", "selector", "openDialog").contains("\"status\":\"pending\""));
        // the focus goes back to the main window, as it can for a moment after a dialog opens
        TestUi.onFx(() -> javafx.stage.Window.getWindows().stream()
                .filter(w -> w instanceof javafx.stage.Stage && TestUi.TITLE.equals(((javafx.stage.Stage) w).getTitle()))
                .forEach(javafx.stage.Window::requestFocus));
        ok("/exec", "op", "window", "action", "accept");
        long end = System.currentTimeMillis() + 5000;
        while (!"Dialog closed".equals(status()) && System.currentTimeMillis() < end) {
            Thread.sleep(50);
        }
        assertEquals("Dialog closed", status());
    }

    @Test
    void tablesWithoutItemsListCountZeroRows() throws Exception {
        assertEquals(0, ((Number) json(read("/node", "selector", "noItems")).get("rowCount")).intValue());
        assertEquals(0, ((Number) json(read("/exec", "op", "tableRows", "selector", "noItems")).get("rowCount"))
                .intValue());
        assertError(post("/select", "selector", "noItems", "index", "0"), 404, Codes.ROW_NOT_FOUND);
    }

    @Test
    void tabPanesReportTheSelectedIndex() throws Exception {
        ok("/select", "selector", "tabs", "value", "Advanced");
        assertEquals(1, ((Number) json(read("/node", "selector", "tabs")).get("selectedIndex")).intValue());
        ok("/select", "selector", "tabs", "value", "General");
        assertEquals(0, ((Number) json(read("/node", "selector", "tabs")).get("selectedIndex")).intValue());
    }

    @Test
    void notFoundSuggestsSimilarNodes() throws Exception {
        HttpResponse<String> r = get("/node", "selector", "text=ok");
        assertError(r, 404, Codes.NODE_NOT_FOUND);
        Map<String, Object> details = map(json(r.body()).get("details"));
        assertEquals("text=ok", details.get("selector"));
        List<Object> similar = list(details.get("similar"));
        assertTrue(similar.stream().anyMatch(s -> "okButton".equals(map(s).get("id"))), r.body());
        assertTrue(r.body().contains("\"hint\""), r.body());

        HttpResponse<String> nth = get("/node", "selector", "text=Dup", "nth", "7");
        assertError(nth, 404, Codes.NODE_NOT_FOUND);
        assertEquals(2, list(map(json(nth.body()).get("details")).get("candidates")).size(), nth.body());
    }

    @Test
    void ambiguousSelectorsNameCandidatesWithUids() throws Exception {
        System.setProperty("fxpilot.strictSelectors", "true");
        HttpResponse<String> r = post("/click", "selector", "text=Dup");
        assertError(r, 409, Codes.NODE_AMBIGUOUS);
        List<Object> candidates = list(map(json(r.body()).get("details")).get("candidates"));
        assertEquals(2, candidates.size());
        String uid = (String) map(candidates.get(1)).get("uid");
        ok("/click", "selector", "uid=" + uid);
        assertEquals("dupB", status());
    }

    @Test
    void uidStaysValidAndGoesStale() throws Exception {
        String uid = (String) json(read("/node", "selector", "okButton")).get("uid");
        assertTrue(uid.startsWith(NodeRegistry.PREFIX), uid);
        ok("/setText", "selector", "nameField", "text", "Ann");
        ok("/click", "selector", "uid=" + uid);
        assertEquals("Saved Ann", status());
        assertEquals(uid, json(read("/node", "selector", "uid=" + uid)).get("uid"));
        // the uid of a node that is no longer shown
        TestUi.show();
        assertError(get("/node", "selector", "uid=" + uid), 404, Codes.STALE_UID);
        assertError(get("/node", "selector", "uid=n999999"), 404, Codes.STALE_UID);
        // within narrows a uid like any other selector
        String inside = (String) json(read("/node", "selector", "toolButton")).get("uid");
        assertError(get("/node", "selector", "uid=" + inside, "within", "buttons"), 404, Codes.NODE_NOT_FOUND);
        assertTrue(read("/view", "limit", "500").contains("\"uid\""));
    }

    @Test
    void tooltipSelectorAndGraphicOfIconButtons() throws Exception {
        ok("/click", "selector", "tooltip=Move up");
        assertEquals("moved up", status());
        ok("/click", "selector", "tooltip*=Saves");
        Map<String, Object> node = json(read("/node", "selector", "upButton"));
        Map<String, Object> graphic = map(node.get("graphic"));
        assertEquals("Region", graphic.get("type"));
        assertTrue(list(graphic.get("styleClass")).contains("arrow-up"));
    }

    @Test
    void pendingActionDescribesTheModalDialog() throws Exception {
        Map<String, Object> r = json(ok("/click", "selector", "openAlert"));
        assertEquals("pending", r.get("status"));
        assertEquals("modal-dialog", r.get("pendingReason"));
        Map<String, Object> dialog = map(list(r.get("dialogs")).get(0));
        assertEquals("Please confirm", dialog.get("title"));
        assertTrue(String.valueOf(dialog.get("message")).contains("Delete 3 orders?"), dialog.toString());
        assertTrue(list(dialog.get("buttons")).contains("OK"), dialog.toString());
        assertEquals("OK", dialog.get("defaultButton"));
        assertTrue(read("/health").contains("Please confirm"));
        Map<String, Object> accepted = json(ok("/exec", "op", "window", "window", "title:Please", "action", "accept"));
        assertEquals(false, accepted.get("stillOpen"));
        TestUi.onFx(() -> { });
        assertEquals("alert ok", status());
    }

    @Test
    void settleReportsDialogsOpenedLater() throws Exception {
        Map<String, Object> plain = json(ok("/click", "selector", "laterDialog"));
        assertEquals("done", plain.get("status"));
        assertNull(plain.get("dialogs"));
        ok("/click", "selector", "closeDialog");

        Map<String, Object> settled = json(ok("/click", "selector", "laterDialog", "settleMs", "300"));
        assertEquals("done", settled.get("status"));
        Map<String, Object> dialog = map(list(settled.get("dialogs")).get(0));
        assertEquals("Confirm", dialog.get("title"));
        assertTrue(String.valueOf(dialog.get("message")).contains("Really?"));
        assertTrue(list(dialog.get("buttons")).contains("Close"));
        ok("/click", "selector", "closeDialog");
        assertError(post("/click", "selector", "okButton", "settleMs", "20000"), 400, Codes.INVALID_VALUE);
    }

    @Test
    void textCommitsOnEnterTabOrFocus() throws Exception {
        ok("/setText", "selector", "commitField", "text", "abc", "commit", "enter");
        assertEquals("committed abc", status());
        ok("/setText", "selector", "commitField", "text", "def", "commit", "tab");
        assertEquals("blurred def", status());
        assertEquals(true, json(read("/node", "selector", "nextField")).get("focused"));
        ok("/type", "selector", "commitField", "text", "g", "commit", "true");
        assertEquals("committed defg", status());
        ok("/setText", "selector", "commitField", "text", "xyz", "commit", "focus");
        assertEquals("blurred xyz", status());
        ok("/setText", "selector", "commitField", "text", "typed", "typed", "true", "commit", "enter");
        assertEquals("committed typed", status());
        assertError(post("/setText", "selector", "commitField", "text", "x", "commit", "later"), 400, Codes.INVALID_VALUE);
    }

    @Test
    void treeIsCappedAndViewTruncationIsExact() throws Exception {
        Map<String, Object> tree = json(read("/tree", "limit", "5"));
        assertEquals(true, tree.get("truncated"));
        assertEquals(5L, ((Number) tree.get("nodeLimit")).longValue());
        assertNull(json(read("/tree")).get("truncated"));
        assertEquals(false, json(read("/view", "limit", "500")).get("truncated"));
        Map<String, Object> small = json(read("/view", "limit", "3"));
        assertEquals(true, small.get("truncated"));
        assertEquals(3L, ((Number) small.get("count")).longValue());
    }

    @Test
    void windowCloseReportsWhetherTheWindowStayedOpen() throws Exception {
        ok("/click", "selector", "openSticky");
        Map<String, Object> r = json(ok("/exec", "op", "window", "window", "title:Sticky", "action", "close"));
        assertEquals(true, r.get("stillOpen"));
        assertTrue(String.valueOf(r.get("hint")).contains("still open"));
        assertTrue(read("/windows").contains("\"defaultButton\":\"Stay\""));
        Map<String, Object> forced = json(ok("/exec", "op", "window", "window", "title:Sticky", "action", "close",
                "force", "true"));
        assertEquals(false, forced.get("stillOpen"));
        // a window without a veto closes through the same close request
        ok("/click", "selector", "openDialog");
        assertEquals(false, json(ok("/exec", "op", "window", "window", "title:Confirm", "action", "close")).get("stillOpen"));
    }

    @Test
    void selectRowsKeepsTheSelectionMode() throws Exception {
        assertError(post("/exec", "op", "selectRows", "selector", "list", "indices", "0,2"), 400, Codes.INVALID_VALUE);
        ok("/exec", "op", "selectRows", "selector", "list", "indices", "1");
        assertEquals(1L, ((Number) json(read("/node", "selector", "list")).get("selectedIndex")).longValue());
    }

    @Test
    void tableRowsByContent() throws Exception {
        Map<String, Object> rows = json(read("/exec", "op", "tableRows", "selector", "customers", "cells", "true",
                "where", "Country=DE"));
        assertEquals(List.of("Name", "Country"), rows.get("columns"));
        assertEquals(3L, ((Number) rows.get("rowCount")).longValue());
        assertEquals(true, rows.get("complete"));
        assertEquals(List.of(1L), rows.get("matches"));
        assertEquals(List.of("Acme", "DE"), list(rows.get("cells")).get(1));
        assertEquals("Beta | Corp | AT", list(rows.get("rows")).get(2));

        Map<String, Object> page = json(read("/exec", "op", "tableRows", "selector", "customers", "from", "1", "limit", "1"));
        assertEquals(List.of("Acme | DE"), page.get("rows"));
        assertEquals(false, page.get("complete"));

        // where searches the whole table, also rows outside the requested page
        Map<String, Object> firstRowOnly = json(read("/exec", "op", "tableRows", "selector", "customers", "limit", "1",
                "where", "Country=AT"));
        assertEquals(1, list(firstRowOnly.get("rows")).size());
        assertEquals(List.of(2L), firstRowOnly.get("matches"));

        assertEquals("DE", json(read("/exec", "op", "tableCell", "selector", "customers", "row", "Name=Acme",
                "column", "Country")).get("value"));
        ok("/exec", "op", "tableSelect", "selector", "customers", "row", "Name = Beta | Corp ; Country=AT");
        assertEquals(2L, ((Number) json(read("/node", "selector", "customers")).get("selectedIndex")).longValue());
        assertError(get("/exec", "op", "tableCell", "selector", "customers", "row", "Country=XX"), 404, Codes.ROW_NOT_FOUND);
        assertError(get("/exec", "op", "tableCell", "selector", "customers", "row", "Town=Bern"), 404, Codes.ITEM_NOT_FOUND);
        assertError(get("/exec", "op", "tableCell", "selector", "customers", "row", "=x"), 400, Codes.INVALID_VALUE);
        assertError(get("/exec", "op", "tableCell", "selector", "customers", "row", "two"), 400, Codes.INVALID_NUMBER);
        assertError(get("/exec", "op", "tableRows", "selector", "okButton"), 400, Codes.UNSUPPORTED_NODE);

        Map<String, Object> machines = json(read("/exec", "op", "tableRows", "selector", "machines", "where", "State=running"));
        assertEquals(List.of(0L), machines.get("matches"));
    }

    @Test
    void ambiguousRowConditionNamesTheRows() throws Exception {
        TestUi.onFx(() -> {
            @SuppressWarnings("unchecked")
            javafx.scene.control.TableView<String[]> t = (javafx.scene.control.TableView<String[]>)
                    Selectors.find("customers");
            t.getItems().add(new String[]{"Acme", "FR"});
        });
        HttpResponse<String> r = get("/exec", "op", "tableCell", "selector", "customers", "row", "Name=Acme");
        assertError(r, 409, Codes.NODE_AMBIGUOUS);
        assertEquals(List.of(1L, 3L), map(json(r.body()).get("details")).get("matches"));
        assertEquals("FR", json(read("/exec", "op", "tableCell", "selector", "customers", "row", "Name=Acme;Country=FR",
                "column", "Country")).get("value"));
    }

    @Test
    void auditLogHoldsMetadataOnly() throws Exception {
        ok("/setText", "selector", "nameField", "text", "secret-value");
        assertError(post("/click", "selector", "missingNode"), 404, Codes.NODE_NOT_FOUND);
        String log = Files.readString(temp.resolve("audit.jsonl"), StandardCharsets.UTF_8);
        assertTrue(log.contains("\"event\":\"request\""), log);
        assertTrue(log.contains("\"path\":\"/setText\""), log);
        assertTrue(log.contains("\"selector\":\"nameField\""), log);
        assertTrue(log.contains("\"code\":\"NODE_NOT_FOUND\""), log);
        assertFalse(log.contains("secret-value"), log);
    }
}
