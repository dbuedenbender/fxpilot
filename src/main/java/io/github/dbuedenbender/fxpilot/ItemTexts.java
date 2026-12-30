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
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.util.Callback;
import javafx.util.StringConverter;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The entries of a ComboBox, ChoiceBox or ListView as the user reads them: the text of the control's cell factory
 * or string converter, with {@code toString()} as fallback.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
final class ItemTexts {

    /** Budget for a node snapshot, which can cover many lists; without it the shown texts are left out. */
    private static final long INFO_BUDGET_MS = 200;

    private final List<?> items;
    private final StringConverter converter;
    private final Callback cellFactory;
    private final ListView view;
    private final long budgetMs;
    private final long deadline;

    private ItemTexts(Node node, long budgetMs) {
        this.budgetMs = budgetMs;
        this.deadline = System.nanoTime() + budgetMs * 1_000_000L;
        if (node instanceof ComboBox) {
            ComboBox combo = (ComboBox) node;
            items = combo.getItems();
            converter = combo.getConverter();
            cellFactory = combo.getCellFactory();
            view = cellFactory == null || items == null ? null : new ListView(combo.getItems());
        } else if (node instanceof ChoiceBox) {
            items = ((ChoiceBox) node).getItems();
            converter = ((ChoiceBox) node).getConverter();
            cellFactory = null;
            view = null;
        } else {
            view = (ListView) node;
            items = view.getItems();
            converter = null;
            cellFactory = view.getCellFactory();
        }
    }

    /**
     * Index of the entry that {@code index} or {@code value} names, -1 without a match. {@code toString()} is
     * compared first, so an existing plan selects the same entry, then the shown text.
     */
    static int indexOf(Node node, String value, String index) {
        ItemTexts texts = new ItemTexts(node, TableGrid.CellTexts.BUDGET_MS);
        int count = TableInfo.size(texts.items);
        if (index != null && !index.isBlank()) {
            int i = Integer.parseInt(index.trim());
            return i >= 0 && i < count ? i : -1;
        }
        if (value == null) {
            return -1;
        }
        for (int i = 0; i < count; i++) {
            Object item = texts.items.get(i);
            if (item != null && value.equals(item.toString())) {
                return i;
            }
        }
        if (value.isEmpty()) {
            return -1;
        }
        int[] hit = {-1};
        texts.render(count, (i, text) -> {
            if (value.equals(text)) {
                hit[0] = i;
            }
            return hit[0] < 0;
        });
        return hit[0];
    }

    /** The first entries as shown, for "Available: ..." messages. */
    static List<String> available(Node node) {
        List<String> shown = shown(node);
        return shown != null ? shown : TableInfo.items(new ItemTexts(node, 0).items);
    }

    /** The entries as shown, or null when that is what {@code toString()} gives anyway. */
    static List<String> shown(Node node) {
        ItemTexts texts = new ItemTexts(node, INFO_BUDGET_MS);
        if (texts.items == null || texts.converter == null && texts.cellFactory == null) {
            return null;
        }
        List<String> raw = TableInfo.items(texts.items);
        List<String> shown = new ArrayList<>();
        try {
            texts.render(Math.min(texts.items.size(), TableInfo.MAX_ITEMS), (i, text) -> shown.add(text));
        } catch (FxPilotException e) {
            return null;
        }
        if (raw.size() > shown.size()) {
            shown.add(raw.get(raw.size() - 1));
        }
        return shown.equals(raw) ? null : shown;
    }

    /** The value as the closed ComboBox or ChoiceBox shows it, or null when that is its {@code toString()}. */
    static String shownValue(Node node) {
        Object value;
        String text = null;
        if (node instanceof ComboBox) {
            ComboBox<?> combo = (ComboBox<?>) node;
            value = combo.getValue();
            if (!combo.isEditable() && combo.getButtonCell() != null) {
                text = combo.getButtonCell().getText();
            }
            if (text == null || text.isEmpty()) {
                text = converted(combo.getConverter(), value);
            }
        } else {
            value = ((ChoiceBox<?>) node).getValue();
            text = converted(((ChoiceBox<?>) node).getConverter(), value);
        }
        return value == null || text == null || text.equals(value.toString()) ? null : text;
    }

    private static String converted(StringConverter converter, Object item) {
        if (converter == null) {
            return null;
        }
        try {
            return converter.toString(item);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private interface Visitor {
        /** False ends the walk. */
        boolean visit(int index, String text);
    }

    private void render(int count, Visitor visitor) {
        ListCell cell = null;
        try {
            for (int i = 0; i < count; i++) {
                if (System.nanoTime() > deadline) {
                    throw new FxPilotException(422, Codes.TABLE_TOO_SLOW, "Reading the shown text of the entries took"
                            + " longer than " + budgetMs + " ms (" + i + " of " + count + "); select by index");
                }
                String text = null;
                if (cellFactory != null) {
                    try {
                        if (cell == null) {
                            cell = (ListCell) cellFactory.call(view);
                            // a row being edited must not start an edit on this cell too
                            cell.setEditable(false);
                            cell.updateListView(view);
                        }
                        cell.updateIndex(i);
                        text = TableGrid.CellTexts.textOf(cell);
                    } catch (RuntimeException | LinkageError e) {
                        release(cell);
                        cell = null;
                    }
                }
                if (text == null || text.isEmpty()) {
                    text = converted(converter, items.get(i));
                }
                if (text == null || text.isEmpty()) {
                    text = Objects.toString(items.get(i), null);
                }
                if (!visitor.visit(i, text)) {
                    return;
                }
            }
        } finally {
            release(cell);
        }
    }

    /** Lets the application's updateItem unbind from the last entry and drops the listeners on the list. */
    private static void release(ListCell cell) {
        if (cell == null) {
            return;
        }
        try {
            cell.updateIndex(-1);
            cell.updateListView(null);
        } catch (RuntimeException | LinkageError ignored) {
            // a cell in a broken state is dropped anyway
        }
    }
}
