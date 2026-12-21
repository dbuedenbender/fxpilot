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
import javafx.scene.control.Control;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumnBase;
import javafx.scene.control.TableView;
import javafx.scene.control.TreeTableView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Window;

import java.util.List;

/** Classifies key events and finds menu accelerators for a recorded interaction. */
final class RecorderKeys {

    private RecorderKeys() {
    }

    static boolean isPlainCharacterKey(KeyCode code, KeyEvent event) {
        if (code == KeyCode.SPACE) {
            return true;
        }
        if (code.isLetterKey() || code.isDigitKey() || code.isKeypadKey()) {
            return true;
        }
        if (isSpecialKey(code)) {
            return false;
        }
        String text = event.getText();
        return text != null && text.length() == 1 && !Character.isISOControl(text.charAt(0));
    }

    static boolean isSpecialKey(KeyCode code) {
        if (code.isFunctionKey() || code.isNavigationKey() || code.isMediaKey()) {
            return true;
        }
        switch (code) {
            case ENTER:
            case ESCAPE:
            case TAB:
            case BACK_SPACE:
            case DELETE:
            case INSERT:
            case UP:
            case DOWN:
            case LEFT:
            case RIGHT:
            case HOME:
            case END:
            case PAGE_UP:
            case PAGE_DOWN:
            case CONTEXT_MENU:
            case PRINTSCREEN:
            case PAUSE:
            case HELP:
                return true;
            default:
                return false;
        }
    }

    static boolean matchesMenuAccelerator(KeyEvent event) {
        for (Window window : Selectors.windows()) {
            if (window.getScene() != null && window.getScene().getRoot() != null
                    && hasMatchingAccelerator(window.getScene().getRoot(), event)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasMatchingAccelerator(Node node, KeyEvent event) {
        if (node instanceof MenuBar) {
            for (Menu menu : ((MenuBar) node).getMenus()) {
                if (itemsMatchAccelerator(menu.getItems(), event)) {
                    return true;
                }
            }
        }
        if (node instanceof MenuButton && itemsMatchAccelerator(((MenuButton) node).getItems(), event)) {
            return true;
        }
        if (node instanceof Control && ((Control) node).getContextMenu() != null
                && itemsMatchAccelerator(((Control) node).getContextMenu().getItems(), event)) {
            return true;
        }
        if (node instanceof TabPane) {
            for (Tab tab : ((TabPane) node).getTabs()) {
                if (tab.getContextMenu() != null && itemsMatchAccelerator(tab.getContextMenu().getItems(), event)) {
                    return true;
                }
            }
        }
        if (node instanceof TableView && columnsMatchAccelerator(((TableView<?>) node).getColumns(), event)) {
            return true;
        }
        if (node instanceof TreeTableView
                && columnsMatchAccelerator(((TreeTableView<?>) node).getColumns(), event)) {
            return true;
        }
        for (Node child : Selectors.children(node, false)) {
            if (hasMatchingAccelerator(child, event)) {
                return true;
            }
        }
        return false;
    }

    private static boolean columnsMatchAccelerator(List<? extends TableColumnBase<?, ?>> columns, KeyEvent event) {
        for (TableColumnBase<?, ?> column : columns) {
            if (column.getContextMenu() != null && itemsMatchAccelerator(column.getContextMenu().getItems(), event)) {
                return true;
            }
            if (columnsMatchAccelerator(column.getColumns(), event)) {
                return true;
            }
        }
        return false;
    }

    private static boolean itemsMatchAccelerator(List<MenuItem> items, KeyEvent event) {
        for (MenuItem item : items) {
            if (item.getAccelerator() != null && !item.isDisable() && item.getAccelerator().match(event)) {
                return true;
            }
            if (item instanceof Menu && itemsMatchAccelerator(((Menu) item).getItems(), event)) {
                return true;
            }
        }
        return false;
    }
}
