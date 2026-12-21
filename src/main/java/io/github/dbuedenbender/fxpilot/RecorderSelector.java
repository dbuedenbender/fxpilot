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
import javafx.scene.control.ButtonBase;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.ComboBoxBase;
import javafx.scene.control.Control;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuButton;
import javafx.scene.control.RadioButton;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableView;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.Tooltip;
import javafx.scene.control.TreeTableView;
import javafx.scene.control.TreeView;
import javafx.stage.Window;

import java.util.ArrayList;
import java.util.List;

/** Resolves stable selectors for nodes touched during a human-interaction recording. */
final class RecorderSelector {

    private RecorderSelector() {
    }

    static String resolve(Node node) {
        if (node == null || node.getScene() == null) {
            return null;
        }
        String id = node.getId();
        if (id != null && !id.isEmpty()) {
            List<Node> byId = safeFindAll("id=" + id);
            if (byId != null && !byId.isEmpty()) {
                if (byId.size() == 1 && byId.get(0) == node) {
                    if (isSimpleId(id) && resolvesTo(id, node)) {
                        return id;
                    }
                    if (resolvesTo("id=" + id, node)) {
                        return "id=" + id;
                    }
                }
                int index = identityIndex(byId, node);
                if (index >= 0) {
                    String duplicate = "id=" + id + "@" + index;
                    if (resolvesTo(duplicate, node)) {
                        return duplicate;
                    }
                }
            }
        }
        String accessible = node.getAccessibleText();
        if (accessible != null && !accessible.isBlank() && uniqueSelector("accessible=" + accessible, node)) {
            return "accessible=" + accessible;
        }
        for (String label : labelsFor(node)) {
            if (!label.isBlank() && uniqueSelector("label=" + label, node)) {
                return "label=" + label;
            }
        }
        if (node instanceof Labeled) {
            String text = ((Labeled) node).getText();
            if (text != null && !text.isBlank() && uniqueSelector("text=" + text, node)) {
                return "text=" + text;
            }
        }
        if (node instanceof Control) {
            Tooltip tooltip = ((Control) node).getTooltip();
            if (tooltip != null && tooltip.getText() != null && !tooltip.getText().isBlank()
                    && uniqueSelector("tooltip=" + tooltip.getText(), node)) {
                return "tooltip=" + tooltip.getText();
            }
        }
        String role = roleName(node);
        if (role != null && uniqueSelector("role=" + role, node)) {
            return "role=" + role;
        }
        String path = Selectors.nodePath(node);
        if (path != null && !path.isBlank()) {
            String ref = "ref=" + path;
            if (resolvesTo(ref, node)) {
                return ref;
            }
        }
        return null;
    }

    private static boolean isSimpleId(String id) {
        return id.matches("[A-Za-z_][A-Za-z0-9_-]*") && !Character.isUpperCase(id.charAt(0));
    }

    private static List<Node> safeFindAll(String selector) {
        try {
            return Selectors.findAll(selector);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean uniqueSelector(String selector, Node node) {
        List<Node> found = safeFindAll(selector);
        return found != null && found.size() == 1 && found.get(0) == node;
    }

    private static boolean resolvesTo(String selector, Node node) {
        try {
            return Selectors.find(selector) == node;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static int identityIndex(List<Node> nodes, Node target) {
        for (int i = 0; i < nodes.size(); i++) {
            if (nodes.get(i) == target) {
                return i;
            }
        }
        return -1;
    }

    private static List<String> labelsFor(Node target) {
        List<String> texts = new ArrayList<>();
        for (Window window : Selectors.windows()) {
            if (window.getScene() != null && window.getScene().getRoot() != null) {
                collectLabels(window.getScene().getRoot(), target, texts);
            }
        }
        return texts;
    }

    private static void collectLabels(Node node, Node target, List<String> out) {
        if (node instanceof Label) {
            Label label = (Label) node;
            if (label.getLabelFor() == target && label.getText() != null && !label.getText().isBlank()
                    && !out.contains(label.getText())) {
                out.add(label.getText());
            }
        }
        for (Node child : Selectors.children(node, false)) {
            collectLabels(child, target, out);
        }
    }

    private static String roleName(Node node) {
        if (node instanceof CheckBox) {
            return "checkbox";
        }
        if (node instanceof RadioButton) {
            return null;
        }
        if (node instanceof MenuButton) {
            return null;
        }
        if (node instanceof ButtonBase) {
            return "button";
        }
        if (node instanceof TextInputControl) {
            return "textbox";
        }
        if (node instanceof ComboBoxBase || node instanceof ChoiceBox) {
            return "combobox";
        }
        if (node instanceof ListView) {
            return "list";
        }
        if (node instanceof TableView || node instanceof TreeTableView) {
            return "table";
        }
        if (node instanceof TreeView) {
            return "tree";
        }
        if (node instanceof TabPane) {
            return "tab";
        }
        if (node instanceof MenuBar) {
            return "menu";
        }
        if (node instanceof javafx.scene.control.Slider) {
            return "slider";
        }
        if (node instanceof javafx.scene.control.Spinner) {
            return "spinner";
        }
        if (node instanceof javafx.scene.control.DatePicker) {
            return "datepicker";
        }
        if (node instanceof Labeled) {
            return "label";
        }
        if (node instanceof javafx.scene.image.ImageView) {
            return "image";
        }
        return null;
    }
}
