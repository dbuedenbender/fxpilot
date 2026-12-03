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
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Labeled;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextInputControl;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Summaries of open modal windows, for the {@code pending} answer of an action that opened one and for
 * {@code settleMs}: title, the text the dialog shows, its buttons and the button ENTER presses.
 * Runs on the FX thread.
 */
final class Dialogs {

    /** Upper bound for the message of one dialog; long stack traces in an error dialog stay readable. */
    static final int MAX_MESSAGE = 600;

    private Dialogs() {
    }

    /** Showing windows that block input to other windows (Stage modality other than NONE). */
    static Set<Window> modalWindows() {
        Set<Window> out = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Window w : Selectors.windows()) {
            if (isModal(w)) {
                out.add(w);
            }
        }
        return out;
    }

    static boolean isModal(Window w) {
        return w instanceof Stage && ((Stage) w).getModality() != Modality.NONE;
    }

    /** Modal windows except those in {@code exclude}, each with index, title, message, buttons and defaultButton. */
    static List<Map<String, Object>> modalDialogs(Set<Window> exclude) {
        List<Map<String, Object>> out = new ArrayList<>();
        List<Window> windows = Selectors.windows();
        for (int i = 0; i < windows.size(); i++) {
            Window w = windows.get(i);
            if (!isModal(w) || exclude.contains(w)) {
                continue;
            }
            out.add(describe(i, w));
        }
        return out;
    }

    static Map<String, Object> describe(int index, Window w) {
        List<String> texts = new ArrayList<>();
        List<String> buttons = new ArrayList<>();
        Node root = w.getScene().getRoot();
        // a Dialog/Alert window wraps its DialogPane in a private root pane
        Node paneNode = root instanceof DialogPane ? root : root.lookup(".dialog-pane");
        DialogPane pane = paneNode instanceof DialogPane ? (DialogPane) paneNode : null;
        if (pane != null) {
            addText(texts, pane.getHeaderText());
            addText(texts, pane.getContentText());
        }
        collect(root, texts, buttons, pane != null, 0);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("window", index);
        m.put("title", w instanceof Stage ? ((Stage) w).getTitle() : null);
        String message = String.join("\n", texts);
        m.put("message", message.length() > MAX_MESSAGE ? message.substring(0, MAX_MESSAGE) + " ..." : message);
        m.put("buttons", buttons);
        String defaultButton = defaultButtonText(root);
        if (defaultButton != null) {
            m.put("defaultButton", defaultButton);
        }
        return m;
    }

    /** Text of the default button (the one ENTER and {@code accept} press); null when the window has none. */
    static String defaultButtonText(Node root) {
        Button hit = findDefault(root, 0);
        if (hit == null) {
            return null;
        }
        String text = hit.getText();
        if ((text == null || text.isBlank()) && hit.getTooltip() != null) {
            text = hit.getTooltip().getText();
        }
        return text == null ? "" : text.trim();
    }

    private static Button findDefault(Node node, int depth) {
        if (depth > 40 || !node.isVisible()) {
            return null;
        }
        if (node instanceof Button && ((Button) node).isDefaultButton()) {
            return (Button) node;
        }
        if (node instanceof Parent) {
            for (Node child : ((Parent) node).getChildrenUnmodifiable()) {
                Button hit = findDefault(child, depth + 1);
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }

    /**
     * Visible labels and text inputs in scene order, and button texts separately. A DialogPane already reported
     * its header and content text, so its own labels for them are skipped; PasswordFields are never read.
     */
    private static void collect(Node node, List<String> texts, List<String> buttons, boolean dialogPane, int depth) {
        if (depth > 40 || !node.isVisible() || node instanceof PasswordField) {
            return;
        }
        if (node instanceof ButtonBase) {
            String text = ((ButtonBase) node).getText();
            if (text != null && !text.isBlank()) {
                buttons.add(text.trim());
            }
            return;
        }
        if (node instanceof Labeled) {
            String text = ((Labeled) node).getText();
            if (!(dialogPane && isPaneText(node))) {
                addText(texts, text);
            }
        } else if (node instanceof TextInputControl) {
            addText(texts, ((TextInputControl) node).getText());
            return;
        }
        if (node instanceof Parent) {
            for (Node child : ((Parent) node).getChildrenUnmodifiable()) {
                collect(child, texts, buttons, dialogPane, depth + 1);
            }
        }
    }

    /** The labels a DialogPane creates for its header and content text carry these style classes. */
    private static boolean isPaneText(Node node) {
        return node.getStyleClass().contains("content") || node.getParent() != null
                && node.getParent().getStyleClass().contains("header-panel");
    }

    private static void addText(List<String> texts, String text) {
        if (text != null && !text.isBlank() && !texts.contains(text.trim())) {
            texts.add(text.trim());
        }
    }
}
