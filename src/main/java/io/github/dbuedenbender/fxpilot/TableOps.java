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
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBoxBase;
import javafx.scene.control.Control;
import javafx.scene.control.IndexedCell;
import javafx.scene.control.MultipleSelectionModel;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableColumnBase;
import javafx.scene.control.TableView;
import javafx.scene.control.TablePosition;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeTableCell;
import javafx.scene.control.TreeTableColumn;
import javafx.scene.control.TreeTablePosition;
import javafx.scene.control.TreeTableView;
import javafx.scene.control.cell.PropertyValueFactory;
import javafx.scene.control.cell.TreeItemPropertyValueFactory;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import static io.github.dbuedenbender.fxpilot.TableGrid.Condition;
import static io.github.dbuedenbender.fxpilot.TableGrid.Grid;
import static io.github.dbuedenbender.fxpilot.TableGrid.columnTexts;
import static io.github.dbuedenbender.fxpilot.TableGrid.conditions;
import static io.github.dbuedenbender.fxpilot.TableGrid.grid;
import static io.github.dbuedenbender.fxpilot.TableGrid.row;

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
     * indices of the matching rows of the whole table. {@code from}, {@code to} and {@code limit} (default 1000, at
     * most 5000) page through large tables; they limit the returned rows, not the {@code where} search. Rows
     * outside the viewport are included. A cell is the text the user sees (formatted by the cell factory);
     * {@code raw=true} returns the values of the cell value factories instead. {@code where} matches the raw values and, only if none
     * matches (and not with {@code raw=true}), the shown text; see {@link TableGrid#find}.
     */
    static Map<String, Object> tableRows(Map<String, String> p) {
        boolean withCells = Params.bool(p, "cells");
        boolean raw = Params.bool(p, "raw");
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
            for (int r = from; r <= to; r++) {
                List<String> texts = raw ? grid.raws(r) : grid.cells(r);
                rows.add(String.join(" | ", texts));
                if (withCells) {
                    cells.add(texts);
                }
            }
            // where searches the whole table, not only the requested page: from/to/limit page the returned rows
            List<Integer> matches = where == null ? List.of() : TableGrid.find(grid, where, raw);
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

    /**
     * One cell: {@code value} is the text the cell shows (formatted by the cell factory), with {@code raw=true}
     * the value of the cell value factory.
     */
    static Map<String, Object> tableCell(Map<String, String> p) {
        boolean raw = Params.bool(p, "raw");
        return FxThread.query(() -> {
            Node node = Params.node(p);
            int row = row(node, p);
            String column = p.get("column");
            if (node instanceof TableView) {
                TableView<?> table = (TableView<?>) node;
                TableColumn<?, ?> col = tableColumn(table, column);
                if (row < 0 || row >= TableInfo.size(table.getItems())) {
                    throw new FxPilotException(404, Codes.ROW_NOT_FOUND, "Row " + row + " not found ("
                            + TableInfo.size(table.getItems()) + " rows)");
                }
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("row", row);
                m.put("column", col.getText());
                m.put("value", raw ? col.getCellData(row) : shownCell(table, col, row));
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
                Object value = raw ? TableInfo.treeTableCellValue(col, table, table.getTreeItem(row))
                        : shownCell(table, col, row);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("row", row);
                m.put("column", col.getText());
                m.put("value", value == null ? null : String.valueOf(value));
                return m;
            }
            throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node) + " is not a TableView/TreeTableView");
        });
    }

    /** Shown text of one cell; {@code null} for an empty cell whose value is null, as the raw read answers. */
    private static String shownCell(Control table, TableColumnBase<?, ?> col, int row) {
        List<? extends TableColumnBase<?, ?>> leaves = table instanceof TableView
                ? TableInfo.leafColumns(((TableView<?>) table).getColumns())
                : TableInfo.leafColumns(((TreeTableView<?>) table).getColumns());
        Object value = col instanceof TableColumn ? ((TableColumn<?, ?>) col).getCellData(row)
                : TableInfo.treeTableCellValue((TreeTableColumn<?, ?>) col, (TreeTableView<?>) table,
                        ((TreeTableView<?>) table).getTreeItem(row));
        int column = leaves.indexOf(col);
        if (column < 0) {
            // a group header column shows no cells of its own: its value, as before
            return value == null ? null : String.valueOf(value);
        }
        String text = grid(table).cell(row, column);
        return text.isEmpty() && value == null ? null : text;
    }

    static void tableEdit(Node node, Map<String, String> p) {
        startEditing(node, row(node, p), p.get("column"));
    }

    private static void startEditing(Node node, int row, String column) {
        if (node instanceof TableView) {
            TableView<?> table = (TableView<?>) node;
            TableColumn<?, ?> col = tableColumn(table, column);
            requireRow(node, row);
            if (table.getSelectionModel() != null) {
                table.getSelectionModel().clearAndSelect(row);
            }
            table.scrollTo(row);
            table.edit(row, (TableColumn) col);
            return;
        }
        if (node instanceof TreeTableView) {
            TreeTableView<?> table = (TreeTableView<?>) node;
            TreeTableColumn<?, ?> col = treeTableColumn(table, column);
            requireRow(node, row);
            if (table.getSelectionModel() != null) {
                table.getSelectionModel().clearAndSelect(row);
            }
            table.scrollTo(row);
            table.edit(row, (TreeTableColumn) col);
            return;
        }
        throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node) + " is not a TableView/TreeTableView");
    }

    private static void cancelEditing(Node node) {
        if (node instanceof TableView) {
            ((TableView<?>) node).edit(-1, null);
        } else if (node instanceof TreeTableView) {
            ((TreeTableView<?>) node).edit(-1, null);
        }
    }

    /**
     * Clicks into a cell with synthetic mouse events, so the table and its listeners react as to a user: a
     * click selects the row, a double click may start the cell editor or open what the application opens on a
     * double click. An active editor afterwards is named as {@code editor} in the answer.
     */
    static Map<String, Object> tableClick(Map<String, String> p) {
        int clicks = Params.bounded(p, "clicks", 1, 1, 3);
        String column = Params.req(p, "column");
        int[] clickedRow = new int[1];
        Node[] clickedTable = new Node[1];
        Map<String, Object> result = Params.action(p, n -> {
            clickedTable[0] = n;
            clickedRow[0] = row(n, p);
            Node cell = cellNode(n, clickedRow[0], column, true);
            DenyList.checkDenied("cell " + clickedRow[0] + "/" + column, cell);
            InputOps.clickNode(cell, Params.opt(p, "button", "PRIMARY"), clicks, p.get("modifiers"));
        });
        if ("done".equals(result.get("status")) && clickedTable[0] != null) {
            Map<String, Object> editor = FxThread.query(() -> editorInfo(clickedTable[0], clickedRow[0], column));
            if (editor != null) {
                result = new LinkedHashMap<>(result);
                result.put("editor", editor);
            }
        }
        return result;
    }

    /**
     * Opens the lookup of a cell editor that has a button (a field plus "...") by starting the editor like
     * {@link #tableEdit} and clicking the button ({@code buttonIndex}, default 0). A dialog it opens usually
     * is modal, so the answer is {@code pending}.
     */
    static Map<String, Object> tableLookup(Map<String, String> p) {
        String column = Params.req(p, "column");
        return Params.action(p, n -> {
            int row = row(n, p);
            int index = Params.intVal(p, "buttonIndex", 0);
            startEditing(n, row, column);
            Node cell;
            try {
                cell = cellNode(n, row, column, false);
            } catch (FxPilotException e) {
                cancelEditing(n);
                throw e;
            }
            List<Button> buttons = editorButtons(cell);
            if (buttons.isEmpty()) {
                cancelEditing(n);
                throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, "The cell editor of " + row + "/" + column
                        + " has no button; use action=edit");
            }
            if (index < 0 || index >= buttons.size()) {
                cancelEditing(n);
                throw new FxPilotException(404, Codes.ITEM_NOT_FOUND, "buttonIndex " + index + " out of range ("
                        + buttons.size() + " buttons in the editor)");
            }
            Button button = buttons.get(index);
            try {
                DenyList.checkDenied("lookup button", button);
                if (button.isDisabled()) {
                    throw new FxPilotException(409, Codes.NODE_DISABLED, "lookup button is disabled");
                }
            } catch (RuntimeException e) {
                cancelEditing(n);
                throw e;
            }
            button.fire();
        });
    }

    /** The rendered cell for a row/column; scrolls it into view first when asked. */
    private static Node cellNode(Node node, int row, String column, boolean scroll) {
        if (node instanceof TableView) {
            TableView<?> table = (TableView<?>) node;
            TableColumn<?, ?> col = tableColumn(table, column);
            requireRow(node, row);
            if (scroll) {
                table.scrollTo(row);
            }
            table.applyCss();
            table.layout();
            for (Node n : table.lookupAll(".table-cell")) {
                if (n instanceof TableCell) {
                    TableCell<?, ?> cell = (TableCell<?, ?>) n;
                    if (cell.isVisible() && cell.getIndex() == row && cell.getTableColumn() == col) {
                        return cell;
                    }
                }
            }
        } else if (node instanceof TreeTableView) {
            TreeTableView<?> table = (TreeTableView<?>) node;
            TreeTableColumn<?, ?> col = treeTableColumn(table, column);
            requireRow(node, row);
            if (scroll) {
                table.scrollTo(row);
            }
            table.applyCss();
            table.layout();
            for (Node n : table.lookupAll(".tree-table-cell")) {
                if (n instanceof TreeTableCell) {
                    TreeTableCell<?, ?> cell = (TreeTableCell<?, ?>) n;
                    if (cell.isVisible() && cell.getIndex() == row && cell.getTableColumn() == col) {
                        return cell;
                    }
                }
            }
        } else {
            throw new FxPilotException(400, Codes.UNSUPPORTED_NODE,
                    Selectors.typeName(node) + " is not a TableView/TreeTableView");
        }
        throw new FxPilotException(404, Codes.NODE_NOT_FOUND, "Cell " + row + "/" + column
                + " is not rendered; scroll it into view first");
    }

    private static void requireRow(Node node, int row) {
        if (node instanceof TableView) {
            int count = TableInfo.size(((TableView<?>) node).getItems());
            if (row < 0 || row >= count) {
                throw new FxPilotException(404, Codes.ROW_NOT_FOUND, "Row " + row + " not found (" + count + " rows)");
            }
        } else if (node instanceof TreeTableView) {
            int count = ((TreeTableView<?>) node).getExpandedItemCount();
            if (row < 0 || row >= count) {
                throw new FxPilotException(404, Codes.ROW_NOT_FOUND, "Row " + row + " not found (" + count + " visible rows)");
            }
        }
    }

    private static Map<String, Object> editorInfo(Node node, int row, String column) {
        Node cell;
        try {
            cell = cellNode(node, row, column, false);
        } catch (FxPilotException e) {
            return null;
        }
        Node editor = findEditor(cell, 0);
        if (editor == null) {
            return null;
        }
        Map<String, Object> m = new LinkedHashMap<>(NodeInfo.info(editor));
        m.put("row", row);
        m.put("column", cellColumn(cell));
        return m;
    }

    private static Node findEditor(Node node, int depth) {
        if (depth > 10) {
            return null;
        }
        if (node instanceof TextInputControl || node instanceof ComboBoxBase) {
            return node;
        }
        if (node instanceof Parent) {
            for (Node child : ((Parent) node).getChildrenUnmodifiable()) {
                if (!child.isVisible()) {
                    continue;
                }
                Node found = findEditor(child, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static String cellColumn(Node cell) {
        if (cell instanceof TableCell) {
            return ((TableCell<?, ?>) cell).getTableColumn().getText();
        }
        if (cell instanceof TreeTableCell) {
            return ((TreeTableCell<?, ?>) cell).getTableColumn().getText();
        }
        return null;
    }

    /** Visible buttons inside a cell editor, in node order. */
    private static List<Button> editorButtons(Node cell) {
        List<Button> out = new ArrayList<>();
        collectButtons(cell, out, 0);
        return out;
    }

    private static void collectButtons(Node node, List<Button> out, int depth) {
        if (depth > 10 || !node.isVisible()) {
            return;
        }
        if (node instanceof Button) {
            out.add((Button) node);
            return;
        }
        if (node instanceof Parent) {
            for (Node child : ((Parent) node).getChildrenUnmodifiable()) {
                if (child.isVisible()) {
                    collectButtons(child, out, depth + 1);
                }
            }
        }
    }

    /**
     * Commits a new cell value the way an edited cell does: an edit-commit event on the column, which runs the
     * column's onEditCommit handler (by default it writes the value to the cell's property). This does not
     * depend on the cell being rendered, unlike typing into the editor. The text becomes a value of the column's
     * type first, see {@link ValueTexts#cellValue}.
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
                if (row < 0 || row >= TableInfo.size(table.getItems())) {
                    throw new FxPilotException(404, Codes.ROW_NOT_FOUND, "Row " + row + " not found");
                }
                Object typed = ValueTexts.cellValue(cell(() -> (IndexedCell) col.getCellFactory().call(col)),
                        col.getCellObservableValue(row),
                        () -> columnType(col.getCellData(row), col.getCellValueFactory(), table.getItems().get(row),
                                table.getItems().size(), col::getCellData), value, col.getText());
                Event.fireEvent(col, new TableColumn.CellEditEvent(table, new TablePosition(table, row, col),
                        TableColumn.editCommitEvent(), typed));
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
                TreeItem item = table.getTreeItem(row);
                Object typed = ValueTexts.cellValue(cell(() -> (IndexedCell) col.getCellFactory().call(col)),
                        col.getCellObservableValue(row),
                        () -> columnType(TableInfo.treeTableCellValue(col, table, item), col.getCellValueFactory(),
                                item == null ? null : item.getValue(), table.getExpandedItemCount(),
                                r -> TableInfo.treeTableCellValue(col, table, table.getTreeItem(r))), value, col.getText());
                Event.fireEvent(col, new TreeTableColumn.CellEditEvent(table, new TreeTablePosition(table, row, col),
                        TreeTableColumn.editCommitEvent(), typed));
                table.refresh();
                return;
            }
        } catch (ClassCastException e) {
            throw new FxPilotException(400, Codes.INVALID_VALUE, "Column '" + column + "' does not accept this value: " + e.getMessage());
        }
        throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node) + " is not a TableView/TreeTableView");
    }

    /** A cell to ask for its string converter and choices, or null when the application's factory fails. */
    private static IndexedCell<?> cell(Supplier<IndexedCell<?>> factory) {
        try {
            return factory.get();
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    /** Rows searched for a value that shows the type of a column whose own cell is empty. */
    private static final int MAX_TYPE_ROWS = 1000;

    /** Type of the values in a column: of the cell itself, else of the bean getter behind it or of another row. */
    private static Class<?> columnType(Object current, Object valueFactory, Object bean, int rows, IntFunction<Object> values) {
        if (current != null) {
            return current.getClass();
        }
        String property = valueFactory instanceof PropertyValueFactory ? ((PropertyValueFactory) valueFactory).getProperty()
                : valueFactory instanceof TreeItemPropertyValueFactory
                ? ((TreeItemPropertyValueFactory) valueFactory).getProperty() : null;
        if (bean != null && property != null && !property.isEmpty()) {
            try {
                Class<?> type = bean.getClass().getMethod("get" + Character.toUpperCase(property.charAt(0))
                        + property.substring(1)).getReturnType();
                if (type.isEnum() || type != Object.class && !Modifier.isAbstract(type.getModifiers())) {
                    return type;
                }
            } catch (NoSuchMethodException e) {
                // a property without getter; the other rows may tell
            }
        }
        for (int r = 0; r < rows && r < MAX_TYPE_ROWS; r++) {
            Object value = values.apply(r);
            if (value != null) {
                return value.getClass();
            }
        }
        return null;
    }

    private static void requireEditable(boolean editable, String column) {
        if (!editable) {
            throw new FxPilotException(400, Codes.UNSUPPORTED_ACTION, "Column '" + column + "' is not editable");
        }
    }

    static void tableSort(Node node, Map<String, String> p) {
        String column = Params.req(p, "column");
        String order = Params.opt(p, "order", "ASCENDING");
        if (!"ASCENDING".equalsIgnoreCase(order) && !"DESCENDING".equalsIgnoreCase(order)) {
            throw new FxPilotException(400, Codes.INVALID_VALUE, "order must be ASCENDING or DESCENDING, not '" + order + "'");
        }
        boolean descending = "DESCENDING".equalsIgnoreCase(order);
        if (node instanceof TableView) {
            TableView<?> table = (TableView<?>) node;
            TableColumn<?, ?> col = tableColumn(table, column);
            col.setSortType(descending
                    ? TableColumn.SortType.DESCENDING : TableColumn.SortType.ASCENDING);
            table.getSortOrder().setAll((TableColumn) col);
            table.sort();
            return;
        }
        if (node instanceof TreeTableView) {
            TreeTableView<?> table = (TreeTableView<?>) node;
            TreeTableColumn<?, ?> col = treeTableColumn(table, column);
            col.setSortType(descending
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
                case "visible": col.setVisible(Params.bool(p, "value", true)); break;
                case "width": col.setPrefWidth(Params.doubleVal(p, "value", col.getWidth())); break;
                case "order": {
                    requireTopLevel(table.getColumns().contains(col), col.getText());
                    int index = Params.intVal(p, "value", table.getColumns().indexOf(col));
                    table.getColumns().remove(col);
                    table.getColumns().add(Math.max(0, Math.min(index, table.getColumns().size())), (TableColumn) col);
                    break;
                }
                case "text": col.setText(p.get("value") != null ? p.get("value") : col.getText()); break;
                default: throw new FxPilotException(400, Codes.INVALID_VALUE, "Unknown column action '" + action + "'");
            }
            return;
        }
        if (node instanceof TreeTableView) {
            TreeTableView<?> table = (TreeTableView<?>) node;
            TreeTableColumn<?, ?> col = treeTableColumn(table, column);
            switch (action) {
                case "visible": col.setVisible(Params.bool(p, "value", true)); break;
                case "width": col.setPrefWidth(Params.doubleVal(p, "value", col.getWidth())); break;
                case "order": {
                    requireTopLevel(table.getColumns().contains(col), col.getText());
                    int index = Params.intVal(p, "value", table.getColumns().indexOf(col));
                    table.getColumns().remove(col);
                    table.getColumns().add(Math.max(0, Math.min(index, table.getColumns().size())), (TreeTableColumn) col);
                    break;
                }
                case "text": col.setText(p.get("value") != null ? p.get("value") : col.getText()); break;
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
        if (!(node instanceof TableView) && !(node instanceof TreeTableView)) {
            throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node) + " is not a TableView/TreeTableView");
        }
        requireRow(node, row);
        model.clearAndSelect(row);
        if (node instanceof TableView) {
            ((TableView<?>) node).scrollTo(row);
        } else {
            ((TreeTableView<?>) node).scrollTo(row);
        }
    }

    static void tableScroll(Node node, Map<String, String> p) {
        int row = row(node, p);
        if (node instanceof TableView) {
            requireRow(node, row);
            ((TableView<?>) node).scrollTo(row);
            return;
        }
        if (node instanceof TreeTableView) {
            requireRow(node, row);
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
        List<C> leaves = TableInfo.leafColumns(columns);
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