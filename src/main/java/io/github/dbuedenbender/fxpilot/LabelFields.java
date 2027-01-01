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

import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.ComboBoxBase;
import javafx.scene.control.Control;
import javafx.scene.control.Label;
import javafx.scene.control.Separator;
import javafx.scene.control.Slider;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextInputControl;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Pane;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * The input field of a {@link Label} that has no {@link Label#getLabelFor()}, inferred from the layout: the field right
 * after it in the same container, else the one right below it. When that is not clear, there is no field.
 */
final class LabelFields {

    /** Largest gap between a label and a field beside it, in pixels. In a GridPane the next cell counts instead. */
    private static final double MAX_BESIDE = 80;
    private static final double MAX_BELOW = 24;
    /** Neighbours may overlap by this much, for example through rounding or negative margins. */
    private static final double TOLERANCE = 2;

    private LabelFields() {
    }

    private static final class Place {
        final Node field;
        final boolean beside;

        Place(Node field, boolean beside) {
            this.field = field;
            this.beside = beside;
        }
    }

    /** The texts a label can be named by: as written, as shown, and as shown without the colon at the end. */
    static Stream<String> captions(Label label) {
        String text = label.getText();
        if (text == null) {
            return Stream.empty();
        }
        String shown = ShownText.of(label);
        String bare = shown.strip();
        while (bare.endsWith(":") || bare.endsWith("\uFF1A")) {
            bare = bare.substring(0, bare.length() - 1).strip();
        }
        return Stream.of(text, shown, bare);
    }

    /** Adds the inferred field of every matching label in the subtree. */
    static void collect(Node node, Predicate<Label> matching, List<Node> out) {
        if (node instanceof Label && matching.test((Label) node)) {
            Node field = fieldOf((Label) node);
            if (field != null) {
                out.add(field);
            }
        }
        if (node instanceof Parent) {
            for (Node child : ((Parent) node).getChildrenUnmodifiable()) {
                collect(child, matching, out);
            }
        }
    }

    static Node fieldOf(Label label) {
        Place place = claim(label);
        if (place == null) {
            return null;
        }
        for (Node sibling : label.getParent().getChildrenUnmodifiable()) {
            if (sibling instanceof Label && sibling != label) {
                Place other = claim((Label) sibling);
                if (other != null && other.field == place.field && (other.beside || !place.beside)) {
                    return null;
                }
            }
        }
        Node root = label;
        while (root.getParent() != null) {
            root = root.getParent();
        }
        List<Node> linked = new ArrayList<>();
        SelectorSearch.collectLabelled(root, any -> true, linked);
        return linked.contains(place.field) ? null : place.field;
    }

    /** The field this label would name if it were the only label. */
    private static Place claim(Label label) {
        if (label.getParent() == null || label.getLabelFor() != null || !label.isVisible()
                || label.getText() == null || label.getText().isBlank()) {
            return null;
        }
        boolean grid = label.getParent() instanceof GridPane;
        Node beside = grid ? inCell(label, true) : nearest(label, true);
        if (isInput(beside)) {
            return new Place(beside, true);
        }
        Node below = grid ? inCell(label, false) : nearest(label, false);
        return isInput(below) ? new Place(below, false) : null;
    }

    private static boolean isInput(Node node) {
        return node instanceof TextInputControl || node instanceof ComboBoxBase || node instanceof ChoiceBox
                || node instanceof Spinner || node instanceof Slider;
    }

    /** What can stand between a label and its field, or be that field. Spacers and lines do not count. */
    private static List<Node> neighbours(Label label) {
        List<Node> result = new ArrayList<>();
        for (Node n : label.getParent().getChildrenUnmodifiable()) {
            if (n != label && n.isVisible() && (n instanceof Control && !(n instanceof Separator)
                    || n instanceof Pane && !((Pane) n).getChildren().isEmpty())) {
                result.add(n);
            }
        }
        return result;
    }

    /** The only node in the next cell of the row or the column; null when the cell is empty or shared. */
    private static Node inCell(Label label, boolean beside) {
        long column = start(GridPane.getColumnIndex(label));
        long row = start(GridPane.getRowIndex(label));
        if (beside) {
            column += span(GridPane.getColumnSpan(label));
        } else {
            row += span(GridPane.getRowSpan(label));
        }
        Node hit = null;
        for (Node n : neighbours(label)) {
            long firstRow = start(GridPane.getRowIndex(n));
            if (start(GridPane.getColumnIndex(n)) == column
                    && firstRow <= row && row < firstRow + span(GridPane.getRowSpan(n))) {
                if (hit != null) {
                    return null;
                }
                hit = n;
            }
        }
        return hit;
    }

    private static long start(Integer index) {
        return index == null ? 0 : index;
    }

    private static long span(Integer span) {
        return span == null ? 1 : span;
    }

    /**
     * The nearest neighbour after or below the label, or null when it is too far away or not alone there. The
     * coordinates are those of the container, which JavaFX mirrors as a whole for right-to-left layouts, so "after"
     * is always the larger x.
     */
    private static Node nearest(Label label, boolean beside) {
        Bounds from = place(label);
        if (from.getWidth() <= 0 || from.getHeight() <= 0) {
            return null; // no layout yet
        }
        Node nearest = null;
        Bounds nearestPlace = null;
        List<Node> inDirection = new ArrayList<>();
        for (Node n : neighbours(label)) {
            Bounds b = place(n);
            boolean candidate = beside
                    ? b.getMinX() >= from.getMaxX() - TOLERANCE && sameLine(from, b)
                    : b.getMinY() >= from.getMaxY() - TOLERANCE && b.getMinX() < from.getMaxX() && b.getMaxX() > from.getMinX();
            if (candidate) {
                inDirection.add(n);
                if (nearest == null || start(b, beside) < start(nearestPlace, beside)) {
                    nearest = n;
                    nearestPlace = b;
                }
            }
        }
        if (nearest == null || start(nearestPlace, beside) - (beside ? from.getMaxX() : from.getMaxY())
                > (beside ? MAX_BESIDE : MAX_BELOW)) {
            return null;
        }
        double end = (beside ? nearestPlace.getMaxX() : nearestPlace.getMaxY()) - TOLERANCE;
        for (Node n : inDirection) {
            if (n != nearest && start(place(n), beside) < end) {
                return null;
            }
        }
        return nearest;
    }

    private static double start(Bounds b, boolean beside) {
        return beside ? b.getMinX() : b.getMinY();
    }

    private static boolean sameLine(Bounds a, Bounds b) {
        double overlap = Math.min(a.getMaxY(), b.getMaxY()) - Math.max(a.getMinY(), b.getMinY());
        return overlap >= Math.min(a.getHeight(), b.getHeight()) / 2;
    }

    /** Without effects such as a focus glow, which boundsInParent would include. */
    private static Bounds place(Node node) {
        return node.localToParent(node.getLayoutBounds());
    }
}
