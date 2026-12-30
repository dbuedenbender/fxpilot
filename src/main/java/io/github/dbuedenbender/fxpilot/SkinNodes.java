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

import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.ComboBoxBase;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Control;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.PopupControl;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.stage.PopupWindow;
import javafx.stage.Window;

import java.util.ArrayList;
import java.util.List;

/**
 * Maps the nodes a skin creates back to the model objects they stand for. Menu items and tabs are no nodes, so a
 * click on their skin node would otherwise look like a click on an anonymous container.
 */
final class SkinNodes {

    private SkinNodes() {
    }

    /** The parent, or for the root of a popup the node that owns the popup (combo box, menu button, text field). */
    static Node container(Node node) {
        if (node.getParent() != null) {
            return node.getParent();
        }
        Scene scene = node.getScene();
        return scene != null && scene.getRoot() == node && scene.getWindow() instanceof PopupWindow
                ? owner((PopupWindow) scene.getWindow()) : null;
    }

    /**
     * The node a popup belongs to, or null. The context menu of a control and the list of a combo box know only the
     * window they were shown in, so their control is searched there.
     */
    static Node owner(PopupWindow popup) {
        if (popup.getOwnerNode() != null || popup.getOwnerWindow() == null || popup.getOwnerWindow().getScene() == null) {
            return popup.getOwnerNode();
        }
        return declaring(popup.getOwnerWindow().getScene().getRoot(), popup);
    }

    private static Node declaring(Node node, PopupWindow popup) {
        if (popup instanceof ContextMenu
                ? node instanceof Control && ((Control) node).getContextMenu() == popup
                : popup instanceof PopupControl && ((PopupControl) popup).getStyleClass().contains("combo-box-popup")
                        && node instanceof ComboBoxBase && ((ComboBoxBase<?>) node).isShowing()) {
            return node;
        }
        if (node instanceof Parent) {
            for (Node child : ((Parent) node).getChildrenUnmodifiable()) {
                Node hit = declaring(child, popup);
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }

    /** The menu item shown by exactly this node, or null. A menu bar's button stands for its top-level menu. */
    static MenuItem menuItem(Node node) {
        Scene scene = node.getScene();
        if (scene != null && scene.getWindow() instanceof ContextMenu) {
            for (MenuItem item : ((ContextMenu) scene.getWindow()).getItems()) {
                if (item.getStyleableNode() == node) {
                    return item;
                }
            }
        }
        if (node instanceof MenuButton && !((MenuButton) node).getItems().isEmpty()) {
            return ((MenuButton) node).getItems().get(0).getParentMenu();
        }
        return null;
    }

    /** The tab whose header is exactly this node, or null; TabPaneSkin stores the tab in the header's properties. */
    static Tab tab(Node node) {
        Object tab = node.hasProperties() ? node.getProperties().get(Tab.class) : null;
        return tab instanceof Tab ? (Tab) tab : null;
    }

    /**
     * The tabs an item of a TabPane's overflow menu may select. The item copies only the tab's text, so it is
     * matched by position, or by text when the menu does not list every tab.
     */
    static List<Tab> overflowTabs(MenuItem item) {
        ContextMenu popup = item.getParentPopup();
        boolean overflowMenu = false;
        for (Node n = popup == null ? null : popup.getOwnerNode(); n != null; n = n.getParent()) {
            overflowMenu = overflowMenu || n.getStyleClass().contains("control-buttons-tab");
            if (n instanceof TabPane) {
                if (!overflowMenu) {
                    return List.of();
                }
                ObservableList<Tab> tabs = ((TabPane) n).getTabs();
                int index = popup.getItems().indexOf(item);
                if (popup.getItems().size() == tabs.size()) {
                    return List.of(tabs.get(index));
                }
                List<Tab> sameText = new ArrayList<>();
                for (Tab tab : tabs) {
                    if (item.getText() == null || item.getText().equals(tab.getText())) {
                        sameText.add(tab);
                    }
                }
                return sameText;
            }
        }
        return List.of();
    }

    /**
     * The nodes of items that ENTER or SPACE sent to {@code target} can choose: a key sent to a window also reaches
     * the menus open above it. Normally the focused item of each menu; every item of a menu whose focus is unknown.
     */
    static List<Node> chosenMenuItems(Node target) {
        List<Node> chosen = new ArrayList<>();
        Window window = target.getScene() == null ? null : target.getScene().getWindow();
        for (Window w : Window.getWindows()) {
            if (!(w instanceof ContextMenu) || !w.isShowing() || w.getScene() == null || !belongsTo(w, window)) {
                continue;
            }
            Node focus = w.getScene().getFocusOwner();
            if (focus == null) {
                continue;
            }
            if (focus.isFocused()) {
                chosen.add(focus);
                continue;
            }
            for (MenuItem item : ((ContextMenu) w).getItems()) {
                if (item.getStyleableNode() != null) {
                    chosen.add(item.getStyleableNode());
                }
            }
        }
        return chosen;
    }

    private static boolean belongsTo(Window popup, Window window) {
        for (Window w = popup; w != null; w = w instanceof PopupWindow ? ((PopupWindow) w).getOwnerWindow() : null) {
            if (w == window) {
                return true;
            }
        }
        return false;
    }
}
