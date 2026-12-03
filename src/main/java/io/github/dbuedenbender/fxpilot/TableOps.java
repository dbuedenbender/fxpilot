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

import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.control.MultipleSelectionModel;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableColumnBase;
import javafx.scene.control.TableView;
import javafx.scene.control.TablePosition;
import javafx.scene.control.TreeTableColumn;
import javafx.scene.control.TreeTablePosition;
import javafx.scene.control.TreeTableView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * TableView and TreeTableView operations.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
final class TableOps {

    private TableOps() {
    }

    /** Upper bound of rows {@code tableRows} returns in one answer. */
    static final int MAX_ROWS = 5000;

    /**
     * Rows of a TableView or TreeTableView (visible rows of the expanded tree) as text: {@code rows} as
     * "cell | cell", with {@code cells=true} also the cells per row, and with {@code where=Column=Value[;...]} the
     * indices of the matching rows. {@code from}, {@code to} and {@code limit} (default 1000, at most 5000) page
     * through large tables. Reads the model, so rows outside the viewport are included.
     */
    static Map<String, Object> tableRows(Map<String, String> p) {
        boolean withCells = Params.bool(p, "cells");
        int limit = Params.clamped(p, "limit", 1000, 1, MAX_ROWS);
        return FxThread.query(() -> {
            Grid grid = grid(Params.node(p));
            List<Condition> where = p.get("where") == null || p.get("where").isBlank() ? null : conditions(grid, p.get("where"));
            int count = grid.rowCount();
            int from = Math.max(0, Params.intVal(p, "from", 0));
            int to = Math.min(count - 1, Params.intVal(p, "to", count - 1));
            to = Math.min(to, from + limit - 1);
            List<String> rows = new ArrayList<>();
            List<List<String>> cells = new ArrayList<>();
            List<Integer> matches = new ArrayList<>();
            for (int r = from; r <= to; r++) {
                List<String> texts = grid.cells(r);
                rows.add(String.join(" | ", texts));
                if (withCells) {
                    cells.add(texts);
                }
                if (where != null && matches(grid, r, where)) {
                    matches.add(r);
                }
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("columns", grid.columns());
            m.put("rowCount", count);
            m.put("from", from);
            m.put("to", to);
            m.put("complete", from == 0 && to == count - 1);
            m.put("rows", rows);
            if (withCells) {
                m.put("cells", cells);
            }
            if (where != null) {
                m.put("matches", matches);
            }
            return m;
        });
    }

    /**
     * The row a request addresses: a row index, or the one row whose cells match {@code Column=Value[;Column=Value]}
     * (cell text, exact after trimming). Content addressing keeps a step valid when the application re-sorts or
     * inserts rows. No match is ROW_NOT_FOUND, several matches NODE_AMBIGUOUS with their indices.
     */
    static int row(Node node, String raw, int def) {
        if (raw == null || raw.isBlank()) {
            return def;
        }
        if (raw.indexOf('=') < 0) {
            try {
                return Integer.parseInt(raw.trim());
            } catch (NumberFormatException e) {
                throw new FxPilotException(400, Codes.INVALID_NUMBER, "row must be an index or Column=Value[;Column=Value]");
            }
        }
        Grid grid = grid(node);
        List<Condition> conditions = conditions(grid, raw);
        List<Integer> found = new ArrayList<>();
        for (int r = 0; r < grid.rowCount(); r++) {
            if (matches(grid, r, conditions)) {
                found.add(r);
            }
        }
        if (found.isEmpty()) {
            throw new FxPilotException(404, Codes.ROW_NOT_FOUND, "No row where " + raw.trim() + " ("
                    + grid.rowCount() + " rows)");
        }
        if (found.size() > 1) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("row", raw.trim());
            details.put("matches", found.size() > 20 ? found.subList(0, 20) : found);
            details.put("hint", "Add a condition (Column=Value;Column=Value) or use one of the indices.");
            throw new FxPilotException(409, Codes.NODE_AMBIGUOUS, "Rows " + (found.size() > 20 ? found.subList(0, 20) + "..." : found)
                    + " match " + raw.trim() + "; add a condition or use the index", details);
        }
        return found.get(0);
    }

    private static int row(Node node, Map<String, String> p) {
        return row(node, p.get("row"), 0);
    }

    /** One {@code Column=Value} condition on the text of a column. */
    static final class Condition {
        final int column;
        final String value;

        Condition(int column, String value) {
            this.column = column;
            this.value = value;
        }
    }

    static List<Condition> conditions(Grid grid, String raw) {
        List<Condition> out = new ArrayList<>();
        for (String part : raw.split(";")) {
            if (part.isBlank()) {
                continue;
            }
            int eq = part.indexOf('=');
            if (eq <= 0) {
                throw new FxPilotException(400, Codes.INVALID_VALUE, "row condition '" + part.trim() + "' must be Column=Value");
            }
            String column = part.substring(0, eq).trim();
            int index = grid.columns().indexOf(column);
            if (index < 0) {
                throw new FxPilotException(404, Codes.ITEM_NOT_FOUND, "No column '" + column + "'. Columns: " + grid.columns());
            }
            out.add(new Condition(index, part.substring(eq + 1).trim()));
        }
        if (out.isEmpty()) {
            throw new FxPilotException(400, Codes.INVALID_VALUE, "row condition is empty");
        }
        return out;
    }

    static boolean matches(Grid grid, int row, List<Condition> conditions) {
        for (Condition c : conditions) {
            if (!c.value.equals(grid.cell(row, c.column).trim())) {
                return false;
            }
        }
        return true;
    }

    /** Text view of a TableView or of the expanded rows of a TreeTableView. */
    interface Grid {
        List<String> columns();

        int rowCount();

        String cell(int row, int column);

        default List<String> cells(int row) {
            List<String> out = new ArrayList<>();
            for (int c = 0; c < columns().size(); c++) {
                out.add(cell(row, c));
            }
            return out;
        }
    }

    static Grid grid(Node node) {
        if (node instanceof TableView) {
            TableView<?> table = (TableView<?>) node;
            return new Grid() {
                @Override
                public List<String> columns() {
                    return columnTexts(NodeInfo.leafColumns(table.getColumns()));
                }

                @Override
                public int rowCount() {
                    return NodeInfo.size(table.getItems());
                }

                @Override
                public String cell(int row, int column) {
                    Object v = NodeInfo.leafColumns(table.getColumns()).get(column).getCellData(row);
                    return v == null ? "" : String.valueOf(v);
                }
            };
        }
        if (node instanceof TreeTableView) {
            TreeTableView<?> table = (TreeTableView<?>) node;
            return new Grid() {
                @Override
                public List<String> columns() {
                    return columnTexts(NodeInfo.leafColumns(table.getColumns()));
                }

                @Override
                public int rowCount() {
                    return table.getExpandedItemCount();
                }

                @Override
                public String cell(int row, int column) {
                    Object v = NodeInfo.treeTableCellValue(NodeInfo.leafColumns(table.getColumns()).get(column), table, table.getTreeItem(row));
                    return v == null ? "" : String.valueOf(v);
                }
            };
        }
        throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node) + " is not a TableView/TreeTableView");
    }

    private static List<String> columnTexts(List<? extends TableColumnBase<?, ?>> columns) {
        List<String> out = new ArrayList<>();
        for (TableColumnBase<?, ?> c : columns) {
            out.add(c.getText() == null ? "" : c.getText());
        }
        return out;
    }

    static Map<String, Object> tableCell(Map<String, String> p) {
        return FxThread.query(() -> {
            Node node = Params.node(p);
            int row = row(node, p);
            String column = p.get("column");
            if (node instanceof TableView) {
                TableView<?> table = (TableView<?>) node;
                TableColumn<?, ?> col = tableColumn(table, column);
                if (row < 0 || row >= NodeInfo.size(table.getItems())) {
                    throw new FxPilotException(404, Codes.ROW_NOT_FOUND, "Row " + row + " not found ("
                            + NodeInfo.size(table.getItems()) + " rows)");
                }
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("row", row);
                m.put("column", col.getText());
                m.put("value", col.getCellData(row));
                return m;
            }
            if (node instanceof TreeTableView) {
                TreeTableView<?> table = (TreeTableView<?>) node;
                TreeTableColumn<?, ?> col = treeTableColumn(table, column);
                if (row < 0 || row >= table.getExpandedItemCount()) {
                    throw new FxPilotException(404, Codes.ROW_NOT_FOUND, "Row " + row + " not found ("
                            + table.getExpandedItemCount() + " visible rows)");
                }
                // read the cell itself; splitting the row text breaks on cells that contain " | "
                Object value = NodeInfo.treeTableCellValue(col, table, table.getTreeItem(row));
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("row", row);
                m.put("column", col.getText());
                m.put("value", value == null ? null : String.valueOf(value));
                return m;
            }
            throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node) + " is not a TableView/TreeTableView");
        });
    }

    static void tableEdit(Node node, Map<String, String> p) {
        int row = row(node, p);
        String column = p.get("column");
        if (node instanceof TableView) {
            TableView<?> table = (TableView<?>) node;
            TableColumn<?, ?> col = tableColumn(table, column);
            table.getSelectionModel().select(row);
            table.scrollTo(row);
            table.edit(row, (TableColumn) col);
            return;
        }
        if (node instanceof TreeTableView) {
            TreeTableView<?> table = (TreeTableView<?>) node;
            TreeTableColumn<?, ?> col = treeTableColumn(table, column);
            table.getSelectionModel().select(row);
            table.edit(row, (TreeTableColumn) col);
            return;
        }
        throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node) + " is not a TableView/TreeTableView");
    }

    /**
     * Commits a new cell value the way an edited cell does: an edit-commit event on the column, which runs the
     * column's onEditCommit handler (by default it writes the value to the cell's property). This does not
     * depend on the cell being rendered, unlike typing into the editor.
     */
    static void tableCellSet(Node node, Map<String, String> p) {
        int row = row(node, p);
        String column = p.get("column");
        String value = p.get("value") == null ? "" : p.get("value");
        try {
            if (node instanceof TableView) {
                TableView table = (TableView) node;
                TableColumn col = tableColumn(table, column);
                requireEditable(table.isEditable() && col.isEditable(), col.getText());
                if (row < 0 || row >= NodeInfo.size(table.getItems())) {
                    throw new FxPilotException(404, Codes.ROW_NOT_FOUND, "Row " + row + " not found");
                }
                Event.fireEvent(col, new TableColumn.CellEditEvent(table, new TablePosition(table, row, col),
                        TableColumn.editCommitEvent(), value));
                table.refresh();
                return;
            }
            if (node instanceof TreeTableView) {
                TreeTableView table = (TreeTableView) node;
                TreeTableColumn col = treeTableColumn(table, column);
                requireEditable(table.isEditable() && col.isEditable(), col.getText());
                if (row < 0 || row >= table.getExpandedItemCount()) {
                    throw new FxPilotException(404, Codes.ROW_NOT_FOUND, "Row " + row + " not found");
                }
                Event.fireEvent(col, new TreeTableColumn.CellEditEvent(table, new TreeTablePosition(table, row, col),
                        TreeTableColumn.editCommitEvent(), value));
                table.refresh();
                return;
            }
        } catch (ClassCastException e) {
            throw new FxPilotException(400, Codes.INVALID_VALUE, "Column '" + column + "' does not hold text values: " + e.getMessage());
        }
        throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node) + " is not a TableView/TreeTableView");
    }

    private static void requireEditable(boolean editable, String column) {
        if (!editable) {
            throw new FxPilotException(400, Codes.UNSUPPORTED_ACTION, "Column '" + column + "' is not editable");
        }
    }

    static void tableSort(Node node, Map<String, String> p) {
        String column = Params.req(p, "column");
        String order = Params.opt(p, "order", "ASCENDING");
        if (node instanceof TableView) {
            TableView<?> table = (TableView<?>) node;
            TableColumn<?, ?> col = tableColumn(table, column);
            col.setSortType("DESCENDING".equalsIgnoreCase(order)
                    ? TableColumn.SortType.DESCENDING : TableColumn.SortType.ASCENDING);
            table.getSortOrder().setAll((TableColumn) col);
            table.sort();
            return;
        }
        if (node instanceof TreeTableView) {
            TreeTableView<?> table = (TreeTableView<?>) node;
            TreeTableColumn<?, ?> col = treeTableColumn(table, column);
            col.setSortType("DESCENDING".equalsIgnoreCase(order)
                    ? TreeTableColumn.SortType.DESCENDING : TreeTableColumn.SortType.ASCENDING);
            table.getSortOrder().setAll((TreeTableColumn) col);
            table.sort();
            return;
        }
        throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node) + " is not a TableView/TreeTableView");
    }

    static void tableColumn(Node node, Map<String, String> p) {
        String column = Params.req(p, "column");
        String action = Params.opt(p, "action", "visible");
        if (node instanceof TableView) {
            TableView<?> table = (TableView<?>) node;
            TableColumn<?, ?> col = tableColumn(table, column);
            switch (action) {
                case "visible": col.setVisible(Boolean.parseBoolean(Params.opt(p, "value", "true"))); break;
                case "width": col.setPrefWidth(Params.doubleVal(p, "value", col.getWidth())); break;
                case "order": {
                    requireTopLevel(table.getColumns().contains(col), col.getText());
                    int index = Params.intVal(p, "value", table.getColumns().indexOf(col));
                    table.getColumns().remove(col);
                    table.getColumns().add(Math.max(0, Math.min(index, table.getColumns().size())), (TableColumn) col);
                    break;
                }
                case "text": col.setText(Params.opt(p, "value", col.getText())); break;
                default: throw new FxPilotException(400, Codes.INVALID_VALUE, "Unknown column action '" + action + "'");
            }
            return;
        }
        if (node instanceof TreeTableView) {
            TreeTableView<?> table = (TreeTableView<?>) node;
            TreeTableColumn<?, ?> col = treeTableColumn(table, column);
            switch (action) {
                case "visible": col.setVisible(Boolean.parseBoolean(Params.opt(p, "value", "true"))); break;
                case "width": col.setPrefWidth(Params.doubleVal(p, "value", col.getWidth())); break;
                case "order": {
                    requireTopLevel(table.getColumns().contains(col), col.getText());
                    int index = Params.intVal(p, "value", table.getColumns().indexOf(col));
                    table.getColumns().remove(col);
                    table.getColumns().add(Math.max(0, Math.min(index, table.getColumns().size())), (TreeTableColumn) col);
                    break;
                }
                case "text": col.setText(Params.opt(p, "value", col.getText())); break;
                default: throw new FxPilotException(400, Codes.INVALID_VALUE, "Unknown column action '" + action + "'");
            }
            return;
        }
        throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node) + " is not a TableView/TreeTableView");
    }

    static void tableSelect(Node node, Map<String, String> p) {
        int row = row(node, p);
        MultipleSelectionModel<?> model = SelectionOps.selectionModel(node);
        if (model == null) {
            throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node) + " has no selection model");
        }
        model.clearAndSelect(row);
        if (node instanceof TableView) {
            ((TableView<?>) node).scrollTo(row);
        } else if (node instanceof TreeTableView) {
            ((TreeTableView<?>) node).scrollTo(row);
        }
    }

    static void tableScroll(Node node, Map<String, String> p) {
        int row = row(node, p);
        if (node instanceof TableView) {
            ((TableView<?>) node).scrollTo(row);
            return;
        }
        if (node instanceof TreeTableView) {
            ((TreeTableView<?>) node).scrollTo(row);
            return;
        }
        throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node) + " is not a TableView/TreeTableView");
    }

    /**
     * Resolves a column by index or text among the columns that hold cells (nested headers are replaced by
     * their children, so the index counts the cells of a row); a nested header itself is found by its exact text.
     */
    static TableColumn<?, ?> tableColumn(TableView<?> table, String spec) {
        return column(table.getColumns(), spec);
    }

    private static TreeTableColumn<?, ?> treeTableColumn(TreeTableView<?> table, String spec) {
        return column(table.getColumns(), spec);
    }

    private static <C extends TableColumnBase<?, ?>> C column(List<C> columns, String spec) {
        List<C> leaves = NodeInfo.leafColumns(columns);
        int index = columnIndex(leaves, spec);
        if (index >= 0 && index < leaves.size()) {
            return leaves.get(index);
        }
        C header = header(columns, spec);
        if (header != null) {
            return header;
        }
        throw new FxPilotException(404, Codes.ITEM_NOT_FOUND, "Column '" + spec + "' not found");
    }

    @SuppressWarnings("unchecked")
    private static <C extends TableColumnBase<?, ?>> C header(List<C> columns, String text) {
        for (C c : columns) {
            if (!c.getColumns().isEmpty()) {
                if (c.getText() != null && c.getText().equals(text)) {
                    return c;
                }
                C nested = header((List<C>) c.getColumns(), text);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    private static void requireTopLevel(boolean topLevel, String column) {
        if (!topLevel) {
            throw new FxPilotException(400, Codes.UNSUPPORTED_ACTION, "Column '" + column
                    + "' is nested in another column; only top-level columns can be reordered");
        }
    }

    private static int columnIndex(List<? extends TableColumnBase<?, ?>> columns, String spec) {
        if (spec == null || spec.isBlank()) {
            return 0;
        }
        try {
            return Integer.parseInt(spec.trim());
        } catch (NumberFormatException ignored) {
            // fall through to text matching
        }
        for (int i = 0; i < columns.size(); i++) {
            if (spec.equals(columns.get(i).getText())) {
                return i;
            }
        }
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).getText() != null && columns.get(i).getText().contains(spec)) {
                return i;
            }
        }
        return -1;
    }
}
