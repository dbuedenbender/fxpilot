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
import javafx.scene.control.TableColumnBase;
import javafx.scene.control.TableView;
import javafx.scene.control.TreeTableView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Text view of a {@link TableView} or the expanded rows of a {@link TreeTableView}, plus content-based row
 * conditions ({@code Column=Value[;Column=Value]}).
 */
final class TableGrid {

    private TableGrid() {
    }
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

    static int row(Node node, Map<String, String> p) {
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
                    return columnTexts(TableInfo.leafColumns(table.getColumns()));
                }

                @Override
                public int rowCount() {
                    return TableInfo.size(table.getItems());
                }

                @Override
                public String cell(int row, int column) {
                    Object v = TableInfo.leafColumns(table.getColumns()).get(column).getCellData(row);
                    return v == null ? "" : String.valueOf(v);
                }
            };
        }
        if (node instanceof TreeTableView) {
            TreeTableView<?> table = (TreeTableView<?>) node;
            return new Grid() {
                @Override
                public List<String> columns() {
                    return columnTexts(TableInfo.leafColumns(table.getColumns()));
                }

                @Override
                public int rowCount() {
                    return table.getExpandedItemCount();
                }

                @Override
                public String cell(int row, int column) {
                    Object v = TableInfo.treeTableCellValue(TableInfo.leafColumns(table.getColumns()).get(column), table, table.getTreeItem(row));
                    return v == null ? "" : String.valueOf(v);
                }
            };
        }
        throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node) + " is not a TableView/TreeTableView");
    }

    static List<String> columnTexts(List<? extends TableColumnBase<?, ?>> columns) {
        List<String> out = new ArrayList<>();
        for (TableColumnBase<?, ?> c : columns) {
            out.add(c.getText() == null ? "" : c.getText());
        }
        return out;
    }
}
