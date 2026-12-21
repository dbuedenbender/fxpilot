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
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.event.Event;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.ListView;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.PasswordField;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.Tooltip;
import javafx.scene.control.TreeTableView;
import javafx.scene.control.TreeView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.github.dbuedenbender.fxpilot.EndpointHttp.post;
import static io.github.dbuedenbender.fxpilot.EndpointHttp.status;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Human-interaction recording against the real endpoint and headless fixture UI. */
class HumanRecorderTest extends UiTestBase {

    private static Map<String, Object> start(String... kv) throws Exception {
        HttpResponse<String> response = post("/record/start", kv);
        assertEquals(200, response.statusCode(), response.body());
        return map(response.body());
    }

    private static Map<String, Object> stop() throws Exception {
        return map(EndpointHttp.ok("/record/stop"));
    }

    private static Map<String, Object> statusInfo() throws Exception {
        return map(EndpointHttp.read("/record/status"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object json) {
        if (json instanceof String) {
            json = Json.parse((String) json);
        }
        return (Map<String, Object>) json;
    }

    private static List<Map<String, Object>> steps(Map<String, Object> stopEnvelope) {
        Map<String, Object> plan = map(stopEnvelope.get("plan"));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object step : (List<?>) plan.get("steps")) {
            out.add(map(step));
        }
        return out;
    }

    private static Map<String, Object> plan(Map<String, Object> stopEnvelope) {
        return map(stopEnvelope.get("plan"));
    }

    private static Map<String, Object> args(Map<String, Object> step) {
        return map(step.get("args"));
    }

    private static String tool(Map<String, Object> step) {
        return String.valueOf(step.get("tool"));
    }

    private static MouseEvent markEvent(int x, int y) {
        return new MouseEvent(MouseEvent.MOUSE_MOVED, x, y, x, y, MouseButton.PRIMARY, 0,
                false, false, false, false, false, false, false, false, false, false, null);
    }

    private static void markUserInput(Node target) {
        Event.fireEvent(target, markEvent(0, 0));
    }

    private static void withUserInput(String selector, Runnable action) throws Exception {
        TestUi.onFx(() -> {
            Node node = Selectors.find(selector);
            markUserInput(node);
            action.run();
        });
    }

    private static void click(String selector) throws Exception {
        TestUi.onFx(() -> {
            Node node = Selectors.find(selector);
            markUserInput(node);
            InputOps.clickNode(node, "PRIMARY", 1, null);
        });
    }

    private static void clickNode(Node node) throws Exception {
        TestUi.onFx(() -> {
            markUserInput(node);
            InputOps.clickNode(node, "PRIMARY", 1, null);
        });
    }

    private static void type(String selector, String... values) throws Exception {
        TestUi.onFx(() -> {
            TextInputControl input = (TextInputControl) Selectors.find(selector);
            markUserInput(input);
            input.requestFocus();
            for (String value : values) {
                input.setText(value);
            }
        });
    }

    private static void pressKey(String selector, KeyCode code) throws Exception {
        TestUi.onFx(() -> {
            TextInputControl input = (TextInputControl) Selectors.find(selector);
            input.requestFocus();
            Event.fireEvent(input, new KeyEvent(KeyEvent.KEY_PRESSED, KeyEvent.CHAR_UNDEFINED, "", code,
                    false, false, false, false));
        });
    }

    private static void fireKey(Node node, KeyCode code, boolean control, boolean shift, boolean alt, boolean meta)
            throws Exception {
        TestUi.onFx(() -> Event.fireEvent(node, new KeyEvent(KeyEvent.KEY_PRESSED, KeyEvent.CHAR_UNDEFINED, "", code,
                shift, control, alt, meta)));
    }

    private static void focus(String selector) throws Exception {
        TestUi.onFx(() -> {
            Node node = Selectors.find(selector);
            markUserInput(node);
            node.requestFocus();
        });
    }

    private static void showOnly(Parent content) throws Exception {
        TestUi.onFx(() -> {
            for (Window window : new ArrayList<>(Window.getWindows())) {
                window.hide();
            }
            Stage stage = new Stage();
            stage.setTitle("Recorder Custom");
            stage.setScene(new Scene(content, 600, 400));
            stage.show();
            stage.requestFocus();
        });
    }

    private static String labelText(String selector) throws Exception {
        return FxThread.query(() -> {
            Node node = Selectors.find(selector);
            if (node instanceof TextInputControl) {
                return ((TextInputControl) node).getText();
            }
            return node instanceof Labeled ? ((Labeled) node).getText() : null;
        });
    }

    @Test
    void recordsButtonClicksAndCoalescedTextIntoAPlan() throws Exception {
        start("name", "demo");
        type("nameField", "S", "Sa", "Sample Inc.");
        click("okButton");
        Map<String, Object> stopped = stop();

        Map<String, Object> plan = plan(stopped);
        assertEquals(1L, plan.get("planVersion"));
        assertEquals("demo", plan.get("name"));
        assertEquals("user", plan.get("source"));
        assertFalse(plan.containsKey("secrets"));
        List<Map<String, Object>> steps = steps(stopped);
        assertEquals(2, steps.size(), Json.write(stopped));
        assertEquals("fx_set_text", tool(steps.get(0)));
        assertEquals("nameField", args(steps.get(0)).get("selector"));
        assertEquals("Sample Inc.", args(steps.get(0)).get("text"));
        assertEquals("focus", args(steps.get(0)).get("commit"));
        assertEquals("fx_click", tool(steps.get(1)));
        assertEquals("okButton", args(steps.get(1)).get("selector"));
        assertEquals("Saved Sample Inc.", status());
        assertEquals("idle", statusInfo().get("status"));
    }

    @Test
    void enterCommitsOnceAndUnchangedTextIsSkipped() throws Exception {
        start();
        type("nameField", "Alice");
        pressKey("nameField", KeyCode.ENTER);
        focus("okButton");
        // change and change back: nothing changed compared to the session baseline
        type("nextField", "temporary");
        type("nextField", "");
        Map<String, Object> stopped = stop();
        List<Map<String, Object>> steps = steps(stopped);
        assertEquals(1, steps.size(), Json.write(stopped));
        assertEquals("fx_set_text", tool(steps.get(0)));
        assertEquals("enter", args(steps.get(0)).get("commit"));
        assertEquals("Alice", args(steps.get(0)).get("text"));
    }

    @Test
    void duplicateIdsUseIndexedIdSelectorsAndTwinClicksAreRecorded() throws Exception {
        start();
        clickNode(FxThread.query(() -> Selectors.find("id=twin@1")));
        clickNode(FxThread.query(() -> Selectors.find("id=twin@0")));
        Map<String, Object> stopped = stop();
        List<Map<String, Object>> steps = steps(stopped);
        assertEquals(2, steps.size(), Json.write(stopped));
        assertEquals("id=twin@1", args(steps.get(0)).get("selector"));
        assertEquals("id=twin@0", args(steps.get(1)).get("selector"));
    }

    @Test
    void selectorFallbacksPreferAccessibleLabelTextTooltipRoleAndRef() throws Exception {
        Button accessible = new Button("Save");
        accessible.setAccessibleText("Save document");
        TextField email = new TextField();
        Label emailLabel = new Label("Email");
        emailLabel.setLabelFor(email);
        Button textButton = new Button("Unique Action");
        Button tooltipButton = new Button();
        tooltipButton.setTooltip(new Tooltip("Move up"));
        CheckBox roleCheck = new CheckBox();
        Button tieOne = new Button("Tie");
        Button tieTwo = new Button("Tie");
        VBox box = new VBox(emailLabel, email, accessible, textButton, tooltipButton, roleCheck, tieOne, tieTwo);
        showOnly(box);

        start();
        clickNode(accessible);
        type("label=Email", "a@b.c");
        clickNode(textButton);
        clickNode(tooltipButton);
        withUserInput("role=checkbox", roleCheck::fire);
        clickNode(tieOne);
        Map<String, Object> stopped = stop();
        List<Map<String, Object>> steps = steps(stopped);

        Map<String, String> selectorsByTool = new LinkedHashMap<>();
        List<String> clickSelectors = new ArrayList<>();
        for (Map<String, Object> step : steps) {
            if ("fx_click".equals(tool(step))) {
                clickSelectors.add(String.valueOf(args(step).get("selector")));
            } else if ("fx_set_text".equals(tool(step))) {
                selectorsByTool.put("text", String.valueOf(args(step).get("selector")));
            } else if ("fx_set_checked".equals(tool(step))) {
                selectorsByTool.put("checked", String.valueOf(args(step).get("selector")));
            }
        }
        assertTrue(clickSelectors.contains("accessible=Save document"), Json.write(stopped));
        assertTrue(clickSelectors.contains("text=Unique Action"), Json.write(stopped));
        assertTrue(clickSelectors.contains("tooltip=Move up"), Json.write(stopped));
        assertTrue(clickSelectors.stream().anyMatch(s -> s.startsWith("ref=")), Json.write(stopped));
        assertEquals("label=Email", selectorsByTool.get("text"));
        assertEquals("role=checkbox", selectorsByTool.get("checked"));
    }

    @Test
    void passwordAndSensitiveFieldsAreRedactedWithVariables() throws Exception {
        TextField pin = new TextField();
        pin.setId("pin");
        pin.getProperties().put("fxpilot.sensitive", true);
        TextField api = new TextField();
        api.setId("api");
        api.getStyleClass().add("fxpilot-sensitive");
        PasswordField anonymousPassword = new PasswordField();
        anonymousPassword.setId(null);
        Button commit = new Button("Commit");
        commit.setId("commitButton");
        showOnly(new VBox(pin, api, anonymousPassword, commit));

        start();
        editAndCommit("pin", "4711");
        editAndCommit("api", "token-value");
        editNodeAndCommit(anonymousPassword, "first-secret");
        editNodeAndCommit(anonymousPassword, "second-secret");
        Map<String, Object> stopped = stop();
        String json = Json.write(stopped);
        assertFalse(json.contains("4711") || json.contains("token-value")
                || json.contains("first-secret") || json.contains("second-secret"), json);
        List<Map<String, Object>> steps = steps(stopped);
        List<String> texts = new ArrayList<>();
        for (Map<String, Object> step : steps) {
            if ("fx_set_text".equals(tool(step))) {
                texts.add(String.valueOf(args(step).get("text")));
                assertEquals(true, args(step).get("sensitive"));
            }
        }
        assertEquals(List.of("${password}", "${password2}", "${password3}", "${password4}"), texts, json);
        assertEquals(List.of("password", "password2", "password3", "password4"), plan(stopped).get("secrets"));
    }

    private static void editAndCommit(String selector, String text) throws Exception {
        type(selector, text);
        TestUi.onFx(() -> {
            Node commit = Selectors.find("commitButton");
            markUserInput(commit);
            InputOps.clickNode(commit, "PRIMARY", 1, null);
        });
    }

    private static void editNodeAndCommit(TextInputControl input, String text) throws Exception {
        TestUi.onFx(() -> {
            markUserInput(input);
            input.requestFocus();
            input.setText(text);
        });
        TestUi.onFx(() -> {
            Node commit = Selectors.find("commitButton");
            markUserInput(commit);
            InputOps.clickNode(commit, "PRIMARY", 1, null);
        });
    }

    @Test
    void passwordFieldUsesItsIdAsVariableAndReusesItForTheSameText() throws Exception {
        start();
        type("password", "s3cret-one");
        click("okButton");
        // synthetic endpoint edits are ignored, also resetting the baseline so the same text is typed again
        EndpointHttp.ok("/setText", "selector", "password", "text", "");
        type("password", "s3cret-one");
        click("okButton");
        type("password", "s3cret-two");
        click("okButton");
        Map<String, Object> stopped = stop();
        String json = Json.write(stopped);
        assertFalse(json.contains("s3cret"), json);
        assertEquals(List.of("password", "password2"), plan(stopped).get("secrets"));
        List<String> texts = new ArrayList<>();
        for (Map<String, Object> step : steps(stopped)) {
            if ("fx_set_text".equals(tool(step))) {
                texts.add(String.valueOf(args(step).get("text")));
                assertEquals("password", args(step).get("selector"));
            }
        }
        assertEquals(List.of("${password}", "${password}", "${password2}"), texts, json);
    }

    @Test
    void checkboxAndSelectionChangesBecomeSemanticSteps() throws Exception {
        start();
        withUserInput("agree", () -> ((CheckBox) Selectors.find("agree")).fire());
        withUserInput("country", () -> ((ComboBox<?>) Selectors.find("country")).getSelectionModel().select(2));
        withUserInput("list", () -> ((ListView<?>) Selectors.find("list")).getSelectionModel().select(1));
        withUserInput("tabs", () -> ((TabPane) Selectors.find("tabs")).getSelectionModel().select(1));
        withUserInput("customers", () -> ((TableView<?>) Selectors.find("customers")).getSelectionModel().select(1));
        Map<String, Object> stopped = stop();
        List<Map<String, Object>> steps = steps(stopped);
        assertEquals(5, steps.size(), Json.write(stopped));
        assertEquals("fx_set_checked", tool(steps.get(0)));
        assertEquals("agree", args(steps.get(0)).get("selector"));
        assertEquals(true, args(steps.get(0)).get("checked"));
        assertEquals("fx_select", tool(steps.get(1)));
        assertEquals("country", args(steps.get(1)).get("selector"));
        assertEquals("AT", args(steps.get(1)).get("value"));
        assertEquals("fx_select", tool(steps.get(2)));
        assertEquals("list", args(steps.get(2)).get("selector"));
        assertEquals("beta", args(steps.get(2)).get("value"));
        assertEquals("fx_tab", tool(steps.get(3)));
        assertEquals("tabs", args(steps.get(3)).get("selector"));
        assertEquals("Advanced", args(steps.get(3)).get("tab"));
        assertEquals("fx_table", tool(steps.get(4)));
        assertEquals("customers", args(steps.get(4)).get("selector"));
        assertEquals("select", args(steps.get(4)).get("action"));
        assertEquals("Name=Acme", args(steps.get(4)).get("row"));
    }

    @Test
    void aRecordedTableRowConditionUsesTheModelValueNotTheShownText() throws Exception {
        TestUi.onFx(() -> {
            @SuppressWarnings("unchecked")
            TableView<Object> table = (TableView<Object>) Selectors.find("customers");
            @SuppressWarnings("unchecked")
            TableColumn<Object, Object> name = (TableColumn<Object, Object>) table.getColumns().get(0);
            name.setCellFactory(c -> new javafx.scene.control.TableCell<Object, Object>() {
                @Override
                protected void updateItem(Object item, boolean empty) {
                    super.updateItem(item, empty);
                    setText(empty || item == null ? null : String.valueOf(item).toUpperCase());
                }
            });
        });
        start();
        withUserInput("customers", () -> ((TableView<?>) Selectors.find("customers")).getSelectionModel().select(1));
        Map<String, Object> stopped = stop();
        List<Map<String, Object>> steps = steps(stopped);
        assertEquals(1, steps.size(), Json.write(stopped));
        // the model value: cheap to find while recording, and the replay compares model values first
        assertEquals("Name=Acme", args(steps.get(0)).get("row"));
    }

    @Test
    void tableCellDoubleClickAndEditorTextBecomeTableSteps() throws Exception {
        start();
        TestUi.onFx(() -> {
            TableView<?> table = (TableView<?>) Selectors.find("notesTable");
            table.applyCss();
            table.layout();
            TableCell<?, ?> cell = null;
            for (Node n : table.lookupAll(".table-cell")) {
                if (n instanceof TableCell) {
                    TableCell<?, ?> candidate = (TableCell<?, ?>) n;
                    TableColumn<?, ?> column = candidate.getTableColumn();
                    if (candidate.isVisible() && candidate.getIndex() == 0 && column != null
                            && "Note".equals(column.getText())) {
                        cell = candidate;
                        break;
                    }
                }
            }
            assertTrue(cell != null, "rendered Note cell");
            InputOps.clickNode(cell, "PRIMARY", 2, null);
        });
        TestUi.onFx(() -> {
            TableView<?> table = (TableView<?>) Selectors.find("notesTable");
            table.applyCss();
            table.layout();
            Node editor = table.lookup(".text-field");
            if (editor instanceof TextField) {
                TextField field = (TextField) editor;
                markUserInput(field);
                field.requestFocus();
                field.setText("new");
                Event.fireEvent(field, new KeyEvent(KeyEvent.KEY_PRESSED, KeyEvent.CHAR_UNDEFINED, "",
                        KeyCode.ENTER, false, false, false, false));
            }
        });
        Map<String, Object> stopped = stop();
        String json = Json.write(stopped);
        List<Map<String, Object>> steps = steps(stopped);
        boolean click = false;
        boolean select = false;
        boolean cellSet = false;
        for (Map<String, Object> step : steps) {
            if ("fx_table".equals(tool(step))) {
                Map<String, Object> args = args(step);
                if ("click".equals(args.get("action")) && args.get("clicks") instanceof Number
                        && ((Number) args.get("clicks")).intValue() == 2) {
                    click = true;
                    assertEquals("Note", args.get("column"));
                    assertEquals("Note=old", args.get("row"));
                } else if ("select".equals(args.get("action"))) {
                    select = true;
                } else if ("cellSet".equals(args.get("action"))) {
                    cellSet = true;
                    assertEquals("Note", args.get("column"));
                    assertEquals("new", args.get("value"));
                }
            }
        }
        assertTrue(click, "double click step: " + json);
        assertTrue(select, "row selection step: " + json);
        assertTrue(cellSet, "inline cell edit step: " + json);
    }

    @Test
    void menuBarAndContextMenuEntriesAreRecordedAndMenuButtonItemsAreSkipped() throws Exception {
        start();
        TestUi.onFx(() -> {
            MenuBar bar = (MenuBar) Selectors.find("menuBar");
            Menu file = bar.getMenus().get(0);
            menuItem(file, "Save").fire();
            Menu export = (Menu) menuItem(file, "Export");
            menuItem(export, "PDF").fire();
            MenuButton actions = (MenuButton) Selectors.find("actionsMenu");
            actions.getItems().get(0).fire();
            TextField name = (TextField) Selectors.find("nameField");
            ContextMenu context = name.getContextMenu();
            menuItem(context.getItems(), "Shout").fire();
        });
        Map<String, Object> stopped = stop();
        List<Map<String, Object>> steps = steps(stopped);
        assertEquals(4, steps.size(), Json.write(stopped));
        assertEquals("fx_menu", tool(steps.get(0)));
        assertEquals("menuBar", args(steps.get(0)).get("selector"));
        assertEquals("File > Save", args(steps.get(0)).get("path"));
        assertEquals("fx_menu", tool(steps.get(1)));
        assertEquals("File > Export > PDF", args(steps.get(1)).get("path"));
        assertEquals("fx_click_menu", tool(steps.get(2)));
        assertEquals("actionsMenu", args(steps.get(2)).get("selector"));
        assertEquals("Nuke", args(steps.get(2)).get("path"));
        assertEquals("fx_context_menu", tool(steps.get(3)));
        assertEquals("nameField", args(steps.get(3)).get("selector"));
        assertEquals("Shout", args(steps.get(3)).get("item"));
        assertFalse(plan(stopped).containsKey("skipped"), Json.write(stopped));
        EndpointHttp.ok("/exec", "op", "menu", "selector", "actionsMenu", "path", "Nuke");
        assertEquals("nuked", status(), "replayed MenuButton item");
    }

    private static MenuItem menuItem(Menu menu, String text) {
        for (MenuItem item : menu.getItems()) {
            if (text.equals(item.getText())) {
                return item;
            }
        }
        throw new AssertionError("missing menu item " + text);
    }

    private static MenuItem menuItem(List<MenuItem> items, String text) {
        for (MenuItem item : items) {
            if (text.equals(item.getText())) {
                return item;
            }
        }
        throw new AssertionError("missing menu item " + text);
    }

    @Test
    void denyListSkipsDeniedActionsWithAReport() throws Exception {
        DenyList.setDenyPatterns(List.of("#deleteAll", "text=Wipe", "#lockedTab"));
        start();
        click("deleteAll");
        withUserInput("tabs", () -> {
            TabPane tabs = (TabPane) Selectors.find("tabs");
            tabs.getSelectionModel().select(4);
        });
        TestUi.onFx(() -> {
            MenuBar bar = (MenuBar) Selectors.find("menuBar");
            Menu danger = bar.getMenus().get(1);
            menuItem(danger, "Wipe").fire();
        });
        click("okButton");
        Map<String, Object> stopped = stop();
        List<Map<String, Object>> steps = steps(stopped);
        assertEquals(1, steps.size(), Json.write(stopped));
        assertEquals("okButton", args(steps.get(0)).get("selector"));
        List<?> skipped = (List<?>) plan(stopped).get("skipped");
        assertEquals(3, skipped.size(), Json.write(stopped));
        String json = Json.write(stopped);
        assertTrue(json.contains("NODE_DENIED"), json);
        assertFalse(json.contains("\"tool\":\"fx_click\",\"args\":{\"selector\":\"deleteAll\"}"),
                "the denied click is not a step: " + json);
    }

    @Test
    void syntheticEndpointActionsAreIgnoredAndPauseResumeDiscardWork() throws Exception {
        start();
        EndpointHttp.ok("/click", "selector", "okButton");
        EndpointHttp.ok("/setText", "selector", "nameField", "text", "agent text");
        EndpointHttp.ok("/select", "selector", "country", "value", "AT");
        assertEquals(0L, ((Number) statusInfo().get("steps")).longValue(), Json.write(statusInfo()));

        type("nameField", "user");
        Map<String, Object> paused = map(EndpointHttp.ok("/record/pause"));
        assertEquals("paused", paused.get("status"));
        assertEquals(1L, ((Number) paused.get("steps")).longValue());
        click("okButton");
        withUserInput("agree", () -> ((CheckBox) Selectors.find("agree")).fire());
        Map<String, Object> resumed = map(EndpointHttp.ok("/record/resume"));
        assertEquals("recording", resumed.get("status"));
        click("okButton");
        Map<String, Object> discarded = map(EndpointHttp.ok("/record/discard"));
        assertEquals("discarded", discarded.get("status"));
        assertEquals(2L, ((Number) discarded.get("discardedSteps")).longValue());

        // the old steps and listeners are gone for the next recording
        start("name", "second");
        click("okButton");
        Map<String, Object> stopped = stop();
        assertEquals(1, steps(stopped).size(), Json.write(stopped));
        assertEquals("second", plan(stopped).get("name"));
    }

    @Test
    void conflictErrorsCoverInvalidStateTransitions() throws Exception {
        EndpointHttp.assertError(post("/record/pause"), 409, "CONFLICT");
        EndpointHttp.assertError(post("/record/resume"), 409, "CONFLICT");
        EndpointHttp.assertError(post("/record/discard"), 409, "CONFLICT");
        EndpointHttp.assertError(post("/record/stop"), 409, "CONFLICT");
        start();
        EndpointHttp.assertError(post("/record/start", "name", "again"), 409, "CONFLICT");
        EndpointHttp.assertError(post("/record/resume"), 409, "CONFLICT");
        EndpointHttp.ok("/record/pause");
        EndpointHttp.assertError(post("/record/pause"), 409, "CONFLICT");
        EndpointHttp.ok("/record/resume");
        EndpointHttp.ok("/record/discard");
    }

    @Test
    void tracksNewWindowsAndDetachesListenersAfterStop() throws Exception {
        start();
        TestUi.onFx(() -> {
            Stage extra = new Stage();
            extra.setTitle("Extra");
            Button button = new Button("Extra");
            button.setId("extraButton");
            extra.setScene(new Scene(new VBox(button), 200, 100));
            extra.show();
        });
        click("extraButton");
        Map<String, Object> first = stop();
        assertEquals(1, steps(first).size(), Json.write(first));
        assertEquals("extraButton", args(steps(first).get(0)).get("selector"));

        // a second recording on the same new window must not have duplicate listeners
        start();
        click("extraButton");
        Map<String, Object> second = stop();
        assertEquals(1, steps(second).size(), Json.write(second));
    }

    @Test
    void canvasClicksRecordLocalCoordinatesAndReplay() throws Exception {
        start();
        click("canvas");
        String expected = status();
        Map<String, Object> stopped = stop();
        List<Map<String, Object>> steps = steps(stopped);
        assertEquals(1, steps.size(), Json.write(stopped));
        assertEquals("fx_canvas", tool(steps.get(0)));
        Map<String, Object> args = args(steps.get(0));
        assertEquals("canvas", args.get("selector"));
        assertEquals("click", args.get("action"));
        assertTrue(args.get("x") instanceof Number && args.get("y") instanceof Number, Json.write(stopped));
        assertEquals(expected, status());
        EndpointHttp.ok("/exec", "op", "canvasClick", "selector", "canvas",
                "x", String.valueOf(args.get("x")), "y", String.valueOf(args.get("y")));
        assertEquals(expected, status());
    }

    @Test
    void customControlClicksUseMouseModeAndReplay() throws Exception {
        Region region = new Region();
        region.setId("customRegion");
        region.setMinSize(60, 30);
        Label label = new Label("");
        label.setId("customStatus");
        region.addEventHandler(MouseEvent.MOUSE_CLICKED, e -> label.setText("custom clicked"));
        showOnly(new VBox(region, label));

        start();
        click("customRegion");
        Map<String, Object> stopped = stop();
        List<Map<String, Object>> steps = steps(stopped);
        assertEquals(1, steps.size(), Json.write(stopped));
        assertEquals("fx_click", tool(steps.get(0)));
        assertEquals("customRegion", args(steps.get(0)).get("selector"));
        assertEquals("mouse", args(steps.get(0)).get("mode"));
        assertEquals("custom clicked", labelText("customStatus"));

        TestUi.onFx(() -> label.setText(""));
        EndpointHttp.ok("/exec", "op", "click", "selector", "customRegion", "mode", "mouse");
        assertEquals("custom clicked", labelText("customStatus"));
    }

    @Test
    void customSelectedPropertyControlsAreSupported() throws Exception {
        TestUi.Switch custom = new TestUi.Switch("Custom");
        custom.setId("customSwitch");
        custom.setOnMouseClicked(e -> custom.selectedProperty().set(!custom.selectedProperty().get()));
        showOnly(new VBox(custom));

        start();
        click("customSwitch");
        Map<String, Object> stopped = stop();
        List<Map<String, Object>> steps = steps(stopped);
        assertEquals(1, steps.size(), Json.write(stopped));
        assertEquals("fx_click", tool(steps.get(0)));
        assertEquals("customSwitch", args(steps.get(0)).get("selector"));
        assertEquals("mouse", args(steps.get(0)).get("mode"));
        TestUi.onFx(() -> custom.selectedProperty().set(false));
        EndpointHttp.ok("/exec", "op", "click", "selector", "customSwitch", "mode", "mouse");
        assertTrue(FxThread.query(() -> custom.selectedProperty().get()));

        start();
        withUserInput("customSwitch", () -> custom.selectedProperty().set(false));
        Map<String, Object> stopped2 = stop();
        List<Map<String, Object>> steps2 = steps(stopped2);
        assertEquals(1, steps2.size(), Json.write(stopped2));
        assertEquals("fx_set_checked", tool(steps2.get(0)));
        assertEquals("customSwitch", args(steps2.get(0)).get("selector"));
        assertEquals(false, args(steps2.get(0)).get("checked"));
    }

    @Test
    void nodeDragRecordsFxDragAndReplaysWithDenyCheck() throws Exception {
        Region source = new Region();
        source.setId("dragSource");
        source.setMinSize(50, 30);
        Label target = new Label("target");
        target.setId("dragTarget");
        target.setOnMouseReleased(e -> target.setText("dropped"));
        showOnly(new VBox(source, target));

        start();
        fireDragBetween(source, target);
        Map<String, Object> stopped = stop();
        List<Map<String, Object>> steps = steps(stopped);
        assertEquals(1, steps.size(), Json.write(stopped));
        assertEquals("fx_drag", tool(steps.get(0)));
        assertEquals("dragSource", args(steps.get(0)).get("selector"));
        assertEquals("dragTarget", args(steps.get(0)).get("target"));
        assertEquals("dropped", labelText("dragTarget"));

        TestUi.onFx(() -> target.setText(""));
        EndpointHttp.ok("/exec", "op", "drag", "selector", "dragSource", "target", "dragTarget");
        assertEquals("dropped", labelText("dragTarget"));

        DenyList.setDenyPatterns(List.of("#dragTarget"));
        try {
            start();
            fireDragBetween(source, target);
            Map<String, Object> denied = stop();
            assertEquals(0, steps(denied).size(), Json.write(denied));
            assertTrue(Json.write(denied).contains("NODE_DENIED"), Json.write(denied));
        } finally {
            DenyList.setDenyPatterns(null);
        }
    }

    private static void fireDragBetween(Node source, Node target) throws Exception {
        TestUi.onFx(() -> {
            Bounds sb = source.localToScene(source.getBoundsInLocal());
            Bounds tb = target.localToScene(target.getBoundsInLocal());
            double sx = sb.getCenterX();
            double sy = sb.getCenterY();
            double tx = tb.getCenterX();
            double ty = tb.getCenterY();
            Event.fireEvent(source, InputOps.mouseEvent(MouseEvent.MOUSE_PRESSED, sx, sy, sx, sy,
                    MouseButton.PRIMARY, 1, InputOps.Modifiers.NONE, true));
            Event.fireEvent(source, InputOps.mouseEvent(MouseEvent.DRAG_DETECTED, sx, sy, sx, sy,
                    MouseButton.PRIMARY, 1, InputOps.Modifiers.NONE, true));
            Event.fireEvent(source, InputOps.mouseEvent(MouseEvent.MOUSE_DRAGGED, sx, sy, sx, sy,
                    MouseButton.PRIMARY, 1, InputOps.Modifiers.NONE, true));
            Event.fireEvent(target, InputOps.mouseEvent(MouseEvent.MOUSE_RELEASED, tx, ty, tx, ty,
                    MouseButton.PRIMARY, 1, InputOps.Modifiers.NONE, false));
        });
    }

    @Test
    void canvasDragUsesCoordinateFallbackWithWarning() throws Exception {
        Canvas canvas = new Canvas(100, 80);
        canvas.setId("dragCanvas");
        showOnly(new VBox(canvas));
        start();
        TestUi.onFx(() -> {
            Bounds b = canvas.localToScene(canvas.getBoundsInLocal());
            double x1 = b.getMinX() + 10;
            double y1 = b.getMinY() + 10;
            double x2 = x1 + 30;
            double y2 = y1 + 20;
            Event.fireEvent(canvas, InputOps.mouseEvent(MouseEvent.MOUSE_PRESSED, x1, y1, x1, y1,
                    MouseButton.PRIMARY, 1, InputOps.Modifiers.NONE, true));
            Event.fireEvent(canvas, InputOps.mouseEvent(MouseEvent.DRAG_DETECTED, x1, y1, x1, y1,
                    MouseButton.PRIMARY, 1, InputOps.Modifiers.NONE, true));
            Event.fireEvent(canvas, InputOps.mouseEvent(MouseEvent.MOUSE_RELEASED, x2, y2, x2, y2,
                    MouseButton.PRIMARY, 1, InputOps.Modifiers.NONE, false));
        });
        Map<String, Object> stopped = stop();
        List<Map<String, Object>> steps = steps(stopped);
        assertEquals(1, steps.size(), Json.write(stopped));
        assertEquals("fx_robot_drag", tool(steps.get(0)));
        Map<String, Object> args = args(steps.get(0));
        assertEquals("title:Recorder Custom", args.get("window"));
        assertTrue(args.get("x1") instanceof Number && args.get("y1") instanceof Number
                && args.get("x2") instanceof Number && args.get("y2") instanceof Number, Json.write(stopped));
        List<?> warnings = (List<?>) plan(stopped).get("warnings");
        assertTrue(warnings != null && !warnings.isEmpty(), Json.write(stopped));
        assertTrue(Json.write(stopped).contains("DPI"), Json.write(stopped));
    }

    @Test
    void nonTextKeysAndShortcutsAreRecordedAndReplay() throws Exception {
        Region target = new Region();
        target.setId("keyTarget");
        target.setMinSize(80, 30);
        target.setFocusTraversable(true);
        Label label = new Label("");
        label.setId("keyStatus");
        target.setOnKeyPressed(e -> label.setText(e.getCode().name()
                + (e.isControlDown() ? "+CTRL" : "") + (e.isShiftDown() ? "+SHIFT" : "")));
        showOnly(new VBox(target, label));
        TestUi.onFx(target::requestFocus);
        assertTrue(FxThread.query(() -> target.getScene().getFocusOwner() == target), "focus owner");

        start();
        fireKey(target, KeyCode.F5, false, false, false, false);
        fireKey(target, KeyCode.S, true, true, false, false);
        fireKey(target, KeyCode.TAB, false, true, false, false);
        fireKey(target, KeyCode.A, false, false, false, false); // plain character, not a key step
        Map<String, Object> stopped = stop();
        List<Map<String, Object>> steps = steps(stopped);
        assertEquals(3, steps.size(), Json.write(stopped));
        assertEquals("fx_press_key", tool(steps.get(0)));
        assertEquals("F5", args(steps.get(0)).get("key"));
        assertFalse(args(steps.get(0)).containsKey("selector"));
        assertEquals("fx_hotkey", tool(steps.get(1)));
        assertEquals("CTRL+SHIFT+S", args(steps.get(1)).get("keys"));
        assertEquals("fx_press_key", tool(steps.get(2)));
        assertEquals("TAB", args(steps.get(2)).get("key"));
        assertEquals("SHIFT", args(steps.get(2)).get("modifiers"));

        TestUi.onFx(() -> label.setText(""));
        EndpointHttp.ok("/key", "key", "F5");
        assertEquals("F5", labelText("keyStatus"));
        TestUi.onFx(() -> label.setText(""));
        EndpointHttp.ok("/exec", "op", "hotkey", "keys", "CTRL+SHIFT+S");
        assertEquals("S+CTRL+SHIFT", labelText("keyStatus"));
    }

    @Test
    void realKeyTypedEventsCoalesceIntoOneTextStep() throws Exception {
        start();
        TestUi.onFx(() -> {
            TextField field = (TextField) Selectors.find("nameField");
            field.requestFocus();
            Event.fireEvent(field, new KeyEvent(KeyEvent.KEY_TYPED, "a", "", KeyCode.UNDEFINED,
                    false, false, false, false));
            Event.fireEvent(field, new KeyEvent(KeyEvent.KEY_TYPED, "b", "", KeyCode.UNDEFINED,
                    false, false, false, false));
        });
        focus("okButton");
        Map<String, Object> stopped = stop();
        List<Map<String, Object>> steps = steps(stopped);
        assertEquals(1, steps.size(), Json.write(stopped));
        assertEquals("fx_set_text", tool(steps.get(0)));
        assertEquals("nameField", args(steps.get(0)).get("selector"));
        assertEquals("ab", args(steps.get(0)).get("text"));
        assertEquals("focus", args(steps.get(0)).get("commit"));
    }

    @Test
    void asyncAppChangesAreIgnoredWhileSynchronousUserSideEffectsRecord() throws Exception {
        TextField field = new TextField();
        field.setId("sideField");
        ListView<String> list = new ListView<>(FXCollections.observableArrayList("a", "b"));
        list.setId("sideList");
        Button button = new Button("Side");
        button.setId("sideButton");
        button.setOnAction(e -> {
            field.setText("from click");
            list.getSelectionModel().select(1);
        });
        showOnly(new VBox(field, list, button));

        start();
        TestUi.onFx(() -> Platform.runLater(() -> {
            field.setText("async runLater");
            list.getSelectionModel().select(0);
        }));
        TestUi.onFx(() -> { });
        TestUi.onFx(() -> {
            Timeline timeline = new Timeline(new KeyFrame(Duration.millis(10), e -> field.setText("timeline")));
            timeline.play();
        });
        Thread.sleep(200);
        TestUi.onFx(() -> { });
        assertEquals(0L, ((Number) statusInfo().get("steps")).longValue(), Json.write(statusInfo()));

        click("sideButton");
        Map<String, Object> stopped = stop();
        List<Map<String, Object>> steps = steps(stopped);
        List<String> tools = new ArrayList<>();
        for (Map<String, Object> step : steps) {
            tools.add(tool(step));
        }
        assertTrue(tools.contains("fx_set_text"), Json.write(stopped));
        assertTrue(tools.contains("fx_select"), Json.write(stopped));
        assertTrue(tools.contains("fx_click"), Json.write(stopped));
        for (Map<String, Object> step : steps) {
            if ("fx_set_text".equals(tool(step))) {
                assertEquals("sideField", args(step).get("selector"));
                assertEquals("from click", args(step).get("text"));
            }
            if ("fx_select".equals(tool(step))) {
                assertEquals("sideList", args(step).get("selector"));
                assertEquals("b", args(step).get("value"));
            }
        }
    }

    @Test
    void multiSelectionRecordsRowsClearAndReplays() throws Exception {
        start();
        withUserInput("list", () -> {
            ListView<?> list = (ListView<?>) Selectors.find("list");
            list.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
            list.getSelectionModel().selectIndices(1, 2);
        });
        withUserInput("customers", () -> {
            TableView<?> table = (TableView<?>) Selectors.find("customers");
            table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
            table.getSelectionModel().selectIndices(0, 2);
        });
        withUserInput("orders", () -> {
            TreeView<?> tree = (TreeView<?>) Selectors.find("orders");
            tree.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
            tree.getSelectionModel().selectIndices(0, 1);
        });
        withUserInput("machines", () -> {
            TreeTableView<?> table = (TreeTableView<?>) Selectors.find("machines");
            table.getRoot().setExpanded(true);
            table.getRoot().getChildren().get(0).setExpanded(true);
            table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
            table.getSelectionModel().selectIndices(0, 1);
        });
        withUserInput("list", () -> ((ListView<?>) Selectors.find("list")).getSelectionModel().clearSelection());
        Map<String, Object> stopped = stop();
        List<Map<String, Object>> steps = steps(stopped);
        assertEquals(5, steps.size(), Json.write(stopped));
        assertEquals("fx_selection", tool(steps.get(0)));
        assertEquals("rows", args(steps.get(0)).get("action"));
        assertEquals("list", args(steps.get(0)).get("selector"));
        assertEquals("1,2", args(steps.get(0)).get("indices"));
        assertEquals("customers", args(steps.get(1)).get("selector"));
        assertEquals("0,2", args(steps.get(1)).get("indices"));
        assertEquals("orders", args(steps.get(2)).get("selector"));
        assertEquals("0,1", args(steps.get(2)).get("indices"));
        assertEquals("machines", args(steps.get(3)).get("selector"));
        assertEquals("0,1", args(steps.get(3)).get("indices"));
        assertEquals("clear", args(steps.get(4)).get("action"));
        assertEquals("list", args(steps.get(4)).get("selector"));

        TestUi.show();
        TestUi.onFx(() -> {
            TreeTableView<?> table = (TreeTableView<?>) Selectors.find("machines");
            table.getRoot().setExpanded(true);
            table.getRoot().getChildren().get(0).setExpanded(true);
        });
        for (Map<String, Object> step : steps) {
            Map<String, Object> args = args(step);
            if ("rows".equals(args.get("action"))) {
                EndpointHttp.ok("/exec", "op", "selectRows", "selector", String.valueOf(args.get("selector")),
                        "indices", String.valueOf(args.get("indices")), "force", "true");
            } else {
                EndpointHttp.ok("/exec", "op", "clearSelection", "selector",
                        String.valueOf(args.get("selector")));
            }
        }
        assertEquals(List.of(0, 2), selectedIndices("customers"));
        assertEquals(List.of(0, 1), selectedIndices("orders"));
        assertEquals(List.of(0, 1), selectedIndices("machines"));
    }

    private static List<Integer> selectedIndices(String selector) throws Exception {
        return FxThread.query(() -> new ArrayList<>(SelectionOps.selectionModel(Selectors.find(selector))
                .getSelectedIndices()));
    }

    @Test
    void menuItemsAddedAfterRecordingStartsAreRecorded() throws Exception {
        start();
        TestUi.onFx(() -> {
            MenuBar bar = (MenuBar) Selectors.find("menuBar");
            Menu file = bar.getMenus().get(0);
            MenuItem dynamic = new MenuItem("Dynamic");
            dynamic.setOnAction(e -> ((Labeled) Selectors.find("status")).setText("dynamic"));
            file.getItems().add(dynamic);
            dynamic.fire();

            MenuButton actions = (MenuButton) Selectors.find("actionsMenu");
            MenuItem dynamicButton = new MenuItem("DynNuke");
            dynamicButton.setOnAction(e -> ((Labeled) Selectors.find("status")).setText("dyn-nuke"));
            actions.getItems().add(dynamicButton);
            dynamicButton.fire();

            ContextMenu context = ((TextField) Selectors.find("nameField")).getContextMenu();
            context.getItems().add(new MenuItem("DynContext"));
            context.getItems().get(context.getItems().size() - 1).fire();
        });
        Map<String, Object> stopped = stop();
        List<Map<String, Object>> steps = steps(stopped);
        assertEquals(3, steps.size(), Json.write(stopped));
        assertEquals("fx_menu", tool(steps.get(0)));
        assertEquals("menuBar", args(steps.get(0)).get("selector"));
        assertEquals("File > Dynamic", args(steps.get(0)).get("path"));
        assertEquals("fx_click_menu", tool(steps.get(1)));
        assertEquals("actionsMenu", args(steps.get(1)).get("selector"));
        assertEquals("DynNuke", args(steps.get(1)).get("path"));
        assertEquals("fx_context_menu", tool(steps.get(2)));
        assertEquals("nameField", args(steps.get(2)).get("selector"));
        assertEquals("DynContext", args(steps.get(2)).get("item"));

        TestUi.onFx(() -> ((Labeled) Selectors.find("status")).setText(""));
        EndpointHttp.ok("/exec", "op", "menu", "selector", "menuBar", "path", "File > Dynamic");
        assertEquals("dynamic", status());
        EndpointHttp.ok("/exec", "op", "menu", "selector", "actionsMenu", "path", "DynNuke");
        assertEquals("dyn-nuke", status());
    }

    @Test
    void popupMenuClicksResolveTheMenuItemAtClickTime() throws Exception {
        start();
        TestUi.onFx(() -> {
            TextField name = (TextField) Selectors.find("nameField");
            ContextMenu menu = name.getContextMenu();
            menu.show(name, javafx.geometry.Side.BOTTOM, 0, 0);
        });
        TestUi.onFx(() -> {
            for (Window window : new ArrayList<>(Window.getWindows())) {
                if (window instanceof ContextMenu && window.isShowing()) {
                    ContextMenu menu = (ContextMenu) window;
                    Parent root = menu.getScene().getRoot();
                    root.applyCss();
                    root.layout();
                    Node container = root.lookup(".menu-item");
                    assertTrue(container != null, "context menu item node");
                    Event.fireEvent(container, InputOps.mouseEvent(MouseEvent.MOUSE_CLICKED, 0, 0, 0, 0,
                            MouseButton.PRIMARY, 1, InputOps.Modifiers.NONE, false));
                    menu.hide();
                    return;
                }
            }
            throw new AssertionError("context menu popup was not showing");
        });
        Map<String, Object> stopped = stop();
        List<Map<String, Object>> steps = steps(stopped);
        assertEquals(1, steps.size(), Json.write(stopped));
        assertEquals("fx_context_menu", tool(steps.get(0)));
        assertEquals("nameField", args(steps.get(0)).get("selector"));
        assertEquals("Shout", args(steps.get(0)).get("item"));
    }

    @Test
    void webViewClicksUseSemanticDomSelectorAndReplay() throws Exception {
        Throwable[] nativeProblem = new Throwable[1];
        Stage[] stageRef = new Stage[1];
        TestUi.onFx(() -> {
            for (Window window : new ArrayList<>(Window.getWindows())) {
                window.hide();
            }
            try {
                Node web = (Node) Class.forName("javafx.scene.web.WebView").getConstructor().newInstance();
                web.setId("web");
                Object engine = Reflect.invoke(web, "getEngine");
                Reflect.invoke(engine, "loadContent", "<html><body style='margin:0'>"
                        + "<button id='b' style='position:absolute;left:0;top:0;width:160px;height:120px;"
                        + "margin:0;border:0' onclick=\"document.getElementById('msg').textContent='clicked'\">B</button>"
                        + "<p id='msg'>hello</p></body></html>");
                Stage stage = new Stage();
                stage.setTitle("Web Recorder");
                stage.setScene(new Scene(new javafx.scene.layout.StackPane(web), 400, 300));
                stage.show();
                stage.requestFocus();
                stage.getScene().getRoot().applyCss();
                stage.getScene().getRoot().layout();
                stageRef[0] = stage;
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            } catch (LinkageError e) {
                nativeProblem[0] = e;
            }
        });
        Assumptions.assumeTrue(nativeProblem[0] == null, "WebView not available here: " + nativeProblem[0]);
        Stage stage = stageRef[0];
        try {
            long end = System.currentTimeMillis() + 10_000;
            boolean ready = false;
            while (System.currentTimeMillis() < end) {
                String hit = FxThread.query(() -> {
                    Node web = Selectors.find("web");
                    Object engine = Reflect.invoke(web, "getEngine");
                    String state = String.valueOf(((javafx.concurrent.Worker<?>) Reflect.invoke(engine, "getLoadWorker")).getState());
                    if (!"SUCCEEDED".equals(state)) {
                        return "";
                    }
                    // WebKit can finish the load before the page has a layout on macOS; wait until the button is hittable.
                    Object elementId = Reflect.invoke(engine, "executeScript",
                            "(function(){var e=document.elementFromPoint(10,10);return e&&e.id?e.id:'';})()");
                    return elementId instanceof String ? (String) elementId : "";
                });
                if ("b".equals(hit)) {
                    ready = true;
                    break;
                }
                Thread.sleep(50);
            }
            assertTrue(ready, "WebView page did not become laid out in time");
            start();
            TestUi.onFx(() -> {
                Node web = Selectors.find("web");
                javafx.geometry.Point2D scene = web.localToScene(10, 10);
                Event.fireEvent(web, InputOps.mouseEvent(MouseEvent.MOUSE_CLICKED, scene.getX(), scene.getY(),
                        scene.getX(), scene.getY(), MouseButton.PRIMARY, 1, InputOps.Modifiers.NONE, false));
            });
            Map<String, Object> stopped = stop();
            List<Map<String, Object>> steps = steps(stopped);
            assertEquals(1, steps.size(), Json.write(stopped));
            assertEquals("fx_web", tool(steps.get(0)));
            Map<String, Object> args = args(steps.get(0));
            assertEquals("web", args.get("selector"));
            assertEquals("click", args.get("action"));
            assertEquals("#b", args.get("css"));
            EndpointHttp.ok("/exec", "op", "webClick", "selector", "web", "css", "#b");
            String after = EndpointHttp.ok("/exec", "op", "webQuery", "selector", "web", "css", "#msg",
                    "property", "textContent");
            assertTrue(after.contains("\"value\":\"clicked\""), after);

            // with no DOM element under the point the recorder falls back to relative viewport coordinates
            start();
            TestUi.onFx(() -> {
                Node web = Selectors.find("web");
                Reflect.invoke(Reflect.invoke(web, "getEngine"), "executeScript",
                        "document.documentElement.remove();");
                javafx.geometry.Point2D scene = web.localToScene(10, 10);
                Event.fireEvent(web, InputOps.mouseEvent(MouseEvent.MOUSE_CLICKED, scene.getX(), scene.getY(),
                        scene.getX(), scene.getY(), MouseButton.PRIMARY, 1, InputOps.Modifiers.NONE, false));
            });
            Map<String, Object> fallback = stop();
            List<Map<String, Object>> fallbackSteps = steps(fallback);
            assertEquals(1, fallbackSteps.size(), Json.write(fallback));
            assertEquals("fx_web", tool(fallbackSteps.get(0)));
            assertEquals("execute", args(fallbackSteps.get(0)).get("action"));
            String script = String.valueOf(args(fallbackSteps.get(0)).get("script"));
            assertTrue(script.contains("clientX:x"), script);
            assertTrue(Json.write(fallback).contains("\"warnings\""), Json.write(fallback));
            assertTrue(Json.write(fallback).contains("relative viewport"), Json.write(fallback));
        } finally {
            TestUi.onFx(stage::close);
        }
    }
}
