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
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumnBase;
import javafx.scene.control.TableView;
import javafx.scene.control.TreeTableCell;
import javafx.scene.control.TreeTableView;

import java.util.ArrayList;
import java.util.List;

/** Table cell locations and content-based row arguments for recorded table steps. */
final class RecorderTable {

    private RecorderTable() {
    }

    static final class CellLocation {
        final Node table;
        final int row;
        final String column;

        CellLocation(Node table, int row, String column) {
            this.table = table;
            this.row = row;
            this.column = column;
        }
    }

    static CellLocation cellLocationOf(Node node) {
        for (Node current = node; current != null; current = current.getParent()) {
            if (current instanceof TableCell) {
                TableCell<?, ?> cell = (TableCell<?, ?>) current;
                Node table = cell.getTableView();
                if (table != null && cell.getIndex() >= 0 && cell.getTableColumn() != null) {
                    return new CellLocation(table, cell.getIndex(), columnName(cell.getTableColumn()));
                }
            } else if (current instanceof TreeTableCell) {
                TreeTableCell<?, ?> cell = (TreeTableCell<?, ?>) current;
                Node table = cell.getTreeTableView();
                if (table != null && cell.getIndex() >= 0 && cell.getTableColumn() != null) {
                    return new CellLocation(table, cell.getIndex(), columnName(cell.getTableColumn()));
                }
            }
        }
        return null;
    }

    private static String columnName(TableColumnBase<?, ?> column) {
        String text = column.getText();
        return text == null || text.isBlank() ? "0" : text;
    }

    static Object safeRowArg(Node table, int row) {
        try {
            return rowArg(table, row);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Content condition "Column=Value" when a cell uniquely identifies the row, else the row index. It uses the
     * model values: they cost no rendering (a click must not wait for the cell factories of a large table), and a
     * replay compares model values first, so the condition finds the same row.
     */
    static Object rowArg(Node table, int row) {
        TableGrid.Grid grid = TableGrid.grid(table);
        List<String> columns = grid.columns();
        List<String> cells = grid.raws(row);
        for (int i = 0; i < columns.size() && i < cells.size(); i++) {
            String column = columns.get(i);
            String value = safe(cells.get(i)).trim();
            if (column == null || column.isBlank() || value.isEmpty()
                    || column.contains(";") || column.contains("=") || value.contains(";")) {
                continue;
            }
            int matches = 0;
            for (int r = 0; r < grid.rowCount(); r++) {
                if (safe(grid.raw(r, i)).trim().equals(value)) {
                    matches++;
                }
            }
            if (matches == 1) {
                return column + "=" + value;
            }
        }
        List<String> conditions = new ArrayList<>();
        boolean allSafe = !columns.isEmpty() && columns.size() == cells.size();
        for (int i = 0; allSafe && i < columns.size(); i++) {
            String column = columns.get(i);
            String value = safe(cells.get(i)).trim();
            if (column == null || column.isBlank() || column.contains(";") || column.contains("=")) {
                allSafe = false;
            } else if (!value.isEmpty() && !value.contains(";")) {
                conditions.add(column + "=" + value);
            }
        }
        if (allSafe && !conditions.isEmpty()) {
            int matches = 0;
            for (int r = 0; r < grid.rowCount(); r++) {
                if (matchesConditions(grid, r, conditions)) {
                    matches++;
                }
            }
            if (matches == 1) {
                return String.join(";", conditions);
            }
        }
        return Integer.valueOf(row);
    }

    private static boolean matchesConditions(TableGrid.Grid grid, int row, List<String> conditions) {
        List<String> columns = grid.columns();
        for (String condition : conditions) {
            int eq = condition.indexOf('=');
            int columnIndex = columns.indexOf(condition.substring(0, eq));
            if (columnIndex < 0 || !safe(grid.raw(row, columnIndex)).trim()
                    .equals(condition.substring(eq + 1))) {
                return false;
            }
        }
        return true;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
