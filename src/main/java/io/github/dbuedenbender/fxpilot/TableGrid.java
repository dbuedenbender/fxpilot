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
import javafx.scene.Parent;
import javafx.scene.control.*;

import java.util.*;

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
        List<Integer> found = find(grid, conditions, false);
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

    /**
     * Rows matching the conditions. The raw values are searched first, as before the shown text existed: that costs
     * no rendering, and a plan or script that names raw values finds the same rows as it always did, never more.
     * Only when no row matches by its raw values (and {@code rawOnly} is false) are the rows searched again, a
     * condition then matching the text the user sees in the cell or the raw value.
     */
    static List<Integer> find(Grid grid, List<Condition> conditions, boolean rawOnly) {
        List<Integer> found = new ArrayList<>();
        for (int r = 0; r < grid.rowCount(); r++) {
            if (matches(grid, r, conditions, true)) {
                found.add(r);
            }
        }
        if (!found.isEmpty() || rawOnly) {
            return found;
        }
        for (int r = 0; r < grid.rowCount(); r++) {
            if (matches(grid, r, conditions, false)) {
                found.add(r);
            }
        }
        return found;
    }

    /**
     * Whether one row matches: with {@code rawOnly} by its raw values only (no cell is rendered), otherwise each
     * condition by the raw value or the shown text, the raw value compared first.
     */
    static boolean matches(Grid grid, int row, List<Condition> conditions, boolean rawOnly) {
        for (Condition c : conditions) {
            if (!c.value.equals(grid.raw(row, c.column).trim())
                    && (rawOnly || !c.value.equals(grid.cell(row, c.column).trim()))) {
                return false;
            }
        }
        return true;
    }

    /**
     * View of a TableView or of the expanded rows of a TreeTableView. {@link #cell} is the text the cell shows
     * (its cell factory formats the value, e.g. a status enum as a translated word or a date with the
     * application's pattern); {@link #raw} is the value of the cell value factory as {@code String.valueOf}.
     */
    interface Grid {
        List<String> columns();

        int rowCount();

        String cell(int row, int column);

        /** The raw value; a grid without formatting (e.g. in tests) answers its cell text. */
        default String raw(int row, int column) {
            return cell(row, column);
        }

        default List<String> cells(int row) {
            List<String> out = new ArrayList<>();
            for (int c = 0; c < columns().size(); c++) {
                out.add(cell(row, c));
            }
            return out;
        }

        default List<String> raws(int row) {
            List<String> out = new ArrayList<>();
            for (int c = 0; c < columns().size(); c++) {
                out.add(raw(row, c));
            }
            return out;
        }
    }

    static Grid grid(Node node) {
        return grid(node, CellTexts.BUDGET_MS);
    }

    /** {@link #grid(Node)} with a custom render budget for tests. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static Grid grid(Node node, long budgetMs) {
        if (node instanceof TableView) {
            TableView table = (TableView) node;
            List<TableColumn> leaves = TableInfo.leafColumns((List<TableColumn>) table.getColumns());
            CellTexts texts = new CellTexts(budgetMs);
            return new Grid() {
                @Override
                public List<String> columns() {
                    return columnTexts((List) leaves);
                }

                @Override
                public int rowCount() {
                    return TableInfo.size(table.getItems());
                }

                @Override
                public String raw(int row, int column) {
                    Object v = value(row, column);
                    return v == null ? "" : String.valueOf(v);
                }

                private Object value(int row, int column) {
                    return leaves.get(column).getCellData(row);
                }

                @Override
                public String cell(int row, int column) {
                    TableColumn col = leaves.get(column);
                    String shown = texts.offscreen(col, () -> {
                        TableCell cell = (TableCell) col.getCellFactory().call(col);
                        TableRow tableRow = new TableRow();
                        return new CellTexts.Offscreen(cell, tableRow, () -> {
                            cell.updateTableView(table);
                            cell.updateTableColumn(col);
                            tableRow.updateTableView(table);
                            cell.updateTableRow(tableRow);
                        }, () -> {
                            cell.updateTableRow(null);
                            cell.updateTableColumn(null);
                            cell.updateTableView(null);
                            tableRow.updateTableView(null);
                        });
                    }, row);
                    return shown != null ? shown : raw(row, column);
                }
            };
        }
        if (node instanceof TreeTableView) {
            TreeTableView table = (TreeTableView) node;
            List<TreeTableColumn> leaves = TableInfo.leafColumns((List<TreeTableColumn>) table.getColumns());
            CellTexts texts = new CellTexts(budgetMs);
            return new Grid() {
                @Override
                public List<String> columns() {
                    return columnTexts((List) leaves);
                }

                @Override
                public int rowCount() {
                    return table.getExpandedItemCount();
                }

                @Override
                public String raw(int row, int column) {
                    Object v = value(row, column);
                    return v == null ? "" : String.valueOf(v);
                }

                private Object value(int row, int column) {
                    return TableInfo.treeTableCellValue(leaves.get(column), table, table.getTreeItem(row));
                }

                @Override
                public String cell(int row, int column) {
                    TreeTableColumn col = leaves.get(column);
                    String shown = texts.offscreen(col, () -> {
                        TreeTableCell cell = (TreeTableCell) col.getCellFactory().call(col);
                        TreeTableRow tableRow = new TreeTableRow();
                        return new CellTexts.Offscreen(cell, tableRow, () -> {
                            cell.updateTreeTableView(table);
                            cell.updateTreeTableColumn(col);
                            tableRow.updateTreeTableView(table);
                            cell.updateTreeTableRow(tableRow);
                        }, () -> {
                            cell.updateTreeTableRow(null);
                            cell.updateTreeTableColumn(null);
                            cell.updateTreeTableView(null);
                            tableRow.updateTreeTableView(null);
                        });
                    }, row);
                    return shown != null ? shown : raw(row, column);
                }
            };
        }
        throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node) + " is not a TableView/TreeTableView");
    }

    /**
     * The text a table cell shows. Every row is rendered off screen by a cell from the column's own cell factory,
     * one per column and reused for every row, so the formatting applies to all rows the same way, on screen or
     * not. {@code null} means "no text": an empty cell, a cell that shows only a graphic such as a check box, or
     * a cell factory that fails; the caller then uses the raw value.
     * <p>
     * The off-screen cell must not disturb the application: it is not editable, so a row being edited does not
     * start (and then cancel) an edit on it and fire the column's edit handlers, and it is attached to the table
     * only while it renders one row, so it keeps no listener on the table and no binding to an item afterwards.
     * Rendering has a time budget, so a large table cannot block the FX thread.
     */
    static final class CellTexts {

        /** Rendering stops after this time, below the endpoint's 10 s FX query timeout. */
        static final long BUDGET_MS = 5_000;

        /** An off-screen cell and its row (cells may read {@code getTableRow()}), attached only while rendering. */
        static final class Offscreen {
            final IndexedCell<?> cell;
            final IndexedCell<?> row;
            final Runnable attach;
            final Runnable detach;

            Offscreen(IndexedCell<?> cell, IndexedCell<?> row, Runnable attach, Runnable detach) {
                this.cell = cell;
                this.row = row;
                this.attach = attach;
                this.detach = detach;
                cell.setEditable(false);
            }
        }

        private final Map<TableColumnBase<?, ?>, Offscreen> offscreen = new IdentityHashMap<>();
        private final Set<TableColumnBase<?, ?>> failed = Collections.newSetFromMap(new IdentityHashMap<>());
        private final long deadline;
        private int renderedCells;

        CellTexts(long budgetMs) {
            this.deadline = System.nanoTime() + budgetMs * 1_000_000L;
        }

        String offscreen(TableColumnBase<?, ?> column, java.util.function.Supplier<Offscreen> factory, int row) {
            if (failed.contains(column)) {
                return null;
            }
            if (System.nanoTime() > deadline) {
                throw new FxPilotException(422, Codes.TABLE_TOO_SLOW, "Reading the shown cell text took longer than "
                        + BUDGET_MS / 1000 + " s (" + renderedCells + " cells). Pass raw=true to read or match the model"
                        + " values, or read fewer rows with from/to/limit.");
            }
            Offscreen o = offscreen.get(column);
            if (o == null) {
                try {
                    o = factory.get();
                } catch (RuntimeException | LinkageError e) {
                    // the cell factory itself fails: the raw value for every row of this column, never a mix
                    failed.add(column);
                    return null;
                }
                offscreen.put(column, o);
            }
            renderedCells++;
            try {
                o.attach.run();
                o.row.updateIndex(row);
                o.cell.updateIndex(row);
                return textOf(o.cell);
            } catch (RuntimeException | LinkageError e) {
                // the application's updateItem fails for this item: the raw value for this row (the same on every
                // read, wherever the row is scrolled), and a fresh cell for the next row
                offscreen.remove(column);
                return null;
            } finally {
                detach(o);
            }
        }

        private static void detach(Offscreen o) {
            try {
                o.cell.updateIndex(-1);
                o.row.updateIndex(-1);
                o.detach.run();
            } catch (RuntimeException | LinkageError ignored) {
                // a cell in a broken state is dropped anyway (see offscreen)
            }
        }

        static String textOf(IndexedCell<?> cell) {
            if (cell.isEmpty()) {
                return null;
            }
            String text = cell.getText();
            if (text != null && !text.isEmpty()) {
                return text;
            }
            String graphic = graphicText(cell.getGraphic());
            if (graphic != null && !graphic.isEmpty()) {
                return graphic;
            }
            return cell.getGraphic() == null && text != null ? "" : null;
        }

        /** Text of a label or text field a cell shows as its graphic; a check box or image has none. */
        private static String graphicText(Node graphic) {
            if (graphic == null || graphic instanceof CheckBox) {
                return null;
            }
            if (graphic instanceof Labeled) {
                return ((Labeled) graphic).getText();
            }
            if (graphic instanceof TextInputControl && !(graphic instanceof PasswordField)) {
                return ((TextInputControl) graphic).getText();
            }
            if (graphic instanceof Parent) {
                for (Node child : ((Parent) graphic).getChildrenUnmodifiable()) {
                    String text = graphicText(child);
                    if (text != null && !text.isEmpty()) {
                        return text;
                    }
                }
            }
            return null;
        }
    }

    static List<String> columnTexts(List<? extends TableColumnBase<?, ?>> columns) {
        List<String> out = new ArrayList<>();
        for (TableColumnBase<?, ?> c : columns) {
            out.add(c.getText() == null ? "" : c.getText());
        }
        return out;
    }
}
