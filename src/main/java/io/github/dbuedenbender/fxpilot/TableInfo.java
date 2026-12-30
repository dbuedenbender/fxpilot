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

import javafx.beans.value.ObservableValue;
import javafx.scene.control.*;
import javafx.util.Callback;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Table and tree metadata helpers used by {@link NodeInfo}, {@link TableOps} and {@link Actions}.
 */
final class TableInfo {

    static final int MAX_ITEMS = 100;

    /** Upper bound of tree items a node snapshot visits to list the expanded ones. */
    private static final int MAX_VISITED = 10_000;

    /** Whether a TreeItem class overrides getChildren(), the usual place to load the children on demand. */
    private static final ClassValue<Boolean> LAZY_CHILDREN = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                return type.getMethod("getChildren").getDeclaringClass() != TreeItem.class;
            } catch (NoSuchMethodException e) {
                return true;
            }
        }
    };

    private TableInfo() {
    }

    /** Size of an items list; controls such as the TableView2 of ControlsFX set their items to null. */
    static int size(List<?> items) {
        return items == null ? 0 : items.size();
    }

    static List<String> items(List<?> items) {
        List<String> result = new ArrayList<>();
        if (items == null) {
            return result;
        }
        for (int i = 0; i < items.size() && i < MAX_ITEMS; i++) {
            result.add(NodeInfo.str(items.get(i)));
        }
        if (items.size() > MAX_ITEMS) {
            result.add("... (" + (items.size() - MAX_ITEMS) + " more)");
        }
        return result;
    }

    static void tableInfo(TableView<?> table, Map<String, Object> m) {
        List<Map<String, Object>> columns = new ArrayList<>();
        for (TableColumn<?, ?> c : table.getColumns()) {
            Map<String, Object> cm = new LinkedHashMap<>();
            cm.put("text", c.getText());
            if (c.getId() != null) {
                cm.put("id", c.getId());
            }
            cm.put("visible", c.isVisible());
            cm.put("width", c.getWidth());
            if (c.getSortType() != null) {
                cm.put("sortType", c.getSortType().name());
            }
            nestedColumns(c, cm);
            columns.add(cm);
        }
        m.put("columns", columns);
        List<String> sortOrder = new ArrayList<>();
        for (TableColumn<?, ?> c : table.getSortOrder()) {
            sortOrder.add(c.getText());
        }
        m.put("sortOrder", sortOrder);
        m.put("rowCount", size(table.getItems()));
        List<String> rows = new ArrayList<>();
        for (int i = 0; i < size(table.getItems()) && i < MAX_ITEMS; i++) {
            rows.add(rowText(table, i));
        }
        if (size(table.getItems()) > MAX_ITEMS) {
            rows.add("... (" + (size(table.getItems()) - MAX_ITEMS) + " more)");
        }
        m.put("items", rows);
        MultipleSelectionModel<?> model = table.getSelectionModel();
        int selected = selectedIndex(model);
        m.put("selectedIndex", selected);
        m.put("selectedIndices", selectedIndices(model));
        m.put("selectedItems", items(model == null ? null : model.getSelectedItems()));
        if (selected >= 0 && selected < size(table.getItems())) {
            m.put("selectedRow", rowText(table, selected));
        }
    }

    /** Index of the selection, -1 without one; an application may set the selection model to null. */
    static int selectedIndex(SelectionModel<?> model) {
        return model == null ? -1 : model.getSelectedIndex();
    }

    static List<Integer> selectedIndices(MultipleSelectionModel<?> model) {
        return model == null ? new ArrayList<>() : new ArrayList<>(model.getSelectedIndices());
    }

    /** Row as the user sees it, "cell | cell | cell"; fx_select matches it (and the raw {@link #rowText}). */
    static String shownRowText(TableGrid.Grid grid, int row) {
        return String.join(" | ", grid.cells(row));
    }

    /** Row of model values as "cell | cell | cell"; fx_select still matches it, so older plans keep working. */
    static String rowText(TableView<?> table, int row) {
        StringBuilder sb = new StringBuilder();
        for (TableColumn<?, ?> c : leafColumns(table.getColumns())) {
            if (sb.length() > 0) {
                sb.append(" | ");
            }
            sb.append(c.getCellData(row));
        }
        return sb.toString();
    }

    static void treeInfo(TreeView<?> tree, Map<String, Object> m) {
        List<String> rows = new ArrayList<>();
        if (tree.getRoot() != null) {
            collectTreeRows(tree.getRoot(), rows, 0, tree.isShowRoot());
        }
        m.put("items", rows);
        MultipleSelectionModel<? extends TreeItem<?>> model = tree.getSelectionModel();
        m.put("selectedIndex", selectedIndex(model));
        m.put("selectedIndices", selectedIndices(model));
        m.put("selectedItems", model == null ? new ArrayList<>() : treeItems(model.getSelectedItems()));
        TreeItem<?> selected = model == null ? null : model.getSelectedItem();
        if (selected != null) {
            m.put("selectedItem", treeItemText(selected));
        }
        List<String> expanded = new ArrayList<>();
        if (tree.getRoot() != null) {
            collectExpanded(tree.getRoot(), expanded);
        }
        m.put("expandedItems", expanded);
    }

    private static List<String> treeItems(List<? extends TreeItem<?>> items) {
        List<String> result = new ArrayList<>();
        for (int i = 0; i < items.size() && i < MAX_ITEMS; i++) {
            result.add(treeItemText(items.get(i)));
        }
        if (items.size() > MAX_ITEMS) {
            result.add("... (" + (items.size() - MAX_ITEMS) + " more)");
        }
        return result;
    }

    /**
     * Whether the children can be read without loading them: the item is expanded, or it is a plain TreeItem. The
     * children of a collapsed lazy item may be a directory listing or a database query on the FX thread.
     */
    static boolean childrenLoaded(TreeItem<?> item) {
        return item.isExpanded() || !LAZY_CHILDREN.get(item.getClass());
    }

    /** Expanded items in display order; items below a collapsed one are not visible and not visited. */
    private static void collectExpanded(TreeItem<?> root, List<String> out) {
        Deque<TreeItem<?>> open = new ArrayDeque<>();
        open.push(root);
        int visited = 0;
        while (!open.isEmpty()) {
            TreeItem<?> item = open.pop();
            if (out.size() >= MAX_ITEMS || ++visited > MAX_VISITED) {
                out.add("... (more)");
                return;
            }
            if (!item.isExpanded()) {
                continue;
            }
            List<? extends TreeItem<?>> children = item.getChildren();
            if (!children.isEmpty()) {
                out.add(treeItemText(item));
            }
            for (int i = Math.min(children.size(), MAX_VISITED) - 1; i >= 0; i--) {
                open.push(children.get(i));
            }
        }
    }

    private static void collectTreeRows(TreeItem<?> item, List<String> out, int depth, boolean includeSelf) {
        if (includeSelf) {
            if (out.size() >= MAX_ITEMS) {
                out.add("... (more)");
                return;
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < depth && i < 8; i++) {
                sb.append("  ");
            }
            sb.append(treeItemText(item));
            if (item.isExpanded() && !item.getChildren().isEmpty()) {
                sb.append(" [expanded]");
            }
            out.add(sb.toString());
            depth++;
        }
        if (!childrenLoaded(item)) {
            return;
        }
        for (TreeItem<?> child : item.getChildren()) {
            if (out.size() >= MAX_ITEMS) {
                out.add("... (more)");
                return;
            }
            collectTreeRows(child, out, depth, true);
        }
    }

    static String treeItemText(TreeItem<?> item) {
        return item.getValue() == null ? "null" : String.valueOf(item.getValue());
    }

    static void treeTableInfo(TreeTableView<?> table, Map<String, Object> m) {
        List<Map<String, Object>> columns = new ArrayList<>();
        for (TreeTableColumn<?, ?> c : table.getColumns()) {
            Map<String, Object> cm = new LinkedHashMap<>();
            cm.put("text", c.getText());
            if (c.getId() != null) {
                cm.put("id", c.getId());
            }
            cm.put("visible", c.isVisible());
            cm.put("width", c.getWidth());
            if (c.getSortType() != null) {
                cm.put("sortType", c.getSortType().name());
            }
            nestedColumns(c, cm);
            columns.add(cm);
        }
        m.put("columns", columns);
        List<String> sortOrder = new ArrayList<>();
        for (TreeTableColumn<?, ?> c : table.getSortOrder()) {
            sortOrder.add(c.getText());
        }
        m.put("sortOrder", sortOrder);
        int rows = table.getExpandedItemCount();
        m.put("rowCount", rows);
        List<String> items = new ArrayList<>();
        for (int i = 0; i < rows && i < MAX_ITEMS; i++) {
            TreeItem<?> item = table.getTreeItem(i);
            if (item == null) {
                // a collapsed hidden root still counts as one expanded row
                continue;
            }
            StringBuilder sb = new StringBuilder();
            for (int d = 0; d < table.getTreeItemLevel(item) && d < 8; d++) {
                sb.append("  ");
            }
            sb.append(treeTableRowText(table, i));
            if (item.isExpanded() && !item.getChildren().isEmpty()) {
                sb.append(" [expanded]");
            }
            items.add(sb.toString());
        }
        if (rows > MAX_ITEMS) {
            items.add("... (" + (rows - MAX_ITEMS) + " more)");
        }
        m.put("items", items);
        MultipleSelectionModel<?> model = table.getSelectionModel();
        int selected = selectedIndex(model);
        m.put("selectedIndex", selected);
        m.put("selectedIndices", selectedIndices(model));
        List<String> selectedRows = new ArrayList<>();
        for (int index : selectedIndices(model)) {
            if (index >= 0 && index < rows && selectedRows.size() < MAX_ITEMS) {
                selectedRows.add(treeTableRowText(table, index));
            }
        }
        m.put("selectedItems", selectedRows);
        if (selected >= 0 && selected < rows) {
            m.put("selectedRow", treeTableRowText(table, selected));
        }
        List<String> expanded = new ArrayList<>();
        if (table.getRoot() != null) {
            collectExpanded(table.getRoot(), expanded);
        }
        m.put("expandedItems", expanded);
    }

    /** Visible row as "cell | cell | cell", which is also what fx_select matches against. */
    static String treeTableRowText(TreeTableView<?> table, int row) {
        return treeTableItemText(table, table.getTreeItem(row));
    }

    static String treeTableItemText(TreeTableView<?> table, TreeItem<?> item) {
        StringBuilder sb = new StringBuilder();
        for (TreeTableColumn<?, ?> c : leafColumns(table.getColumns())) {
            if (sb.length() > 0) {
                sb.append(" | ");
            }
            sb.append(treeTableCellValue(c, table, item));
        }
        return sb.toString();
    }

    /**
     * The columns that hold cells, in display order: nested columns ("Full Name" over "First Name" and "Last
     * Name") are replaced by their children. For a table without nested columns this is the column list itself.
     */
    @SuppressWarnings("unchecked")
    static <C extends TableColumnBase<?, ?>> List<C> leafColumns(List<C> columns) {
        List<C> out = new ArrayList<>();
        for (C c : columns) {
            if (c.getColumns().isEmpty()) {
                out.add(c);
            } else {
                out.addAll(leafColumns((List<C>) c.getColumns()));
            }
        }
        return out;
    }

    /** Lists the texts of the child columns of a nested column header. */
    private static void nestedColumns(TableColumnBase<?, ?> column, Map<String, Object> m) {
        if (!column.getColumns().isEmpty()) {
            List<String> children = new ArrayList<>();
            for (TableColumnBase<?, ?> child : leafColumns(column.getColumns())) {
                children.add(child.getText());
            }
            m.put("columns", children);
        }
    }

    /**
     * TreeTableColumn has no getCellData(int) (unlike TableColumn), so the cell value is produced by
     * calling the column's own cell value factory, which is exactly what the renderer does.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    static Object treeTableCellValue(TreeTableColumn<?, ?> column, TreeTableView<?> table, TreeItem<?> item) {
        Callback factory = column.getCellValueFactory();
        if (factory == null || item == null) {
            return null;
        }
        Object observable = factory.call(new TreeTableColumn.CellDataFeatures(table, column, item));
        return observable instanceof ObservableValue ? ((ObservableValue) observable).getValue() : observable;
    }
}
