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
import javafx.scene.control.*;
import javafx.scene.image.ImageView;
import javafx.stage.Window;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Node collectors and text/role/id matching used by {@link Selectors}.
 */
final class SelectorSearch {

    private SelectorSearch() {
    }
    static List<Node> byUid(String uid, List<Node> roots) {
        Node node = NodeRegistry.find(uid);
        if (node.getScene() == null || node.getScene().getWindow() == null || !node.getScene().getWindow().isShowing()) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("uid", uid.trim());
            details.put("hint", "The node is no longer part of a showing window. Fetch the view again.");
            throw new FxPilotException(404, Codes.STALE_UID, "Node uid '" + uid.trim() + "' is no longer shown", details);
        }
        for (Node root : roots) {
            for (Node n = node; n != null; n = n.getParent()) {
                if (n == root) {
                    return new ArrayList<>(List.of(node));
                }
            }
        }
        return new ArrayList<>();
    }

    static void collectByTooltip(Node node, String needle, boolean contains, List<Node> out) {
        String text = tooltipText(node);
        if (text != null && (contains ? text.contains(needle) : text.equals(needle))) {
            out.add(node);
        }
        if (node instanceof Parent) {
            for (Node child : ((Parent) node).getChildrenUnmodifiable()) {
                collectByTooltip(child, needle, contains, out);
            }
        }
    }

    /** The text of the control's tooltip, or null. */
    static String tooltipText(Node node) {
        return node instanceof Control && ((Control) node).getTooltip() != null
                ? ((Control) node).getTooltip().getText() : null;
    }


    static List<Node> similar(String selector) {
        String sel;
        try {
            sel = SelectorParser.normalize(selector);
        } catch (FxPilotException e) {
            return List.of();
        }
        String needle;
        boolean byId;
        if (sel.startsWith("text=") || sel.startsWith("text*=")) {
            needle = sel.substring(sel.indexOf('=') + 1);
            byId = false;
        } else if (sel.startsWith("id=")) {
            needle = SelectorParser.parseIdSelector(sel.substring(3)).id;
            byId = true;
        } else if (sel.matches("#[A-Za-z_][A-Za-z0-9_\\-]*")) {
            needle = sel.substring(1);
            byId = true;
        } else {
            return List.of();
        }
        String lower = needle.trim().toLowerCase(Locale.ROOT);
        if (lower.isEmpty()) {
            return List.of();
        }
        List<Node> out = new ArrayList<>();
        for (Window w : Selectors.windows()) {
            collectSimilar(w.getScene().getRoot(), lower, byId, out);
        }
        return preferVisible(out);
    }

    private static void collectSimilar(Node node, String lower, boolean byId, List<Node> out) {
        if (out.size() >= 20) {
            return;
        }
        String actual = byId ? node.getId() : visibleText(node);
        if (actual != null && !actual.isEmpty()) {
            String a = actual.trim().toLowerCase(Locale.ROOT);
            if (a.equals(lower) || a.contains(lower) || (lower.length() >= 4 && lower.contains(a) && a.length() >= 4)) {
                out.add(node);
            }
        }
        if (node instanceof Parent) {
            for (Node child : ((Parent) node).getChildrenUnmodifiable()) {
                collectSimilar(child, lower, byId, out);
            }
        }
    }

    /** Label or input text as the user sees it; null for PasswordFields and nodes without text. */
    static String visibleText(Node n) {
        if (n instanceof PasswordField) {
            return null;
        }
        if (n instanceof Labeled) {
            return ((Labeled) n).getText();
        }
        return n instanceof TextInputControl ? ((TextInputControl) n).getText() : null;
    }

    static void collectByRole(Node node, String role, List<Node> out) {
        if (matchesRole(node, role)) {
            out.add(node);
        }
        if (node instanceof Parent) {
            for (Node child : ((Parent) node).getChildrenUnmodifiable()) {
                collectByRole(child, role, out);
            }
        }
    }

    /** Whether {@link #matchesRole} knows the role. Creates no node, because the toolkit may not run yet. */
    static boolean isRole(String role) {
        try {
            matchesRole(null, role);
            return true;
        } catch (FxPilotException e) {
            return false;
        }
    }

    static boolean matchesRole(Node node, String role) {
        switch (role.toLowerCase(Locale.ROOT)) {
            case "button": return node instanceof ButtonBase
                    && !(node instanceof CheckBox)
                    && !(node instanceof javafx.scene.control.RadioButton)
                    && !(node instanceof javafx.scene.control.MenuButton);
            case "textbox": case "textfield": return node instanceof TextInputControl;
            case "checkbox": return node instanceof CheckBox;
            case "combobox": case "choicebox": return node instanceof ComboBoxBase || node instanceof ChoiceBox;
            case "list": return node instanceof ListView;
            case "table": return node instanceof TableView || node instanceof TreeTableView;
            case "tree": return node instanceof TreeView;
            case "tab": case "tabpane": return node instanceof TabPane;
            case "menu": case "menubar": return node instanceof MenuBar;
            case "slider": return node instanceof Slider;
            case "spinner": return node instanceof Spinner;
            case "datepicker": return node instanceof DatePicker;
            case "label": return node instanceof Labeled;
            case "image": return node instanceof ImageView;
            default:
                throw new FxPilotException(400, Codes.INVALID_SELECTOR, "Unknown role '" + role
                        + "'. Use button, textbox, checkbox, combobox, list, table, tree, tab, menu, slider, "
                        + "spinner, datepicker, label or image.");
        }
    }

    /**
     * Captions and typed text that match. With {@code shown}, captions are compared as JavaFX draws them, without the
     * mnemonic markup, and typed text is left out because it has none.
     */
    static void collectByText(Node node, String text, boolean contains, boolean shown, List<Node> out) {
        String actual = null;
        if (node instanceof Labeled) {
            actual = shown ? ShownText.of((Labeled) node) : ((Labeled) node).getText();
        } else if (!shown && node instanceof TextInputControl && !(node instanceof PasswordField)) {
            // a password must not be matchable, or text= becomes a guessing oracle
            actual = ((TextInputControl) node).getText();
        }
        if (actual != null && (contains ? actual.contains(text) : actual.equals(text))) {
            out.add(node);
        }
        if (node instanceof Parent) {
            for (Node child : ((Parent) node).getChildrenUnmodifiable()) {
                collectByText(child, text, contains, shown, out);
            }
        }
    }

    static void collectById(Node node, String id, List<Node> out) {
        if (id.equals(node.getId())) {
            out.add(node);
        }
        if (node instanceof Parent) {
            for (Node child : ((Parent) node).getChildrenUnmodifiable()) {
                collectById(child, id, out);
            }
        }
    }

    static void collectByAccessible(Node node, String needle, boolean contains, List<Node> out) {
        String text = accessibleText(node);
        String role = node.getAccessibleRole() == null ? null : node.getAccessibleRole().name();
        if ((text != null && (contains ? text.contains(needle) : text.equals(needle)))
                || (role != null && (contains ? role.contains(needle) : role.equalsIgnoreCase(needle)))) {
            out.add(node);
        }
        if (node instanceof Parent) {
            for (Node child : ((Parent) node).getChildrenUnmodifiable()) {
                collectByAccessible(child, needle, contains, out);
            }
        }
    }

    /** The accessible text, or the accessible help when there is none. */
    static String accessibleText(Node node) {
        String text = node.getAccessibleText();
        return text == null || text.isEmpty() ? node.getAccessibleHelp() : text;
    }

    /**
     * The nodes a {@code label=} selector names through {@link Label#getLabelFor()}: by the exact text, else by the
     * caption without mnemonic and colon.
     */
    static List<Node> linkedByLabel(List<Node> roots, String needle, boolean contains) {
        List<Node> out = new ArrayList<>();
        for (Node root : roots) {
            collectLabelled(root, label -> label.getText() != null && matches(label.getText(), needle, contains), out);
        }
        if (out.isEmpty()) {
            for (Node root : roots) {
                collectLabelled(root, captioned(needle, contains), out);
            }
        }
        return out;
    }

    /** The fields that stand next to a matching label without a link; see {@link LabelFields}. */
    static List<Node> inferredByLabel(List<Node> roots, String needle, boolean contains) {
        List<Node> out = new ArrayList<>();
        if (!needle.isBlank()) {
            for (Node root : roots) {
                LabelFields.collect(root, captioned(needle, contains), out);
            }
        }
        return out;
    }

    private static Predicate<Label> captioned(String needle, boolean contains) {
        return label -> LabelFields.captions(label).anyMatch(caption -> matches(caption, needle, contains));
    }

    private static boolean matches(String actual, String needle, boolean contains) {
        return contains ? actual.contains(needle) : actual.equals(needle);
    }

    /** The nodes that the matching labels name through {@link Label#getLabelFor()}. */
    static void collectLabelled(Node node, Predicate<Label> matching, List<Node> out) {
        if (node instanceof Label && ((Label) node).getLabelFor() != null && matching.test((Label) node)) {
            out.add(((Label) node).getLabelFor());
        }
        if (node instanceof Parent) {
            for (Node child : ((Parent) node).getChildrenUnmodifiable()) {
                collectLabelled(child, matching, out);
            }
        }
    }

    static List<Node> preferVisible(List<Node> nodes) {
        if (nodes.size() < 2) {
            return nodes;
        }
        List<Node> visible = new ArrayList<>(nodes.size());
        List<Node> hidden = new ArrayList<>();
        for (Node node : nodes) {
            (Selectors.isBranchVisible(node) ? visible : hidden).add(node);
        }
        visible.addAll(hidden);
        return visible;
    }
}
