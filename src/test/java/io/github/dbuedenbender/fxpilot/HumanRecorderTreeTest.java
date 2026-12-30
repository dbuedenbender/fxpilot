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
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeTableCell;
import javafx.scene.control.TreeTableColumn;
import javafx.scene.control.TreeTableView;
import javafx.scene.control.TreeView;
import javafx.scene.control.cell.TextFieldTreeTableCell;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Recording of selections in a TreeView and of selections and edits in a TreeTableView. */
class HumanRecorderTreeTest extends RecorderTestBase {

    /** Loads its three children on first access, as a tree over a database or file system does. */
    private static final class LazyItem extends TreeItem<String> {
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
                for (int i = 0; i < 3; i++) {
                    super.getChildren().add(new LazyItem(getValue() + i, loads));
                }
            }
            return super.getChildren();
        }
    }

    private static TreeItem<String> item(String value, List<TreeItem<String>> children) {
        TreeItem<String> item = new TreeItem<>(value);
        item.getChildren().addAll(children);
        return item;
    }

    private static TreeView<String> tree(TreeItem<String> root) throws Exception {
        TreeView<String> tree = new TreeView<>(root);
        tree.setId("tree");
        root.setExpanded(true);
        showOnly(new VBox(tree));
        return tree;
    }

    private static void selectAsUser(TreeView<String> tree, int row) throws Exception {
        asUser(tree, () -> tree.getSelectionModel().clearAndSelect(row));
    }

    @Test
    void aUniqueItemIsRecordedByTextAndAnAmbiguousOneByRow() throws Exception {
        TreeView<String> tree = tree(item("root", List.of(
                item("folder", List.of(item("twin", List.of()))), item("twin", List.of()), item("", List.of()))));
        startRecording();
        for (int row = 0; row < 4; row++) {
            selectAsUser(tree, row);
        }
        // the second "twin" is inside the collapsed folder, where a replay by text would find it first
        assertSteps("fx_select {selector=tree, value=root}", "fx_select {selector=tree, value=folder}",
                "fx_select {selector=tree, index=2}", "fx_select {selector=tree, index=3}");
    }

    @Test
    void aSelectionDoesNotLoadCollapsedBranches() throws Exception {
        AtomicInteger loads = new AtomicInteger();
        TreeView<String> tree = tree(new LazyItem("n", loads));
        int before = loads.get();
        startRecording();
        selectAsUser(tree, 1);
        selectAsUser(tree, 2);
        assertEquals(before, loads.get());
        Map<String, Object> stopped = stopRecording();
        assertEquals(List.of("fx_select {selector=tree, value=n0}", "fx_select {selector=tree, value=n1}"),
                steps(stopped), Json.write(stopped));
        assertEquals(1, ((List<?>) stopped.get("warnings")).size(), Json.write(stopped));
    }

    @Test
    void aRealClickOnATreeRowIsOneSelection() throws Exception {
        TreeView<String> tree = tree(item("root", List.of(item("a", List.of()), item("b", List.of()))));
        Node cell = fx(() -> tree.lookupAll(".tree-cell").stream()
                .filter(n -> "b".equals(((javafx.scene.control.TreeCell<?>) n).getText())).findFirst().orElseThrow());
        startRecording();
        robotClick(cell);
        assertSteps("fx_select {selector=tree, value=b}");

        // a double click often opens the row, which a selection alone does not replay
        Thread.sleep(600);
        startRecording();
        robotDoubleClick(cell);
        assertSteps("fx_click {selector=text=b, mode=mouse, clicks=2}");
    }

    @Test
    void aTreeTableCellEditIsRecordedWithRowAndColumn() throws Exception {
        TreeTableView<String[]> table = new TreeTableView<>();
        table.setId("treeTable");
        table.setEditable(true);
        TreeTableColumn<String[], String> column = new TreeTableColumn<>("Note");
        column.setPrefWidth(200);
        column.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getValue()[0]));
        column.setCellFactory(TextFieldTreeTableCell.forTreeTableColumn());
        AtomicInteger commits = new AtomicInteger();
        column.setOnEditCommit(e -> commits.incrementAndGet());
        table.getColumns().add(column);
        TreeItem<String[]> root = new TreeItem<>(new String[]{"root"});
        root.getChildren().add(new TreeItem<>(new String[]{"old"}));
        root.setExpanded(true);
        table.setRoot(root);
        showOnly(new VBox(table));
        Node cell = fx(() -> table.lookupAll(".tree-table-cell").stream()
                .filter(n -> n instanceof TreeTableCell && ((TreeTableCell<?, ?>) n).getIndex() == 1)
                .findFirst().orElseThrow());

        startRecording();
        robotDoubleClick(cell);
        assertTrue(fx(() -> table.getEditingCell() != null), "the double click starts the editor");
        robotKeys(KeyCode.X);
        robotKeys(KeyCode.ENTER);
        assertEquals(1, commits.get());
        assertSteps("fx_table {selector=treeTable, action=select, row=Note=old}",
                "fx_table {selector=treeTable, action=click, row=Note=old, column=Note, clicks=2}",
                "fx_table {selector=treeTable, action=cellSet, row=Note=old, column=Note, value=x}");
    }
}
