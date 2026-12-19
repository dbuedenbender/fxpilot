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
import javafx.scene.control.Control;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TitledPane;
import javafx.scene.control.ToolBar;

import java.util.ArrayList;
import java.util.List;

/**
 * Positional {@code ref=} paths ({@code VBox[0]/Button[2]}), type names and anonymous-subclass lookup.
 */
final class SelectorPaths {

    private SelectorPaths() {
    }
    static String nodePath(Node node) {
        if (node == null) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        for (Node n = node; n != null; n = n.getParent()) {
            Parent parent = n.getParent();
            List<Node> siblings = parent == null ? List.of(n) : Selectors.children(parent, false);
            int index = siblings.indexOf(n);
            if (index < 0 && parent != null) {
                siblings = parent.getChildrenUnmodifiable();
                index = siblings.indexOf(n);
            }
            if (index < 0) {
                index = 0;
            }
            parts.add(0, typeName(n) + "[" + index + "]");
        }
        return String.join("/", parts);
    }

    static Node findByPath(Node root, String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        String[] parts = path.split("/");
        Node current = root;
        int first = parts.length > 0 && pathType(parts[0]).equals(typeName(root)) ? 1 : 0;
        for (int i = first; i < parts.length; i++) {
            String type = pathType(parts[i]);
            int index = pathIndex(parts[i]);
            List<Node> logical = Selectors.children(current, false);
            List<Node> raw = current instanceof Parent ? ((Parent) current).getChildrenUnmodifiable() : List.of();
            // nodePath uses the logical index when the child is logical content of a control and the raw
            // scene-graph index otherwise (e.g. the skin node between a TabPane and its content), so try both
            Node next = at(logical, index, type);
            if (next == null) {
                next = at(raw, index, type);
            }
            if (next == null) {
                return null;
            }
            current = next;
        }
        return current;
    }

    private static Node at(List<Node> kids, int index, String type) {
        if (index < 0 || index >= kids.size()) {
            return null;
        }
        Node n = kids.get(index);
        return type.isEmpty() || type.equals(typeName(n)) ? n : null;
    }

    private static String pathType(String part) {
        int bracket = part.lastIndexOf('[');
        return bracket < 0 ? part : part.substring(0, bracket);
    }

    private static int pathIndex(String part) {
        int bracket = part.lastIndexOf('[');
        int end = part.endsWith("]") ? part.length() - 1 : part.length();
        if (bracket < 0 || bracket + 1 >= end) {
            return 0;
        }
        try {
            return Integer.parseInt(part.substring(bracket + 1, end));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** True when the subtree holds a node of an anonymous class whose named superclass is {@code type}. */
    static boolean hasAnonymous(Node node, String type) {
        if (node.getClass().isAnonymousClass() && typeName(node).equals(type)) {
            return true;
        }
        if (node instanceof Parent) {
            for (Node child : ((Parent) node).getChildrenUnmodifiable()) {
                if (hasAnonymous(child, type)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Nodes whose CSS type is {@code type}, or anonymous subclasses of it, in document order. */
    static void collectByType(Node node, String type, List<Node> out) {
        if (type.equals(node.getTypeSelector())
                || node.getClass().isAnonymousClass() && typeName(node).equals(type)) {
            out.add(node);
        }
        if (node instanceof Parent) {
            for (Node child : ((Parent) node).getChildrenUnmodifiable()) {
                collectByType(child, type, out);
            }
        }
    }

    static String typeName(Node node) {
        Class<?> type = node.getClass();
        while (type.getSimpleName().isEmpty() && type.getSuperclass() != null) {
            type = type.getSuperclass();
        }
        return type.getSimpleName();
    }

}
