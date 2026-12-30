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

import javafx.scene.Node;
import javafx.scene.control.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Selection and expansion of ComboBox, ChoiceBox, ListView, TableView, TreeView, TreeTableView and TabPane.
 */
final class TreeSelection {

    private TreeSelection() {
    }
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void select(Node node, String value, String index) {
        if (node instanceof ComboBox) {
            ComboBox combo = (ComboBox) node;
            int item = ItemTexts.indexOf(node, value, index);
            if (item < 0 && combo.isEditable() && value != null) {
                combo.setValue(ValueTexts.comboValue(combo, value));
            } else {
                model(node, combo.getSelectionModel()).select(requireItem(node, item));
            }
        } else if (node instanceof ChoiceBox) {
            int item = requireItem(node, ItemTexts.indexOf(node, value, index));
            SingleSelectionModel model = model(node, ((ChoiceBox) node).getSelectionModel());
            model.select(item);
            if (model.getSelectedIndex() != item) {
                // ChoiceBox answers a changed value by selecting the first entry equal to it
                model.select(item);
            }
        } else if (node instanceof ListView) {
            ListView list = (ListView) node;
            int item = requireItem(node, ItemTexts.indexOf(node, value, index));
            model(node, list.getSelectionModel()).clearSelection();
            list.getSelectionModel().select(item);
            list.scrollTo(item);
        } else if (node instanceof TableView) {
            selectTableRow((TableView<?>) node, value, index);
        } else if (node instanceof TreeView) {
            selectTreeRow((TreeView<?>) node, value, index);
        } else if (node instanceof TreeTableView) {
            selectTreeTableRow((TreeTableView<?>) node, value, index);
        } else if (node instanceof TabPane) {
            TabPane tabs = (TabPane) node;
            for (int i = 0; i < tabs.getTabs().size(); i++) {
                Tab t = tabs.getTabs().get(i);
                if ((value != null && value.equals(t.getText())) || String.valueOf(i).equals(index)) {
                    DenyList.checkTab(t, tabs);
                    model(node, tabs.getSelectionModel()).select(i);
                    return;
                }
            }
            throw new FxPilotException(404, Codes.TAB_NOT_FOUND, "Tab not found");
        } else {
            throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node) + " does not support select");
        }
    }

    private static int requireItem(Node node, int item) {
        if (item < 0) {
            throw new FxPilotException(404, Codes.ITEM_NOT_FOUND, "Item not found. Available: " + ItemTexts.available(node));
        }
        return item;
    }

    private static <M extends SelectionModel<?>> M model(Node node, M model) {
        if (model == null) {
            throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node) + " has no selection model");
        }
        return model;
    }

    private static void selectTableRow(TableView<?> table, String value, String index) {
        int row = -1;
        if (index != null && !index.isBlank()) {
            row = Integer.parseInt(index.trim());
        } else if (value != null) {
            int rows = TableInfo.size(table.getItems());
            row = matchRow(rows, value, i -> TableInfo.rowText(table, i), TableGrid.grid(table));
        }
        if (row < 0 || row >= TableInfo.size(table.getItems())) {
            throw new FxPilotException(404, Codes.ROW_NOT_FOUND, "Row not found (" + TableInfo.size(table.getItems())
                    + " rows). Pass index or the pipe-separated row text, see fx_get_node.");
        }
        model(table, table.getSelectionModel()).clearAndSelect(row);
        table.scrollTo(row);
    }

    /**
     * Row whose text is {@code value}: first the raw row text as before (equal, then containing), so an existing
     * plan selects the same row and no cell is rendered; only when no raw row text matches, the text the user sees
     * (equal, then containing), rendered once per row. -1 if nothing matches.
     */
    private static int matchRow(int rows, String value, java.util.function.IntFunction<String> rawText, TableGrid.Grid grid) {
        for (int i = 0; i < rows; i++) {
            if (rawText.apply(i).equals(value)) {
                return i;
            }
        }
        for (int i = 0; i < rows; i++) {
            if (rawText.apply(i).contains(value)) {
                return i;
            }
        }
        List<String> shown = new ArrayList<>();
        for (int i = 0; i < rows; i++) {
            String text = TableInfo.shownRowText(grid, i);
            if (text.equals(value)) {
                return i;
            }
            shown.add(text);
        }
        for (int i = 0; i < rows; i++) {
            if (shown.get(i).contains(value)) {
                return i;
            }
        }
        return -1;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void selectTreeRow(TreeView<?> tree, String value, String index) {
        TreeItem<?> hit = null;
        if (index != null && !index.isBlank()) {
            int i = Integer.parseInt(index.trim());
            // Same visible/expanded row addressing as TreeTableView and set_expanded.
            hit = i >= 0 && i < tree.getExpandedItemCount() ? tree.getTreeItem(i) : null;
        } else if (value != null && tree.getRoot() != null) {
            hit = findTreeItem(tree, value);
        }
        if (hit == null) {
            throw new FxPilotException(404, Codes.TREE_ITEM_NOT_FOUND, "Tree item not found ("
                    + tree.getExpandedItemCount() + " visible rows). Pass index or the item text, see fx_get_node.");
        }
        model(tree, tree.getSelectionModel());
        expandParents(hit);
        ((TreeView) tree).getSelectionModel().clearSelection();
        ((TreeView) tree).getSelectionModel().select((TreeItem) hit);
    }

    /** Collapsed lazy branches one search may load, and for how long, before it gives up. */
    private static final int MAX_LOADED = 1_000;
    private static final long LOAD_BUDGET_MS = 3_000;

    /**
     * First item below {@code root} (in display order) that matches. Children that are there already are searched
     * first; only when none matches are collapsed lazy branches loaded, a limited number of them, because loading
     * blocks the FX thread and a tree such as a file system has no end.
     */
    private static TreeItem<?> findBelow(TreeItem<?> root, Predicate<TreeItem<?>> matches, String notFoundCode) {
        boolean[] skipped = {false};
        TreeItem<?> hit = findBelow(root, matches, item -> {
            boolean loaded = TableInfo.childrenLoaded(item);
            skipped[0] |= !loaded;
            return loaded;
        });
        if (hit != null || !skipped[0]) {
            return hit;
        }
        int[] loads = {0};
        long deadline = System.nanoTime() + LOAD_BUDGET_MS * 1_000_000L;
        return findBelow(root, matches, item -> {
            if (!TableInfo.childrenLoaded(item) && (++loads[0] > MAX_LOADED || System.nanoTime() > deadline)) {
                throw new FxPilotException(404, notFoundCode, "Not found among the loaded tree items, and the search"
                        + " stopped after loading " + (loads[0] - 1) + " collapsed branches. Expand the parent branch"
                        + " first (fx_set_expanded), or pass a visible row index.");
            }
            return true;
        });
    }

    private static TreeItem<?> findBelow(TreeItem<?> root, Predicate<TreeItem<?>> matches, Predicate<TreeItem<?>> descend) {
        Deque<Iterator<TreeItem<?>>> open = new ArrayDeque<>();
        if (descend.test(root)) {
            open.push(new ArrayList<TreeItem<?>>(root.getChildren()).iterator());
        }
        while (!open.isEmpty()) {
            if (!open.peek().hasNext()) {
                open.pop();
                continue;
            }
            TreeItem<?> item = open.peek().next();
            if (matches.test(item)) {
                return item;
            }
            if (descend.test(item)) {
                open.push(new ArrayList<TreeItem<?>>(item.getChildren()).iterator());
            }
        }
        return null;
    }

    /** Selects a visible row of a TreeTableView, expanding collapsed branches when matching by text. */
    private static void selectTreeTableRow(TreeTableView<?> table, String value, String index) {
        int row = -1;
        int rows = table.getExpandedItemCount();
        if (index != null && !index.isBlank()) {
            row = Integer.parseInt(index.trim());
        } else if (value != null) {
            row = matchRow(rows, value, i -> TableInfo.treeTableRowText(table, i), TableGrid.grid(table));
            if (row < 0) {
                TreeItem<?> item = findTreeTableItem(table, value);
                if (item != null) {
                    expandParents(item);
                    row = treeTableRow(table, item);
                }
            }
        }
        if (row < 0 || row >= table.getExpandedItemCount()) {
            throw new FxPilotException(404, Codes.ROW_NOT_FOUND, "Row not found (" + table.getExpandedItemCount()
                    + " visible rows). Pass index or row text, or expand the branch first, see fx_get_node.");
        }
        model(table, table.getSelectionModel()).clearAndSelect(row);
        table.scrollTo(row);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static int treeTableRow(TreeTableView<?> table, TreeItem<?> item) {
        return ((TreeTableView) table).getRow((TreeItem) item);
    }

    private static TreeItem<?> findTreeTableItem(TreeTableView<?> table, String value) {
        return table.getRoot() == null ? null : findBelow(table.getRoot(), item -> TableInfo.treeItemText(item).equals(value)
                || TableInfo.treeTableItemText(table, item).equals(value)
                || itemHasCellValue(table, item, value), Codes.ROW_NOT_FOUND);
    }

    private static boolean itemHasCellValue(TreeTableView<?> table, TreeItem<?> item, String value) {
        for (TreeTableColumn<?, ?> c : TableInfo.leafColumns(table.getColumns())) {
            Object cell = TableInfo.treeTableCellValue(c, table, item);
            if (cell != null && String.valueOf(cell).equals(value)) {
                return true;
            }
        }
        return false;
    }

    private static void expandParents(TreeItem<?> item) {
        for (TreeItem<?> p = item.getParent(); p != null; p = p.getParent()) {
            p.setExpanded(true);
        }
    }

    /** Expands or collapses an item of a TreeView/TreeTableView, addressed by value or visible row index. */
    static Map<String, Object> setExpanded(Node node, String value, String index, boolean expanded) {
        DenyList.checkDenied(Selectors.typeName(node), node);
        TreeItem<?> item;
        if (node instanceof TreeView) {
            item = resolveTreeItem((TreeView<?>) node, value, index);
        } else if (node instanceof TreeTableView) {
            item = resolveTreeTableItem((TreeTableView<?>) node, value, index);
        } else {
            throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node) + " is not a TreeView/TreeTableView");
        }
        if (item == null) {
            throw new FxPilotException(404, Codes.TREE_ITEM_NOT_FOUND, "Tree item not found. Pass value or a visible row index, see fx_get_node.");
        }
        if (item.getChildren().isEmpty()) {
            throw new FxPilotException(409, Codes.NO_CHILDREN, "Tree item '" + TableInfo.treeItemText(item) + "' has no children");
        }
        expandParents(item);
        item.setExpanded(expanded);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "done");
        result.put("item", TableInfo.treeItemText(item));
        result.put("expanded", item.isExpanded());
        result.put("visibleRows", node instanceof TreeView
                ? ((TreeView<?>) node).getExpandedItemCount()
                : ((TreeTableView<?>) node).getExpandedItemCount());
        return result;
    }

    private static TreeItem<?> resolveTreeItem(TreeView<?> tree, String value, String index) {
        if (index != null && !index.isBlank()) {
            int i = Integer.parseInt(index.trim());
            return i >= 0 && i < tree.getExpandedItemCount() ? tree.getTreeItem(i) : null;
        }
        return value == null || tree.getRoot() == null ? null : findTreeItem(tree, value);
    }

    private static TreeItem<?> findTreeItem(TreeView<?> tree, String value) {
        if (tree.isShowRoot() && TableInfo.treeItemText(tree.getRoot()).equals(value)) {
            return tree.getRoot();
        }
        return findBelow(tree.getRoot(), item -> TableInfo.treeItemText(item).equals(value), Codes.TREE_ITEM_NOT_FOUND);
    }

    private static TreeItem<?> resolveTreeTableItem(TreeTableView<?> table, String value, String index) {
        if (index != null && !index.isBlank()) {
            int i = Integer.parseInt(index.trim());
            return i >= 0 && i < table.getExpandedItemCount() ? table.getTreeItem(i) : null;
        }
        return value == null ? null : findTreeTableItem(table, value);
    }

    static Object pick(List<?> items, String value, String index) {
        if (items == null) {
            return null;
        }
        if (index != null && !index.isBlank()) {
            int i = Integer.parseInt(index.trim());
            return i >= 0 && i < items.size() ? items.get(i) : null;
        }
        for (Object o : items) {
            if (o != null && o.toString().equals(value)) {
                return o;
            }
        }
        return null;
    }
}
