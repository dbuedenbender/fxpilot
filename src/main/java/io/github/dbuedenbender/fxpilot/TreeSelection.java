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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
            Object item = pick(combo.getItems(), value, index);
            if (item == null && combo.isEditable() && value != null) {
                combo.setValue(value);
            } else if (item == null) {
                throw new FxPilotException(404, Codes.ITEM_NOT_FOUND, "Item not found. Available: " + TableInfo.items(combo.getItems()));
            } else {
                combo.getSelectionModel().select(item);
            }
        } else if (node instanceof ChoiceBox) {
            ChoiceBox choice = (ChoiceBox) node;
            Object item = pick(choice.getItems(), value, index);
            if (item == null) {
                throw new FxPilotException(404, Codes.ITEM_NOT_FOUND, "Item not found. Available: " + TableInfo.items(choice.getItems()));
            }
            choice.getSelectionModel().select(item);
        } else if (node instanceof ListView) {
            ListView list = (ListView) node;
            Object item = pick(list.getItems(), value, index);
            if (item == null) {
                throw new FxPilotException(404, Codes.ITEM_NOT_FOUND, "Item not found. Available: " + TableInfo.items(list.getItems()));
            }
            list.getSelectionModel().clearSelection();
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
                    tabs.getSelectionModel().select(t);
                    return;
                }
            }
            throw new FxPilotException(404, Codes.TAB_NOT_FOUND, "Tab not found");
        } else {
            throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node) + " does not support select");
        }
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
        table.getSelectionModel().clearAndSelect(row);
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
            List<TreeItem<?>> all = new ArrayList<>();
            TreeItem<?> root = tree.getRoot();
            if (tree.isShowRoot()) {
                all.add(root);
            }
            for (TreeItem<?> child : root.getChildren()) {
                collectTreeItems(child, all);
            }
            for (TreeItem<?> item : all) {
                if (TableInfo.treeItemText(item).equals(value)) {
                    hit = item;
                    break;
                }
            }
        }
        if (hit == null) {
            throw new FxPilotException(404, Codes.TREE_ITEM_NOT_FOUND, "Tree item not found ("
                    + tree.getExpandedItemCount() + " visible rows). Pass index or the item text, see fx_get_node.");
        }
        expandParents(hit);
        ((TreeView) tree).getSelectionModel().clearSelection();
        ((TreeView) tree).getSelectionModel().select((TreeItem) hit);
    }

    private static void collectTreeItems(TreeItem<?> item, List<TreeItem<?>> out) {
        out.add(item);
        for (TreeItem<?> child : item.getChildren()) {
            collectTreeItems(child, out);
        }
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
        table.getSelectionModel().clearAndSelect(row);
        table.scrollTo(row);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static int treeTableRow(TreeTableView<?> table, TreeItem<?> item) {
        return ((TreeTableView) table).getRow((TreeItem) item);
    }

    private static TreeItem<?> findTreeTableItem(TreeTableView<?> table, String value) {
        return table.getRoot() == null ? null : findTreeTableItem(table, table.getRoot(), value);
    }

    private static TreeItem<?> findTreeTableItem(TreeTableView<?> table, TreeItem<?> parent, String value) {
        for (TreeItem<?> child : parent.getChildren()) {
            if (TableInfo.treeItemText(child).equals(value) || TableInfo.treeTableItemText(table, child).equals(value)
                    || itemHasCellValue(table, child, value)) {
                return child;
            }
            TreeItem<?> hit = findTreeTableItem(table, child, value);
            if (hit != null) {
                return hit;
            }
        }
        return null;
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
        if (value == null || tree.getRoot() == null) {
            return null;
        }
        if (tree.isShowRoot() && TableInfo.treeItemText(tree.getRoot()).equals(value)) {
            return tree.getRoot();
        }
        return findTreeItem(tree.getRoot(), value);
    }

    private static TreeItem<?> findTreeItem(TreeItem<?> parent, String value) {
        for (TreeItem<?> child : parent.getChildren()) {
            if (TableInfo.treeItemText(child).equals(value)) {
                return child;
            }
            TreeItem<?> hit = findTreeItem(child, value);
            if (hit != null) {
                return hit;
            }
        }
        return null;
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
