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
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;

import java.util.List;

/**
 * Switch for the dangerous operations ({@code fxpilot.dangerous}): JavaScript in a WebView, reflective
 * property setters, file writes, closing windows and tabs, and reading the system clipboard, also by pasting it.
 * Allowed by default in 1.x.
 */
final class Policy {

    private static volatile boolean dangerousAllowed = true;

    private Policy() {
    }

    static void setDangerousAllowed(boolean allowed) {
        dangerousAllowed = allowed;
    }

    static boolean dangerousAllowed() {
        return dangerousAllowed;
    }

    static void requireDangerous(String what) {
        if (!dangerousAllowed) {
            throw new FxPilotException(403, Codes.DANGEROUS_DISABLED, what + " is disabled (fxpilot.dangerous=false)");
        }
    }

    /** Pasting puts the clipboard into a field, where it can be read back. */
    static void checkKey(Node target, KeyCode code, boolean shift, boolean control, boolean meta) {
        if (dangerousAllowed) {
            return;
        }
        if (code == KeyCode.PASTE || code == KeyCode.V && (control || meta) || code == KeyCode.INSERT && shift) {
            requireDangerous("pasting from the system clipboard");
        }
        if (target != null && (code == KeyCode.ENTER || code == KeyCode.SPACE)) {
            for (Node item : SkinNodes.chosenMenuItems(target)) {
                checkClick(item, MouseButton.PRIMARY);
            }
        }
    }

    /** Skin nodes that close a tab or paste: a tab's close button, its header (middle button) and paste items. */
    static void checkClick(Node node, MouseButton button) {
        if (dangerousAllowed) {
            return;
        }
        for (Node n = node; n != null; n = n.getParent()) {
            if (n.getStyleClass().contains("tab-close-button")
                    || button == MouseButton.MIDDLE && SkinNodes.tab(n) != null) {
                requireDangerous("closing a tab");
            }
            if (n.getStyleClass().contains("html-editor-paste")) {
                requireDangerous("pasting from the system clipboard");
            }
            checkMenuItem(SkinNodes.menuItem(n));
        }
    }

    /**
     * Rejects menu items known to paste: the entry in the built-in menu of a text field, and items with a paste
     * shortcut. An application's own paste item without such a shortcut cannot be recognized.
     */
    static void checkMenuItem(MenuItem item) {
        if (dangerousAllowed || item == null) {
            return;
        }
        KeyCombination accelerator = item.getAccelerator();
        if (isBuiltInPaste(item) || accelerator != null && (accelerator.match(key(KeyCode.V, false, true, false))
                || accelerator.match(key(KeyCode.V, false, false, true))
                || accelerator.match(key(KeyCode.INSERT, true, false, false)))) {
            requireDangerous("pasting from the system clipboard");
        }
    }

    /**
     * The built-in items carry only a translated text, so the paste item is found by its place among undo, redo,
     * cut, copy, paste, delete, separator, select all. In the shorter menus (read-only field, touch) that place
     * varies; all of their items except the read-only copy and select all are rejected.
     */
    private static boolean isBuiltInPaste(MenuItem item) {
        ContextMenu popup = item.getParentPopup();
        if (popup == null || !item.getClass().getName().startsWith(
                "com.sun.javafx.scene.control.behavior.TextInputControlBehavior$")) {
            return false;
        }
        List<MenuItem> items = popup.getItems();
        if (items.size() == 8) {
            return items.indexOf(item) == 4;
        }
        return !(items.size() == 3 && items.get(1) instanceof SeparatorMenuItem);
    }

    private static KeyEvent key(KeyCode code, boolean shift, boolean control, boolean meta) {
        return new KeyEvent(KeyEvent.KEY_PRESSED, KeyEvent.CHAR_UNDEFINED, "", code, shift, control, false, meta);
    }
}
