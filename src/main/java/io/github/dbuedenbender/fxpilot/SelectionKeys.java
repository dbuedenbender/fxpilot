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
import javafx.event.EventHandler;
import javafx.geometry.NodeOrientation;
import javafx.scene.Node;
import javafx.scene.control.Accordion;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TitledPane;
import javafx.scene.control.Toggle;
import javafx.scene.control.ToggleButton;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * Keys that select a neighbour of the control they reach: tabs of a TabPane, toggles of a group and panes of an
 * Accordion. The rules follow the key mappings of the JavaFX behaviors (the same in JavaFX 11 to 25).
 */
final class SelectionKeys {

    private SelectionKeys() {
    }

    /**
     * Fires a KEY_PRESSED event, but stops it before a control that would select a denied neighbour with it. The
     * event bubbles up from the target, and any node on the way may consume it (a text field uses the arrow keys
     * itself). So the check runs directly below each such control and only for an event nobody has consumed.
     */
    static void firePressed(Node target, KeyEvent event) {
        if (DenyList.isEmpty() || !isSelectionKey(event)) {
            Event.fireEvent(target, event);
            return;
        }
        checkNeighbour(target, event);
        FxPilotException[] refused = new FxPilotException[1];
        List<Runnable> cleanup = new ArrayList<>();
        for (Node child = target; child.getParent() != null; child = child.getParent()) {
            Node parent = child.getParent();
            if (parent instanceof TabPane || parent instanceof ToggleButton || parent instanceof Accordion) {
                Node below = child;
                EventHandler<KeyEvent> guard = e -> {
                    if (e.isConsumed()) {
                        return;
                    }
                    try {
                        checkNeighbour(parent, e);
                    } catch (FxPilotException denied) {
                        refused[0] = denied;
                        e.consume();
                    }
                };
                below.addEventHandler(KeyEvent.KEY_PRESSED, guard);
                cleanup.add(() -> below.removeEventHandler(KeyEvent.KEY_PRESSED, guard));
            }
        }
        try {
            Event.fireEvent(target, event);
        } finally {
            cleanup.forEach(Runnable::run);
        }
        if (refused[0] != null) {
            throw refused[0];
        }
    }

    private static boolean isSelectionKey(KeyEvent e) {
        switch (e.getCode()) {
            case UP: case DOWN: case LEFT: case RIGHT: case HOME: case END:
                return !e.isControlDown() && !e.isShiftDown() && !e.isAltDown() && !e.isMetaDown();
            case PAGE_UP: case PAGE_DOWN:
                return !e.isShiftDown() && !e.isAltDown() && !e.isMetaDown();
            case TAB:
                return e.isControlDown() && !e.isAltDown() && !e.isMetaDown();
            default:
                return false;
        }
    }

    private static void checkNeighbour(Node node, KeyEvent e) {
        if (node instanceof TabPane) {
            checkTabs((TabPane) node, e);
        } else if (node instanceof ToggleButton) {
            checkToggles((ToggleButton) node, e);
        } else if (node instanceof Accordion) {
            checkPanes((Accordion) node, e);
        }
    }

    private static boolean backwards(Node node, KeyEvent e) {
        boolean rtl = node.getEffectiveNodeOrientation() == NodeOrientation.RIGHT_TO_LEFT;
        KeyCode code = e.getCode();
        return code == KeyCode.UP || code == KeyCode.PAGE_UP || code == (rtl ? KeyCode.RIGHT : KeyCode.LEFT)
                || code == KeyCode.TAB && e.isShiftDown();
    }

    private static void checkTabs(TabPane pane, KeyEvent e) {
        KeyCode code = e.getCode();
        List<Tab> tabs = pane.getTabs();
        int size = tabs.size();
        int selected = pane.getSelectionModel() == null ? -1 : pane.getSelectionModel().getSelectedIndex();
        int from = selected;
        int step = backwards(pane, e) ? -1 : 1;
        if (code == KeyCode.HOME || code == KeyCode.END) {
            if (!pane.isFocused()) {
                return;
            }
            from = code == KeyCode.HOME ? -1 : size;
            step = code == KeyCode.HOME ? 1 : -1;
        } else if (code == KeyCode.PAGE_UP || code == KeyCode.PAGE_DOWN) {
            if (!e.isControlDown()) {
                return;
            }
        }
        for (int i = 1; i <= size; i++) {
            int index = Math.floorMod(from + i * step, size);
            if (!tabs.get(index).isDisable()) {
                if (index != selected) {
                    DenyList.checkTab(tabs.get(index), pane);
                }
                return;
            }
        }
    }

    private static void checkToggles(ToggleButton button, KeyEvent e) {
        KeyCode code = e.getCode();
        if (button.getToggleGroup() == null || !code.isArrowKey()) {
            return;
        }
        List<Toggle> toggles = button.getToggleGroup().getToggles();
        int from = toggles.indexOf(button);
        int step = backwards(button, e) ? -1 : 1;
        for (int i = 1; i < toggles.size(); i++) {
            Toggle next = toggles.get(Math.floorMod(from + i * step, toggles.size()));
            if (!(next instanceof Node)) {
                return;
            }
            if (!((Node) next).isDisabled()) {
                if (!next.isSelected()) {
                    DenyList.checkDenied("next toggle", (Node) next);
                }
                return;
            }
        }
    }

    private static void checkPanes(Accordion accordion, KeyEvent e) {
        KeyCode code = e.getCode();
        List<TitledPane> panes = accordion.getPanes();
        if (code.isArrowKey() || panes.isEmpty()) {
            return; // arrow keys only move the focus
        }
        int focused = -1;
        for (int i = 0; i < panes.size(); i++) {
            if (panes.get(i).isFocused()) {
                focused = i;
            }
        }
        if (focused >= 0) {
            int index = code == KeyCode.HOME ? 0 : code == KeyCode.END ? panes.size() - 1
                    : Math.floorMod(focused + (backwards(accordion, e) ? -1 : 1), panes.size());
            DenyList.checkDenied("accordion pane", panes.get(index));
        } else if (e.isControlDown()) {
            // the accordion continues from the pane that had the focus last, which only its behavior knows
            for (TitledPane pane : panes) {
                DenyList.checkDenied("accordion pane", pane);
            }
        }
    }
}
