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

import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.control.cell.ComboBoxTableCell;
import javafx.scene.control.cell.PropertyValueFactory;
import javafx.scene.control.cell.TextFieldTableCell;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.StringConverter;
import javafx.util.converter.IntegerStringConverter;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static io.github.dbuedenbender.fxpilot.EndpointHttp.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Trees that load on demand, typed cells, check menu items, shown item texts and missing selection models. */
class EndpointControlsTest extends UiTestBase {

    enum State { NEW, DONE }

    /** An entry whose toString() is not what the user reads. */
    static final class Country {
        final String code;
        final String name;

        Country(String code, String name) {
            this.code = code;
            this.name = name;
        }

        @Override
        public String toString() {
            return "Country#" + code;
        }
    }

    /** Equal by code, so two entries of a list can be equal. */
    static final class Twin {
        @Override
        public boolean equals(Object o) {
            return o instanceof Twin;
        }

        @Override
        public int hashCode() {
            return 1;
        }

        @Override
        public String toString() {
            return "twin";
        }
    }

    public static final class Order {
        private LocalDate due;

        public LocalDate getDue() {
            return due;
        }

        public void setDue(LocalDate due) {
            this.due = due;
        }
    }

    /** Loads two children per item on the first getChildren(), without an end, like a file system tree. */
    static final class LazyItem extends TreeItem<String> {
        private final AtomicInteger loads;
        private boolean loaded;

        LazyItem(String value, AtomicInteger loads) {
            super(value);
            this.loads = loads;
        }

        @Override
        public boolean isLeaf() {
            return false;
        }

        @Override
        public ObservableList<TreeItem<String>> getChildren() {
            if (!loaded) {
                loaded = true;
                loads.incrementAndGet();
                super.getChildren().add(new LazyItem(getValue() + "/a", loads));
                super.getChildren().add(new LazyItem(getValue() + "/b", loads));
            }
            return super.getChildren();
        }
    }

    private static <T extends Node> T show(T node) throws Exception {
        node.setId("probe");
        TestUi.onFx(() -> {
            for (Window w : new ArrayList<>(Window.getWindows())) {
                if (w instanceof Stage) {
                    w.getScene().setRoot(new VBox(node, new Button("after")));
                    // the skins, which handle key events, otherwise appear with the next pulse only
                    w.getScene().getRoot().applyCss();
                    w.getScene().getRoot().layout();
                }
            }
        });
        return node;
    }

    private static <T> T fx(java.util.concurrent.Callable<T> read) throws Exception {
        java.util.concurrent.FutureTask<T> task = new java.util.concurrent.FutureTask<>(read);
        javafx.application.Platform.runLater(task);
        return task.get(10, TimeUnit.SECONDS);
    }

    // ---------------------------------------------------------------- lazy trees

    @Test
    void readingATreeDoesNotLoadCollapsedBranches() throws Exception {
        AtomicInteger loads = new AtomicInteger();
        LazyItem root = new LazyItem("r", loads);
        root.setExpanded(true);
        TreeView<String> tree = show(new TreeView<>(root));
        fx(() -> 0);
        int before = loads.get();
        String node = read("/node", "selector", "probe");
        read("/tree");
        assertEquals(before, loads.get(), "a read must not load children");
        assertTrue(node.contains("\"expandedItems\":[\"r\"]"), node);
        assertTrue(node.contains("r/a") && node.contains("r/b"), node);

        TestUi.onFx(() -> root.setExpanded(false));
        assertTrue(read("/node", "selector", "probe").contains("\"expandedItems\":[]"));
        assertSame(root, tree.getRoot());
    }

    @Test
    void readingATreeTableDoesNotLoadCollapsedBranches() throws Exception {
        AtomicInteger loads = new AtomicInteger();
        LazyItem root = new LazyItem("r", loads);
        root.setExpanded(true);
        TreeTableView<String> table = new TreeTableView<>(root);
        table.setShowRoot(false);
        show(table);
        fx(() -> 0);
        int before = loads.get();
        read("/node", "selector", "probe");
        assertEquals(before, loads.get());
    }

    @Test
    void searchingALazyTreePrefersLoadedItemsAndEnds() throws Exception {
        AtomicInteger loads = new AtomicInteger();
        LazyItem root = new LazyItem("r", loads);
        root.setExpanded(true);
        TreeView<String> tree = show(new TreeView<>(root));
        fx(() -> 0);
        int before = loads.get();
        ok("/select", "selector", "probe", "value", "r/b");
        assertEquals("r/b", fx(() -> tree.getSelectionModel().getSelectedItem().getValue()));
        assertTrue(loads.get() <= before + 2, "loads: " + loads.get());

        ok("/select", "selector", "probe", "value", "r/a/a/a");
        assertEquals("r/a/a/a", fx(() -> tree.getSelectionModel().getSelectedItem().getValue()));

        var missing = post("/select", "selector", "probe", "value", "nowhere");
        assertError(missing, 404, "TREE_ITEM_NOT_FOUND");
        assertTrue(missing.body().contains("collapsed branches"), missing.body());
        assertError(post("/expand", "selector", "probe", "value", "nowhere"), 404, "TREE_ITEM_NOT_FOUND");
        assertTrue(loads.get() < 5000, "loads: " + loads.get());
    }

    @Test
    void collapsedPlainBranchesAreStillListedAndFound() throws Exception {
        TreeItem<String> root = new TreeItem<>("root");
        TreeItem<String> branch = new TreeItem<>("branch");
        branch.getChildren().add(new TreeItem<>("leaf"));
        root.getChildren().add(branch);
        TreeView<String> tree = show(new TreeView<>(root));
        assertTrue(read("/node", "selector", "probe").contains("leaf"));
        ok("/select", "selector", "probe", "value", "leaf");
        assertEquals("leaf", fx(() -> tree.getSelectionModel().getSelectedItem().getValue()));
    }

    // ---------------------------------------------------------------- typed cells

    private static <V> TableView<ObjectProperty<V>> typedTable(V value) throws Exception {
        TableView<ObjectProperty<V>> table = new TableView<>();
        table.setEditable(true);
        TableColumn<ObjectProperty<V>, V> column = new TableColumn<>("Value");
        column.setCellValueFactory(c -> c.getValue());
        table.getColumns().add(column);
        table.getItems().add(new SimpleObjectProperty<>(value));
        return show(table);
    }

    private static java.net.http.HttpResponse<String> set(String value) throws Exception {
        return post("/exec", "op", "tableCellSet", "selector", "probe", "row", "0", "column", "Value", "value", value);
    }

    private static <V> void assertSet(V from, String text, V to) throws Exception {
        TableView<ObjectProperty<V>> table = typedTable(from);
        var r = set(text);
        assertEquals(200, r.statusCode(), r.body());
        Object actual = fx(() -> (Object) table.getItems().get(0).get());
        assertEquals(to, actual);
    }

    @Test
    void cellSetConvertsToTheTypeOfTheColumn() throws Exception {
        assertSet(1, "42", 42);
        assertSet(1L, "42", 42L);
        assertSet(1.5, "2.5", 2.5);
        assertSet(new BigDecimal("1.10"), "2.20", new BigDecimal("2.20"));
        assertSet(LocalDate.of(2026, 1, 1), "2026-12-01", LocalDate.of(2026, 12, 1));
        assertSet(false, "true", true);
        assertSet(State.NEW, "DONE", State.DONE);
        assertSet("old", "new", "new");
        assertSet(LocalDate.of(2026, 1, 1), "", null);
    }

    @Test
    void cellSetRejectsWhatTheColumnCannotHold() throws Exception {
        TableView<ObjectProperty<Integer>> numbers = typedTable(7);
        assertError(set("seven"), 400, "INVALID_VALUE");
        assertEquals(7, fx(() -> (Object) numbers.getItems().get(0).get()));
        typedTable(State.NEW);
        assertError(set("LOST"), 400, "INVALID_VALUE");
        typedTable(LocalDate.of(2026, 1, 1));
        assertError(set("01.12.2026"), 400, "INVALID_VALUE");
        typedTable(true);
        assertError(set("yes"), 400, "INVALID_VALUE");
        TableView<ObjectProperty<Object>> unknown = typedTable(null);
        assertError(set("x"), 400, "INVALID_VALUE");
        assertNull(fx(() -> unknown.getItems().get(0).get()));
    }

    @Test
    void cellSetFindsTheTypeOfAnEmptyCell() throws Exception {
        TableView<ObjectProperty<Integer>> byOtherRow = typedTable(null);
        TestUi.onFx(() -> byOtherRow.getItems().add(new SimpleObjectProperty<>(3)));
        assertEquals(200, set("5").statusCode());
        assertEquals(5, fx(() -> (Object) byOtherRow.getItems().get(0).get()));

        TableView<ObjectProperty<Integer>> byConverter = typedTable(null);
        TestUi.onFx(() -> column(byConverter).setCellFactory(TextFieldTableCell.forTableColumn(new IntegerStringConverter())));
        assertEquals(200, set("6").statusCode());
        assertEquals(6, fx(() -> (Object) byConverter.getItems().get(0).get()));
        assertError(set("six"), 400, "INVALID_VALUE");

        TableView<ObjectProperty<State>> byChoice = typedTable(null);
        TestUi.onFx(() -> column(byChoice).setCellFactory(ComboBoxTableCell.forTableColumn(State.values())));
        assertEquals(200, set("DONE").statusCode());
        assertEquals(State.DONE, fx(() -> (Object) byChoice.getItems().get(0).get()));

        TableView<Order> beans = new TableView<>();
        beans.setEditable(true);
        TableColumn<Order, LocalDate> due = new TableColumn<>("Value");
        due.setCellValueFactory(new PropertyValueFactory<>("due"));
        due.setOnEditCommit(e -> e.getRowValue().setDue(e.getNewValue()));
        beans.getColumns().add(due);
        beans.getItems().add(new Order());
        show(beans);
        var r = set("2026-12-01");
        assertEquals(200, r.statusCode(), r.body());
        assertEquals(LocalDate.of(2026, 12, 1), fx(() -> beans.getItems().get(0).getDue()));
    }

    @SuppressWarnings("unchecked")
    private static <V> TableColumn<ObjectProperty<V>, V> column(TableView<ObjectProperty<V>> table) {
        return (TableColumn<ObjectProperty<V>, V>) table.getColumns().get(0);
    }

    @Test
    void aPrimitiveColumnCannotBeEmptied() throws Exception {
        TableView<SimpleIntegerProperty> table = new TableView<>();
        table.setEditable(true);
        TableColumn<SimpleIntegerProperty, Number> column = new TableColumn<>("Value");
        column.setCellValueFactory(c -> c.getValue());
        table.getColumns().add(column);
        table.getItems().add(new SimpleIntegerProperty(4));
        show(table);
        assertError(set(""), 400, "INVALID_VALUE");
        assertEquals(200, set("9").statusCode());
        assertEquals(9, fx(() -> table.getItems().get(0).get()));
    }

    @Test
    void treeTableCellSetConvertsToo() throws Exception {
        TreeTableView<ObjectProperty<Integer>> table = new TreeTableView<>(new TreeItem<>(new SimpleObjectProperty<>(1)));
        table.setEditable(true);
        TreeTableColumn<ObjectProperty<Integer>, Integer> column = new TreeTableColumn<>("Value");
        column.setCellValueFactory(c -> c.getValue().getValue());
        table.getColumns().add(column);
        show(table);
        assertEquals(200, set("8").statusCode());
        assertEquals(8, fx(() -> (Object) table.getRoot().getValue().get()));
        assertError(set("x"), 400, "INVALID_VALUE");
    }

    @Test
    void editableComboBoxConvertsTheText() throws Exception {
        ComboBox<Integer> withConverter = new ComboBox<>(FXCollections.observableArrayList(1, 2));
        withConverter.setEditable(true);
        withConverter.setConverter(new IntegerStringConverter());
        show(withConverter);
        ok("/select", "selector", "probe", "value", "17");
        assertEquals(17, fx(() -> (Object) withConverter.getValue()));
        assertError(post("/select", "selector", "probe", "value", "many"), 400, "INVALID_VALUE");
        assertEquals(17, fx(() -> (Object) withConverter.getValue()));

        ComboBox<Integer> defaultConverter = new ComboBox<>(FXCollections.observableArrayList(1, 2));
        defaultConverter.setEditable(true);
        show(defaultConverter);
        ok("/select", "selector", "probe", "value", "18");
        assertEquals(18, fx(() -> (Object) defaultConverter.getValue()));

        ComboBox<String> text = new ComboBox<>(FXCollections.observableArrayList("a"));
        text.setEditable(true);
        show(text);
        ok("/select", "selector", "probe", "value", "free");
        assertEquals("free", fx(text::getValue));
    }

    // ---------------------------------------------------------------- menus

    @Test
    void checkAndRadioItemsToggleLikeInTheOpenMenu() throws Exception {
        CheckMenuItem check = new CheckMenuItem("Grid");
        List<Boolean> seen = new ArrayList<>();
        check.setOnAction(e -> seen.add(check.isSelected()));
        ToggleGroup group = new ToggleGroup();
        RadioMenuItem small = new RadioMenuItem("Small");
        RadioMenuItem large = new RadioMenuItem("Large");
        small.setToggleGroup(group);
        large.setToggleGroup(group);
        small.setSelected(true);
        RadioMenuItem alone = new RadioMenuItem("Alone");
        show(new MenuBar(new Menu("View", null, check, small, large, alone)));

        ok("/menu", "menu", "View", "item", "Grid");
        assertTrue(fx(check::isSelected));
        ok("/exec", "op", "menu", "path", "View > Grid");
        assertFalse(fx(check::isSelected));
        assertEquals(List.of(true, false), seen, "the handler sees the new state");

        for (int i = 0; i < 2; i++) {
            ok("/menu", "menu", "View", "item", "Large");
            assertTrue(fx(large::isSelected), "an item of a group stays selected");
            assertFalse(fx(small::isSelected));
        }
        ok("/menu", "menu", "View", "item", "Alone");
        assertTrue(fx(alone::isSelected));
        ok("/menu", "menu", "View", "item", "Alone");
        assertFalse(fx(alone::isSelected));
    }

    @Test
    void menuButtonAndContextMenuToggleToo() throws Exception {
        CheckMenuItem inButton = new CheckMenuItem("Wrap");
        show(new MenuButton("Options", null, inButton));
        ok("/exec", "op", "menu", "selector", "probe", "path", "Wrap");
        assertTrue(fx(inButton::isSelected));

        CheckMenuItem inContext = new CheckMenuItem("Pin");
        Label label = new Label("target");
        label.setContextMenu(new ContextMenu(inContext));
        show(label);
        ok("/exec", "op", "contextMenu", "selector", "probe");
        ok("/exec", "op", "contextMenuItem", "item", "Pin");
        assertTrue(fx(inContext::isSelected));
    }

    // ---------------------------------------------------------------- shown texts and equal items

    private static ObservableList<Country> countries() {
        return FXCollections.observableArrayList(new Country("DE", "Germany"), new Country("CH", "Switzerland"));
    }

    private static StringConverter<Country> byName() {
        return new StringConverter<>() {
            @Override
            public String toString(Country c) {
                return c == null ? "" : c.name;
            }

            @Override
            public Country fromString(String s) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private static void assertSelectsShownText(Control control, Function<Control, Object> selected) throws Exception {
        show(control);
        String node = read("/node", "selector", "probe");
        assertTrue(node.contains("\"shownItems\":[\"Germany\",\"Switzerland\"]"), node);
        assertTrue(node.contains("\"items\":[\"Country#DE\",\"Country#CH\"]"), node);
        ok("/select", "selector", "probe", "value", "Switzerland");
        assertEquals("CH", ((Country) fx(() -> selected.apply(control))).code);
        ok("/select", "selector", "probe", "value", "Country#DE");
        assertEquals("DE", ((Country) fx(() -> selected.apply(control))).code);
        var missing = post("/select", "selector", "probe", "value", "France");
        assertError(missing, 404, "ITEM_NOT_FOUND");
        assertTrue(missing.body().contains("Germany"), missing.body());
    }

    private static ListCell<Country> nameCell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(Country item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.name);
            }
        };
    }

    @Test
    void entriesAreSelectedByTheTextTheUserSees() throws Exception {
        ComboBox<Country> combo = new ComboBox<>(countries());
        combo.setConverter(byName());
        assertSelectsShownText(combo, c -> ((ComboBox<?>) c).getValue());
        assertTrue(read("/node", "selector", "probe").contains("\"shownValue\":\"Germany\""));
        assertTrue(read("/view").contains("\"shownValue\":\"Germany\""));

        ComboBox<Country> cells = new ComboBox<>(countries());
        cells.setCellFactory(v -> nameCell());
        assertSelectsShownText(cells, c -> ((ComboBox<?>) c).getValue());

        ChoiceBox<Country> choice = new ChoiceBox<>(countries());
        choice.setConverter(byName());
        assertSelectsShownText(choice, c -> ((ChoiceBox<?>) c).getValue());

        ListView<Country> list = new ListView<>(countries());
        list.setCellFactory(v -> nameCell());
        assertSelectsShownText(list, c -> ((ListView<?>) c).getSelectionModel().getSelectedItem());
    }

    @Test
    void anIndexSelectsThatEntryAmongEqualOnes() throws Exception {
        ComboBox<Twin> combo = show(new ComboBox<>(FXCollections.observableArrayList(new Twin(), new Twin())));
        ok("/select", "selector", "probe", "index", "1");
        assertEquals(1, fx(() -> combo.getSelectionModel().getSelectedIndex()));
        ChoiceBox<Twin> choice = show(new ChoiceBox<>(FXCollections.observableArrayList(new Twin(), new Twin())));
        ok("/select", "selector", "probe", "index", "1");
        assertEquals(1, fx(() -> choice.getSelectionModel().getSelectedIndex()));
        ListView<Twin> list = show(new ListView<>(FXCollections.observableArrayList(new Twin(), new Twin())));
        ok("/select", "selector", "probe", "index", "1");
        assertEquals(List.of(1), fx(() -> new ArrayList<>(list.getSelectionModel().getSelectedIndices())));
        assertError(post("/select", "selector", "probe", "index", "2"), 404, "ITEM_NOT_FOUND");
    }

    // ---------------------------------------------------------------- robustness

    @Test
    void aMissingSelectionModelDoesNotBreakTheTree() throws Exception {
        ListView<String> list = new ListView<>(FXCollections.observableArrayList("a"));
        list.setSelectionModel(null);
        TableView<String> table = new TableView<>(FXCollections.observableArrayList("a"));
        table.setSelectionModel(null);
        TreeView<String> tree = new TreeView<>(new TreeItem<>("a"));
        tree.setSelectionModel(null);
        TreeTableView<String> treeTable = new TreeTableView<>(new TreeItem<>("a"));
        treeTable.setSelectionModel(null);
        for (Control control : new Control[]{list, table, tree, treeTable}) {
            show(control);
            String body = read("/tree");
            assertTrue(body.contains("\"selectedIndex\":-1"), body);
            assertFalse(body.contains("infoError"), body);
            assertError(post("/select", "selector", "probe", "index", "0"), 400, "UNSUPPORTED_NODE");
        }
    }

    @Test
    void aNodeThatCannotBeReadIsReportedAndTheRestIsKept() throws Exception {
        ListView<Object> list = new ListView<>();
        list.setCellFactory(v -> new ListCell<>());
        list.getItems().add(new Object() {
            @Override
            public String toString() {
                throw new IllegalStateException("not loaded");
            }
        });
        show(list);
        String body = read("/tree");
        assertTrue(body.contains("\"infoError\":\"java.lang.IllegalStateException: not loaded\""), body);
        assertTrue(body.contains("\"text\":\"after\""), body);
    }

    @Test
    void typingIntoAFieldWithoutText() throws Exception {
        TextField field = new TextField();
        field.setText(null);
        show(field);
        ok("/type", "selector", "probe", "text", "abc");
        assertEquals("abc", fx(field::getText));
    }

    @Test
    void clickingADisabledButtonWarns() throws Exception {
        String body = ok("/click", "selector", "disabledButton");
        assertTrue(body.contains("\"status\":\"done\""), body);
        assertTrue(body.contains("\"warning\":\"The button is disabled"), body);
        assertFalse(ok("/click", "selector", "okButton").contains("\"warning\""));
        assertError(post("/click", "selector", "disabledButton", "requireEnabled", "true"), 409, "NODE_DISABLED");
    }
}
