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
import javafx.scene.control.ContextMenu;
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
import javafx.stage.Window;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** Resolves menu bars, context menus and menu item paths for a recorded menu action. */
final class RecorderMenus {

    private RecorderMenus() {
    }

    static final class ContextInfo {
        final Node owner;
        final boolean menuButton;

        ContextInfo(Node owner, boolean menuButton) {
            this.owner = owner;
            this.menuButton = menuButton;
        }
    }

    static MenuItem menuItemFromPopup(Node target) {
        for (Node node = target; node != null; node = node.getParent()) {
            String className = node.getClass().getName();
            if (className.contains("MenuItemContainer") || node.getStyleClass().contains("menu-item")) {
                try {
                    Method method = node.getClass().getMethod("getItem");
                    if (!method.canAccess(node)) {
                        try {
                            method.setAccessible(true);
                        } catch (RuntimeException ignored) {
                            // fall through to the call; classpath JavaFX allows public access
                        }
                    }
                    Object item = method.invoke(node);
                    if (item instanceof MenuItem) {
                        return (MenuItem) item;
                    }
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    return null;
                }
            }
        }
        return null;
    }

    static ContextInfo contextInfoOf(MenuItem item) {
        ContextMenu popup = null;
        for (MenuItem current = item; current != null; current = current.getParentMenu()) {
            ContextMenu found = current.getParentPopup();
            if (found != null) {
                popup = found;
                break;
            }
        }
        for (Window window : Selectors.windows()) {
            if (window.getScene() != null && window.getScene().getRoot() != null) {
                ContextInfo found = findContextMenu(window.getScene().getRoot(), item, popup);
                if (found != null) {
                    return found;
                }
            }
        }
        if (popup == null) {
            return null;
        }
        Node owner = popup.getOwnerNode();
        return new ContextInfo(owner, owner instanceof MenuButton);
    }

    private static ContextInfo findContextMenu(Node node, MenuItem item, ContextMenu known) {
        if (node instanceof Control) {
            ContextMenu menu = ((Control) node).getContextMenu();
            if (menu != null && (menu == known || containsInList(menu.getItems(), item))) {
                return new ContextInfo(node, false);
            }
        }
        if (node instanceof MenuButton && containsInList(((MenuButton) node).getItems(), item)) {
            return new ContextInfo(node, true);
        }
        if (node instanceof TabPane) {
            for (Tab tab : ((TabPane) node).getTabs()) {
                if (tab.getContextMenu() != null && (tab.getContextMenu() == known
                        || containsInList(tab.getContextMenu().getItems(), item))) {
                    return new ContextInfo(node, false);
                }
            }
        }
        if (node instanceof TableView) {
            ContextInfo info = findColumnContextMenu(((TableView<?>) node).getColumns(), item, known, node);
            if (info != null) {
                return info;
            }
        } else if (node instanceof TreeTableView) {
            ContextInfo info = findColumnContextMenu(((TreeTableView<?>) node).getColumns(), item, known, node);
            if (info != null) {
                return info;
            }
        }
        for (Node child : Selectors.children(node, false)) {
            ContextInfo found = findContextMenu(child, item, known);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static ContextInfo findColumnContextMenu(List<? extends TableColumnBase<?, ?>> columns, MenuItem item,
            ContextMenu known, Node owner) {
        for (TableColumnBase<?, ?> column : columns) {
            if (column.getContextMenu() != null && (column.getContextMenu() == known
                    || containsInList(column.getContextMenu().getItems(), item))) {
                return new ContextInfo(owner, false);
            }
            ContextInfo nested = findColumnContextMenu(column.getColumns(), item, known, owner);
            if (nested != null) {
                return nested;
            }
        }
        return null;
    }

    static String menuButtonPath(MenuItem item) {
        List<String> parts = new ArrayList<>();
        for (MenuItem current = item; current != null; current = current.getParentMenu()) {
            if (current.getText() == null || current.getText().isBlank()) {
                return null;
            }
            parts.add(0, current.getText());
        }
        return parts.isEmpty() ? null : String.join(" > ", parts);
    }

    private static boolean containsInList(List<MenuItem> items, MenuItem target) {
        for (MenuItem item : items) {
            if (containsMenuItem(item, target)) {
                return true;
            }
        }
        return false;
    }

    static MenuBar menuBarOf(MenuItem item) {
        List<MenuBar> bars = new ArrayList<>();
        for (Window window : Selectors.windows()) {
            if (window.getScene() != null && window.getScene().getRoot() != null) {
                collectMenuBars(window.getScene().getRoot(), bars);
            }
        }
        for (MenuBar bar : bars) {
            for (Menu menu : bar.getMenus()) {
                if (containsMenuItem(menu, item)) {
                    return bar;
                }
            }
        }
        return null;
    }

    private static void collectMenuBars(Node node, List<MenuBar> out) {
        if (node instanceof MenuBar) {
            out.add((MenuBar) node);
        }
        for (Node child : Selectors.children(node, false)) {
            collectMenuBars(child, out);
        }
    }

    private static boolean containsMenuItem(MenuItem container, MenuItem target) {
        if (container == target) {
            return true;
        }
        if (container instanceof Menu) {
            for (MenuItem child : ((Menu) container).getItems()) {
                if (containsMenuItem(child, target)) {
                    return true;
                }
            }
        }
        return false;
    }

    static String menuPath(MenuItem item) {
        List<String> parts = new ArrayList<>();
        for (MenuItem current = item; current != null; current = current.getParentMenu()) {
            if (current.getText() == null || current.getText().isBlank()) {
                return null;
            }
            parts.add(0, current.getText());
        }
        return parts.size() < 2 ? null : String.join(" > ", parts);
    }
}
