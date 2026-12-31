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
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.RadioMenuItem;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Firing MenuBar entries through the model instead of the scene graph.
 */
final class MenuActions {

    private MenuActions() {
    }
    /**
     * Opens a menu of a MenuBar and fires the matching item. Menu items are no nodes until their
     * popup is showing, so this works on the model instead of on the scene graph.
     */
    static Map<String, Object> clickMenu(String selector, String within, String nth, String menuText, String itemText) {
        if (menuText == null || menuText.isBlank()) {
            throw new FxPilotException(400, Codes.BAD_REQUEST, "menu is required (text of the top-level menu)");
        }
        ActionTarget resolved = selector == null || selector.isBlank() ? null
                : ActionTarget.of(selector, within, nth, false, false);
        Node target = resolved == null ? Selectors.findFirst(MenuBar.class) : resolved.node;
        DenyList.checkDenied(selector == null ? "MenuBar" : selector, target);
        if (!(target instanceof MenuBar)) {
            throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(target) + " is not a MenuBar");
        }
        MenuBar bar = (MenuBar) target;
        Menu menu = null;
        for (Menu m : bar.getMenus()) {
            if (menuText.equals(m.getText())) {
                menu = m;
                break;
            }
        }
        if (menu == null) {
            throw new FxPilotException(404, Codes.MENU_NOT_FOUND, "Menu '" + menuText + "' not found. Available: " + menuTexts(bar));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("menu", menu.getText());
        if (resolved != null) {
            resolved.report(result);
        }
        if (itemText == null || itemText.isBlank()) {
            DenyList.checkMenuItem(menu);
            menu.show();
            result.put("status", "done");
            result.put("hint", "Menu popup opened, no item fired. Pass item=<text> to fire an item.");
            return result;
        }
        MenuItem item = null;
        for (MenuItem i : menu.getItems()) {
            if (itemText.equals(i.getText())) {
                item = i;
                break;
            }
        }
        if (item == null) {
            throw new FxPilotException(404, Codes.ITEM_NOT_FOUND, "Item '" + itemText + "' not found in menu '" + menuText
                    + "'. Available: " + menuItemTexts(menu));
        }
        if (item.isDisable()) {
            throw new FxPilotException(409, Codes.NODE_DISABLED, "Menu item '" + itemText + "' is disabled");
        }
        DenyList.checkMenuItem(item);
        Policy.checkMenuItem(item);
        if (item instanceof Menu) {
            ((Menu) item).show();
        } else {
            fireItem(item);
        }
        result.put("status", "done");
        result.put("item", item.getText());
        return result;
    }

    /**
     * Fires an item as a click in the open menu does. The menu's skin, not {@link MenuItem#fire()}, changes the
     * selected state of check and radio items, and it does so before the action handler runs.
     */
    static void fireItem(MenuItem item) {
        if (item instanceof CheckMenuItem) {
            CheckMenuItem check = (CheckMenuItem) item;
            if (!check.selectedProperty().isBound()) {
                check.setSelected(!check.isSelected());
            }
        } else if (item instanceof RadioMenuItem) {
            RadioMenuItem radio = (RadioMenuItem) item;
            if (!radio.selectedProperty().isBound()) {
                radio.setSelected(radio.getToggleGroup() != null || !radio.isSelected());
            }
        }
        item.fire();
    }

    private static List<String> menuTexts(MenuBar bar) {
        List<String> texts = new ArrayList<>();
        for (Menu m : bar.getMenus()) {
            texts.add(m.getText());
        }
        return texts;
    }

    private static List<String> menuItemTexts(Menu menu) {
        List<String> texts = new ArrayList<>();
        for (MenuItem i : menu.getItems()) {
            texts.add(i.getText());
        }
        return texts;
    }
}
