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

import javafx.scene.control.Labeled;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;

import java.util.List;
import java.util.function.Function;

/**
 * The caption a user sees, as opposed to the text property: with mnemonic parsing, "_Delete all" is drawn as
 * "Delete all". Only captions go through here, never the text somebody typed into a field.
 */
final class ShownText {

    private ShownText() {
    }

    static String of(Labeled labeled) {
        return labeled.isMnemonicParsing() ? withoutMnemonic(labeled.getText()) : labeled.getText();
    }

    static String of(MenuItem item) {
        // The button a MenuBar draws for a top-level menu ignores the menu's own mnemonicParsing
        boolean topLevel = item instanceof Menu && item.getParentMenu() == null && item.getParentPopup() == null;
        return item.isMnemonicParsing() || topLevel ? withoutMnemonic(item.getText()) : item.getText();
    }

    /** The first item with this text; without one, the first whose caption reads like it. Null when there is none. */
    static <T extends MenuItem> T find(List<T> items, String text) {
        return find(items, text, MenuItem::getText, ShownText::of);
    }

    static <T> T find(List<T> items, String text, Function<T, String> raw, Function<T, String> shown) {
        for (Function<T, String> caption : List.of(raw, shown)) {
            for (T item : items) {
                if (text != null && text.equals(caption.apply(item))) {
                    return item;
                }
            }
        }
        return null;
    }

    /**
     * Removes the mnemonic markup the way JavaFX does: "__" is a real underscore, "_x" marks x, "_(x)" is an extended
     * mnemonic that is not drawn, and the text after the first mnemonic stays as it is.
     */
    static String withoutMnemonic(String text) {
        if (text == null || text.indexOf('_') < 0) {
            return text;
        }
        StringBuilder shown = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            char next = i + 1 < text.length() ? text.charAt(i + 1) : ' ';
            if (text.charAt(i) != '_' || Character.isWhitespace(next)) {
                shown.append(text.charAt(i++));
            } else if (next == '_') {
                shown.append('_');
                i += 2;
            } else {
                boolean extended = next == '(' && i + 3 < text.length() && text.charAt(i + 3) == ')'
                        && !Character.isWhitespace(text.charAt(i + 2));
                return shown.append(text, i + (extended ? 4 : 1), text.length()).toString();
            }
        }
        return shown.toString();
    }
}
