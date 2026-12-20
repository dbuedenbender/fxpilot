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
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.control.Labeled;
import javafx.scene.control.MultipleSelectionModel;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;

import java.util.ArrayList;
import java.util.List;

/** Test access to package-private endpoint state and user-event simulation for the MCP tests. */
public final class TestEndpoint {

    private TestEndpoint() {
    }

    public static int port() {
        return FxPilotServer.port();
    }

    public static void resetDenyList() {
        DenyList.setDenyPatterns(null);
    }

    private static MouseEvent userInputEvent() {
        return new MouseEvent(MouseEvent.MOUSE_MOVED, 0, 0, 0, 0, MouseButton.PRIMARY, 0,
                false, false, false, false, false, false, false, false, false, false, null);
    }

    /** Marks a user input dispatch so synchronous changes in the same FX runnable are attributed to the user. */
    public static void markUserInput(Node target) {
        Event.fireEvent(target, userInputEvent());
    }

    /** Fires a real primary mouse click through the JavaFX event pipeline, outside FxPilot's synthetic guard. */
    public static void click(String selector) throws Exception {
        TestUi.onFx(() -> {
            Node node = Selectors.find(selector);
            markUserInput(node);
            InputOps.clickNode(node, "PRIMARY", 1, null);
        });
    }

    /** Focuses a text input and changes its text (each value in order), like a user editing it. */
    public static void setText(String selector, String... values) throws Exception {
        TestUi.onFx(() -> {
            Node node = Selectors.find(selector);
            if (!(node instanceof TextInputControl)) {
                throw new IllegalArgumentException(selector + " is not a text input");
            }
            TextInputControl input = (TextInputControl) node;
            markUserInput(input);
            input.requestFocus();
            for (String value : values) {
                input.setText(value);
            }
        });
    }

    /** Moves focus away from a text input, which commits its pending edit. */
    public static void focus(String selector) throws Exception {
        TestUi.onFx(() -> {
            Node node = Selectors.find(selector);
            markUserInput(node);
            node.requestFocus();
        });
    }

    /** Selects indices as one user gesture; switches the control to multiple selection when more than one index is given. */
    public static void setSelection(String selector, int... indices) throws Exception {
        TestUi.onFx(() -> {
            Node node = Selectors.find(selector);
            markUserInput(node);
            MultipleSelectionModel<?> model = SelectionOps.selectionModel(node);
            if (model == null) {
                throw new IllegalArgumentException(selector + " has no selection model");
            }
            if (indices.length > 1 && model.getSelectionMode() != SelectionMode.MULTIPLE) {
                model.setSelectionMode(SelectionMode.MULTIPLE);
            }
            model.clearSelection();
            for (int index : indices) {
                model.select(index);
            }
        });
    }

    /** Clears a selection as one user gesture. */
    public static void clearSelection(String selector) throws Exception {
        TestUi.onFx(() -> {
            Node node = Selectors.find(selector);
            markUserInput(node);
            MultipleSelectionModel<?> model = SelectionOps.selectionModel(node);
            if (model == null) {
                throw new IllegalArgumentException(selector + " has no selection model");
            }
            model.clearSelection();
        });
    }

    /** Fires a KEY_PRESSED event at a node, like a user pressing a key or shortcut. */
    public static void pressKey(String selector, KeyCode code, boolean control, boolean shift, boolean alt, boolean meta)
            throws Exception {
        TestUi.onFx(() -> {
            Node node = Selectors.find(selector);
            Event.fireEvent(node, new KeyEvent(KeyEvent.KEY_PRESSED, KeyEvent.CHAR_UNDEFINED, "", code,
                    shift, control, alt, meta));
        });
    }

    /** Add a menu item to an existing Menu of the fixture's MenuBar, as an app dynamically would. */
    public static void addMenuBarItem(String menuText, String itemText) throws Exception {
        TestUi.onFx(() -> {
            javafx.scene.control.MenuBar bar = (javafx.scene.control.MenuBar) Selectors.find("menuBar");
            for (javafx.scene.control.Menu menu : bar.getMenus()) {
                if (menuText.equals(menu.getText())) {
                    menu.getItems().add(new javafx.scene.control.MenuItem(itemText));
                    return;
                }
            }
            throw new IllegalArgumentException("missing menu " + menuText);
        });
    }

    /** Selected indices of a ListView/TableView/TreeView/TreeTableView, in ascending order. */
    public static List<Integer> selectedIndices(String selector) throws Exception {
        return FxThread.query(() -> {
            List<Integer> copy = new ArrayList<>(SelectionOps.selectionModel(Selectors.find(selector)) == null
                    ? List.of() : SelectionOps.selectionModel(Selectors.find(selector)).getSelectedIndices());
            copy.sort(Integer::compareTo);
            return copy;
        });
    }

    /** Fires a press/drag/release gesture inside a Canvas node. */
    public static void dragOnCanvas(String selector) throws Exception {
        TestUi.onFx(() -> {
            Node canvas = Selectors.find(selector);
            Bounds b = canvas.localToScene(canvas.getBoundsInLocal());
            double x1 = b.getMinX() + 10;
            double y1 = b.getMinY() + 10;
            double x2 = x1 + 25;
            double y2 = y1 + 15;
            Event.fireEvent(canvas, InputOps.mouseEvent(MouseEvent.MOUSE_PRESSED, x1, y1, x1, y1,
                    MouseButton.PRIMARY, 1, InputOps.Modifiers.NONE, true));
            Event.fireEvent(canvas, InputOps.mouseEvent(MouseEvent.DRAG_DETECTED, x1, y1, x1, y1,
                    MouseButton.PRIMARY, 1, InputOps.Modifiers.NONE, true));
            Event.fireEvent(canvas, InputOps.mouseEvent(MouseEvent.MOUSE_RELEASED, x2, y2, x2, y2,
                    MouseButton.PRIMARY, 1, InputOps.Modifiers.NONE, false));
        });
    }

    /** Fire a MenuBar item by menu and item text outside FxPilot's synthetic guard. */
    public static void fireMenuBarItem(String menuText, String itemText) throws Exception {
        TestUi.onFx(() -> {
            javafx.scene.control.MenuBar bar = (javafx.scene.control.MenuBar) Selectors.find("menuBar");
            for (javafx.scene.control.Menu menu : bar.getMenus()) {
                if (menuText.equals(menu.getText())) {
                    for (javafx.scene.control.MenuItem item : menu.getItems()) {
                        if (itemText.equals(item.getText())) {
                            item.fire();
                            return;
                        }
                    }
                }
            }
            throw new IllegalArgumentException("missing menu item " + menuText + " > " + itemText);
        });
    }

    /** Text of a node (label text or input text), read on the FX thread. */
    public static String text(String selector) throws Exception {
        return FxThread.query(() -> {
            Node node = Selectors.find(selector);
            if (node instanceof TextInputControl) {
                return ((TextInputControl) node).getText();
            }
            return node instanceof Labeled ? ((Labeled) node).getText() : null;
        });
    }

    /** Activates a MenuButton entry without mouse coordinates, outside FxPilot's synthetic guard. */
    public static void fireMenuButtonItem(String selector, String itemText) throws Exception {
        TestUi.onFx(() -> {
            Node node = Selectors.find(selector);
            if (!(node instanceof javafx.scene.control.MenuButton)) {
                throw new IllegalArgumentException(selector + " is not a MenuButton");
            }
            for (javafx.scene.control.MenuItem item : ((javafx.scene.control.MenuButton) node).getItems()) {
                if (itemText.equals(item.getText())) {
                    item.fire();
                    return;
                }
            }
            throw new IllegalArgumentException("missing menu item " + itemText);
        });
    }
}
