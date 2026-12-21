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
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static io.github.dbuedenbender.fxpilot.EndpointHttp.*;
import static org.junit.jupiter.api.Assertions.*;

/** Table cells as the user sees them, and selectors while a modal dialog blocks the windows behind it. */
class EndpointShownTextTest extends UiTestBase {

    private static final String[] STATUS = {"Queued", "Running", "Aborted"};

    @SuppressWarnings("unchecked")
    private static Map<String, Object> json(String body) {
        return (Map<String, Object>) Json.parse(body);
    }

    /** A table with an Integer status column that a cell factory shows as a word; most rows are off screen. */
    private static void showOrders() throws Exception {
        TestUi.onFx(() -> {
            TableView<int[]> table = new TableView<>();
            table.setId("statusOrders");
            TableColumn<int[], Integer> id = new TableColumn<>("Id");
            id.setCellValueFactory(c -> new SimpleIntegerProperty(c.getValue()[0]).asObject());
            TableColumn<int[], Integer> status = new TableColumn<>("Status");
            status.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue()[1]));
            status.setCellFactory(c -> new TableCell<int[], Integer>() {
                @Override
                protected void updateItem(Integer item, boolean empty) {
                    super.updateItem(item, empty);
                    setText(empty || item == null ? null : STATUS[item]);
                }
            });
            table.getColumns().add(id);
            table.getColumns().add(status);
            for (int i = 0; i < 200; i++) {
                table.getItems().add(new int[]{i, i == 150 ? 2 : i % 2});
            }
            Stage stage = new Stage();
            stage.setTitle("Orders");
            stage.setScene(new Scene(new VBox(table), 300, 150));
            stage.show();
        });
    }

    @Test
    void tableRowsShowTheTextOfTheCellFactoryAlsoOffScreen() throws Exception {
        showOrders();
        Map<String, Object> rows = json(read("/exec", "op", "tableRows", "selector", "statusOrders", "from", "149", "to", "151"));
        assertEquals(List.of("149 | Running", "150 | Aborted", "151 | Running"), rows.get("rows"));

        Map<String, Object> raw = json(read("/exec", "op", "tableRows", "selector", "statusOrders", "from", "150", "to", "150",
                "raw", "true"));
        assertEquals(List.of("150 | 2"), raw.get("rows"));

        // where matches the shown text and, for older plans, the raw value
        assertEquals(List.of(150L), json(read("/exec", "op", "tableRows", "selector", "statusOrders", "limit", "1",
                "where", "Status=Aborted")).get("matches"));
        assertEquals(List.of(150L), json(read("/exec", "op", "tableRows", "selector", "statusOrders", "limit", "1",
                "where", "Status=2")).get("matches"));
    }

    @Test
    void cellNodeInfoAndSelectUseTheShownTextToo() throws Exception {
        showOrders();
        Map<String, Object> cell = json(read("/exec", "op", "tableCell", "selector", "statusOrders", "row", "Status=Aborted",
                "column", "Status"));
        assertEquals("Aborted", cell.get("value"));
        assertEquals(150L, ((Number) cell.get("row")).longValue());
        Map<String, Object> rawCell = json(read("/exec", "op", "tableCell", "selector", "statusOrders", "row", "150",
                "column", "Status", "raw", "true"));
        assertEquals(2L, ((Number) rawCell.get("value")).longValue());

        HttpResponse<String> select = post("/select", "selector", "statusOrders", "value", "150 | Aborted");
        assertEquals(200, select.statusCode(), select.body());
        // node info stays cheap: it lists the model values and runs no cell factory
        Map<String, Object> node = json(read("/node", "selector", "statusOrders"));
        assertEquals("150 | 2", node.get("selectedRow"));
        assertEquals("0 | 0", ((List<?>) node.get("items")).get(0));

        // the raw row text, as fx_get_node lists it, selects as well
        HttpResponse<String> rawSelect = post("/select", "selector", "statusOrders", "value", "151 | 1");
        assertEquals(200, rawSelect.statusCode(), rawSelect.body());
        assertEquals("151 | 1", json(read("/node", "selector", "statusOrders")).get("selectedRow"));
    }

    /** A free-text State column whose cell factory shows two machine codes as words. */
    private static void showStates() throws Exception {
        TestUi.onFx(() -> {
            TableView<String[]> table = new TableView<>();
            table.setId("states");
            TableColumn<String[], String> id = new TableColumn<>("Id");
            id.setCellValueFactory(c -> new javafx.beans.property.SimpleStringProperty(c.getValue()[0]));
            TableColumn<String[], String> state = new TableColumn<>("State");
            state.setCellValueFactory(c -> new javafx.beans.property.SimpleStringProperty(c.getValue()[1]));
            state.setCellFactory(c -> new TableCell<String[], String>() {
                @Override
                protected void updateItem(String item, boolean empty) {
                    super.updateItem(item, empty);
                    setText(empty || item == null ? null
                            : "ABORTED_BY_PLC".equals(item) ? "Aborted" : "RUN_X".equals(item) ? "Running" : item);
                }
            });
            table.getColumns().add(id);
            table.getColumns().add(state);
            table.getItems().add(new String[]{"a", "Queued"});
            table.getItems().add(new String[]{"b", "ABORTED_BY_PLC"});
            table.getItems().add(new String[]{"c", "Aborted"});
            table.getItems().add(new String[]{"d", "RUN_X"});
            Stage stage = new Stage();
            stage.setTitle("States");
            stage.setScene(new Scene(new VBox(table), 300, 200));
            stage.show();
        });
    }

    @Test
    void rawValuesWinOverTheShownTextSoOlderLookupsStayUniqueAndUnchanged() throws Exception {
        showStates();
        // row b shows "Aborted" too, but row c has the raw value: the raw match wins, no NODE_AMBIGUOUS
        Map<String, Object> cell = json(read("/exec", "op", "tableCell", "selector", "states", "row", "State=Aborted",
                "column", "Id"));
        assertEquals("c", cell.get("value"));
        assertEquals(List.of(2L), json(read("/exec", "op", "tableRows", "selector", "states", "where", "State=Aborted"))
                .get("matches"));
        // no raw value is "Running": the shown text finds row d
        assertEquals(List.of(3L), json(read("/exec", "op", "tableRows", "selector", "states", "where", "State=Running"))
                .get("matches"));
        assertEquals(List.of(), json(read("/exec", "op", "tableRows", "selector", "states", "where", "State=Running",
                "raw", "true")).get("matches"));

        // fx_select: raw row text first (row b's shown "b | Aborted" contains "Abort" too, row c's raw text wins)
        assertEquals(200, post("/select", "selector", "states", "value", "Abort").statusCode());
        assertEquals("c | Aborted", json(read("/node", "selector", "states")).get("selectedRow"));
        assertEquals(200, post("/select", "selector", "states", "value", "d | Running").statusCode());
        assertEquals("d | RUN_X", json(read("/node", "selector", "states")).get("selectedRow"));
    }

    @Test
    void selectReplacesTheSelectionOfAMultiSelectControlLikeAPlainClick() throws Exception {
        TestUi.onFx(() -> {
            TableView<?> table = (TableView<?>) Selectors.find("customers");
            table.getSelectionModel().setSelectionMode(javafx.scene.control.SelectionMode.MULTIPLE);
            table.getSelectionModel().select(0);
            javafx.scene.control.ListView<?> list = (javafx.scene.control.ListView<?>) Selectors.find("list");
            list.getSelectionModel().setSelectionMode(javafx.scene.control.SelectionMode.MULTIPLE);
            list.getSelectionModel().select(0);
            javafx.scene.control.TreeView<?> tree = (javafx.scene.control.TreeView<?>) Selectors.find("orders");
            tree.getSelectionModel().setSelectionMode(javafx.scene.control.SelectionMode.MULTIPLE);
            tree.getSelectionModel().select(1);
        });
        assertEquals(200, post("/select", "selector", "customers", "value", "Acme | DE").statusCode());
        assertEquals(200, post("/select", "selector", "list", "value", "gamma").statusCode());
        assertEquals(200, post("/select", "selector", "orders", "value", "Order 1002").statusCode());
        TestUi.onFx(() -> {
            assertEquals(List.of(1), List.copyOf(((TableView<?>) Selectors.find("customers")).getSelectionModel()
                    .getSelectedIndices()));
            assertEquals(List.of(2), List.copyOf(((javafx.scene.control.ListView<?>) Selectors.find("list"))
                    .getSelectionModel().getSelectedIndices()));
            javafx.scene.control.TreeView<?> tree = (javafx.scene.control.TreeView<?>) Selectors.find("orders");
            assertEquals(1, tree.getSelectionModel().getSelectedItems().size());
            assertEquals("Order 1002", tree.getSelectionModel().getSelectedItem().getValue());
        });
    }

    @Test
    void cellOfAGroupHeaderColumnAnswersItsValue() throws Exception {
        HttpResponse<String> r = get("/exec", "op", "tableCell", "selector", "people", "row", "0", "column", "Full Name");
        assertEquals(200, r.statusCode(), r.body());
        assertNull(json(r.body()).get("value"));
    }

    @Test
    void readingATableBeingEditedFiresNoEditEvents() throws Exception {
        showOrders();
        int[] starts = new int[1];
        int[] cancels = new int[1];
        TestUi.onFx(() -> {
            @SuppressWarnings("unchecked")
            TableView<int[]> table = (TableView<int[]>) Selectors.find("statusOrders");
            @SuppressWarnings("unchecked")
            TableColumn<int[], Integer> status = (TableColumn<int[], Integer>) table.getColumns().get(1);
            table.setEditable(true);
            status.setOnEditStart(e -> starts[0]++);
            status.setOnEditCancel(e -> cancels[0]++);
            table.edit(1, status);
        });
        TestUi.onFx(() -> {
            starts[0] = 0;
            cancels[0] = 0;
        });
        json(read("/exec", "op", "tableRows", "selector", "statusOrders", "from", "0", "to", "5"));
        json(read("/exec", "op", "tableCell", "selector", "statusOrders", "row", "1", "column", "Status"));
        TestUi.onFx(() -> {
            assertEquals(0, starts[0], "onEditStart");
            assertEquals(0, cancels[0], "onEditCancel");
            @SuppressWarnings("unchecked")
            TableView<int[]> table = (TableView<int[]>) Selectors.find("statusOrders");
            assertNotNull(table.getEditingCell(), "the user's edit is still open");
        });
    }

    @Test
    void aCellThatFailsForOneItemFallsBackToItsRawValueOnlyForThatRow() throws Exception {
        showOrders();
        TestUi.onFx(() -> {
            @SuppressWarnings("unchecked")
            TableView<int[]> table = (TableView<int[]>) Selectors.find("statusOrders");
            @SuppressWarnings("unchecked")
            TableColumn<int[], Integer> status = (TableColumn<int[], Integer>) table.getColumns().get(1);
            status.setCellFactory(c -> new TableCell<int[], Integer>() {
                @Override
                protected void updateItem(Integer item, boolean empty) {
                    super.updateItem(item, empty);
                    if (!empty && item != null && item == 2) {
                        throw new IllegalStateException("broken item");
                    }
                    setText(empty || item == null ? null : STATUS[item]);
                }
            });
        });
        Map<String, Object> rows = json(read("/exec", "op", "tableRows", "selector", "statusOrders", "from", "149", "to", "151"));
        assertEquals(List.of("149 | Running", "150 | 2", "151 | Running"), rows.get("rows"));
    }

    @Test
    void tableRowsFollowAModelChangeBeforeTheNextLayoutPass() throws Exception {
        showOrders();
        assertEquals(List.of("0 | Queued"), json(read("/exec", "op", "tableRows", "selector", "statusOrders", "to", "0")).get("rows"));
        TestUi.onFx(() -> {
            @SuppressWarnings("unchecked")
            TableView<int[]> table = (TableView<int[]>) Selectors.find("statusOrders");
            table.getItems().set(0, new int[]{0, 2});
            // read in the same pulse, before the rendered cells follow
            assertEquals("Aborted", TableGrid.grid(table).cell(0, 1));
        });
    }

    /** A plain window and an application-modal dialog that both have a button "Twin"; the dialog is shown last. */
    private static void showModalOverWindow() throws Exception {
        TestUi.onFx(() -> {
            Button behind = new Button("Twin");
            behind.setId("behindTwin");
            behind.setTooltip(new Tooltip("Twin hint"));
            Stage window = new Stage();
            window.setTitle("Behind");
            window.setScene(new Scene(new VBox(behind), 200, 100));
            window.show();

            Button front = new Button("Twin");
            front.setId("dialogTwin");
            front.setTooltip(new Tooltip("Twin hint"));
            Stage dialog = new Stage();
            dialog.initModality(Modality.APPLICATION_MODAL);
            dialog.setTitle("Pick");
            dialog.setScene(new Scene(new VBox(front), 200, 100));
            dialog.show();
        });
    }

    @Test
    void selectorsPreferTheModalDialogOverTheWindowsItBlocks() throws Exception {
        showModalOverWindow();
        Map<String, Object> found = json(read("/matches", "selector", "text=Twin"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> matches = (List<Map<String, Object>>) found.get("matches");
        assertEquals(2, matches.size());
        assertEquals("dialogTwin", matches.get(0).get("id"));
        assertEquals("behindTwin", matches.get(1).get("id"));

        HttpResponse<String> click = post("/click", "selector", "text=Twin");
        assertEquals(200, click.statusCode(), click.body());
        Map<String, Object> clicked = json(click.body());
        assertEquals("dialogTwin", ((Map<?, ?>) clicked.get("node")).get("id"));
        assertNull(clicked.get("blockedBy"), click.body());
    }

    @Test
    void tooltipSelectorsPreferTheModalDialogOverTheWindowsItBlocks() throws Exception {
        showModalOverWindow();
        Map<String, Object> found = json(read("/matches", "selector", "tooltip=Twin hint"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> matches = (List<Map<String, Object>>) found.get("matches");
        assertEquals(2, matches.size());
        assertEquals("dialogTwin", matches.get(0).get("id"));
        assertEquals("behindTwin", matches.get(1).get("id"));
    }

    @Test
    void tableTooSlowFailsWithStableCode() throws Exception {
        showOrders();
        TestUi.onFx(() -> {
            @SuppressWarnings("unchecked")
            TableView<int[]> table = (TableView<int[]>) Selectors.find("statusOrders");
            TableGrid.Grid grid = TableGrid.grid(table, 0L);
            try {
                Thread.sleep(2);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            FxPilotException error = assertThrows(FxPilotException.class, () -> grid.cell(0, 0));
            assertEquals(422, error.status);
            assertEquals(Codes.TABLE_TOO_SLOW, error.code);
            assertTrue(error.getMessage().contains("raw=true"), error.getMessage());
        });
    }

    @Test
    void anActionBehindTheModalDialogWarns() throws Exception {
        showModalOverWindow();
        HttpResponse<String> click = post("/click", "selector", "behindTwin");
        assertEquals(200, click.statusCode(), click.body());
        Map<String, Object> clicked = json(click.body());
        assertEquals("Pick", clicked.get("blockedBy"), click.body());
        assertTrue(String.valueOf(clicked.get("warning")).contains("behind the open modal dialog 'Pick'"), click.body());
    }

    @Test
    void withoutModalDialogTheOrderStaysTheSame() throws Exception {
        TestUi.onFx(() -> {
            Button other = new Button("Twin");
            other.setId("otherTwin");
            Stage window = new Stage();
            window.setTitle("Other");
            window.setScene(new Scene(new VBox(other), 200, 100));
            window.show();
            Button later = new Button("Twin");
            later.setId("laterTwin");
            Stage second = new Stage();
            second.setTitle("Later");
            second.setScene(new Scene(new VBox(later), 200, 100));
            second.show();
        });
        HttpResponse<String> click = post("/click", "selector", "laterTwin");
        assertNull(json(click.body()).get("blockedBy"), click.body());
        Map<String, Object> found = json(read("/matches", "selector", "text=Twin"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> matches = (List<Map<String, Object>>) found.get("matches");
        assertEquals("otherTwin", matches.get(0).get("id"));
    }
}
