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

import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.RadioMenuItem;
import javafx.scene.control.Tab;
import javafx.stage.Window;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * One checked pattern of {@code fxpilot.deny}. It is read like a selector, but where a selector must name one node, a
 * lock errs on the side of matching: type names include subclasses, and a caption counts with and without its
 * mnemonic markup and surrounding blanks. A form that could never match is an error, not a lock without effect.
 */
final class DenyPattern {

    private enum Kind { ID, STYLE_CLASS, TYPE, ID_OR_TYPE, TEXT, TOOLTIP, ACCESSIBLE, LABEL, ROLE }

    private static final String SUPPORTED = "Use #<fx:id>, <fx:id>, id=<fx:id>, .<styleClass>, <Type>, text=, text*=, "
            + "tooltip=, tooltip*=, accessible=, accessible*=, label=, label*= or role=";

    private final String source;
    private final Kind kind;
    private final String value;
    private final boolean contains;

    private DenyPattern(String source, Kind kind, String value, boolean contains) {
        this.source = source;
        this.kind = kind;
        this.value = value;
        this.contains = contains;
    }

    /** Throws an IllegalArgumentException that names the setting and the pattern when it is not supported. */
    static DenyPattern parse(String pattern) {
        String p = pattern.trim();
        if (p.startsWith("#")) {
            return new DenyPattern(p, Kind.ID, simpleName(p, "id=<fx:id> for an fx:id with special characters"), false);
        }
        if (p.startsWith(".")) {
            return new DenyPattern(p, Kind.STYLE_CLASS, simpleName(p, "one style class per pattern"), false);
        }
        int equals = p.indexOf('=');
        if (equals >= 0) {
            return prefixed(p, p.substring(0, equals), p.substring(equals + 1).strip());
        }
        if (SelectorParser.isBareId(p)) {
            // up to 1.3.0 a bare name was always a type, and a class name may start with a lower-case letter
            return new DenyPattern(p, Kind.ID_OR_TYPE, p, false);
        }
        if (p.isEmpty() || !p.codePoints().allMatch(Character::isJavaIdentifierPart)) {
            throw invalid(p, "it is neither a type name nor an fx:id, and combined CSS selectors are not supported");
        }
        return new DenyPattern(p, Kind.TYPE, p, false);
    }

    private static DenyPattern prefixed(String p, String prefix, String value) {
        boolean contains = prefix.endsWith("*");
        Kind kind;
        switch (prefix) {
            case "id": kind = Kind.ID; break;
            case "role": kind = Kind.ROLE; break;
            case "text": case "text*": kind = Kind.TEXT; break;
            case "tooltip": case "tooltip*": kind = Kind.TOOLTIP; break;
            case "accessible": case "accessible*": kind = Kind.ACCESSIBLE; break;
            case "label": case "label*": kind = Kind.LABEL; break;
            case "uid": case "ref": case "path":
                throw invalid(p, prefix + "= names a node by its position or for one run only, so it cannot lock a control");
            default:
                throw invalid(p, "'" + prefix + "=' is unknown");
        }
        if (value.isEmpty()) {
            throw invalid(p, "the text after '=' is missing");
        }
        if (kind == Kind.ID && SelectorParser.parseIdSelector(value).index != null) {
            throw invalid(p, "a lock cannot depend on a match index; leave out @<n>, or use #" + value
                    + " if that is the complete fx:id");
        }
        if (kind == Kind.ROLE && !SelectorSearch.isRole(value)) {
            throw invalid(p, "the role is unknown");
        }
        return new DenyPattern(p, kind, value, contains);
    }

    /** The name after # or . in a pattern; anything that CSS reads as a second condition is refused. */
    private static String simpleName(String p, String instead) {
        String name = p.substring(1);
        if (name.isEmpty()) {
            throw invalid(p, "the name is missing");
        }
        if (name.codePoints().anyMatch(c -> Character.isWhitespace(c) || ".#>:[]()*=\"'".indexOf(c) >= 0)) {
            throw invalid(p, "combined CSS selectors are not supported; use " + instead);
        }
        return name;
    }

    private static IllegalArgumentException invalid(String pattern, String reason) {
        return new IllegalArgumentException("fxpilot.deny (FXPILOT_DENY): pattern '" + pattern
                + "' cannot be used as a lock: " + reason + ". " + SUPPORTED);
    }

    /** Matches the node itself, not its parents, and for {@code label=} nothing: see {@link #labelled}. */
    boolean matches(Node node) {
        switch (kind) {
            case ID: return value.equals(node.getId());
            case STYLE_CLASS: return node.getStyleClass().contains(value);
            case TYPE: return isType(node.getClass());
            case ID_OR_TYPE: return value.equals(node.getId()) || isType(node.getClass());
            case TEXT: return node instanceof Labeled
                    && (matchesText(((Labeled) node).getText()) || matchesText(ShownText.of((Labeled) node)));
            case TOOLTIP: return matchesText(SelectorSearch.tooltipText(node));
            case ACCESSIBLE: return matchesText(SelectorSearch.accessibleText(node)) || matchesRole(node.getAccessibleRole());
            case ROLE: return SelectorSearch.matchesRole(node, value);
            default: return false;
        }
    }

    /**
     * The nodes a {@code label=} pattern locks, empty for every other pattern. The labels are searched in all showing
     * windows and in the subtree around the node, which has a root of its own inside a SubScene.
     */
    Set<Node> labelled(Node node) {
        if (kind != Kind.LABEL) {
            return Set.of();
        }
        Node top = node;
        while (top.getParent() != null) {
            top = top.getParent();
        }
        Set<Node> roots = Collections.newSetFromMap(new IdentityHashMap<>());
        roots.add(top);
        for (Window w : Selectors.windows()) {
            roots.add(w.getScene().getRoot());
        }
        List<Node> targets = new ArrayList<>();
        for (Node root : roots) {
            // linked and inferred fields: a lock covers every field the label can mean, also with strict selectors
            SelectorSearch.collectLabelled(root, this::isCaptionOf, targets);
            LabelFields.collect(root, this::isCaptionOf, targets);
        }
        Set<Node> labelled = Collections.newSetFromMap(new IdentityHashMap<>());
        labelled.addAll(targets);
        return labelled;
    }

    /** Menu items are no nodes: they have no tooltip, no label and none of the roles that {@code role=} knows. */
    boolean matches(MenuItem item) {
        switch (kind) {
            case ID: return value.equals(item.getId());
            case STYLE_CLASS: return item.getStyleClass().contains(value);
            case TYPE: return isType(item.getClass());
            case ID_OR_TYPE: return value.equals(item.getId()) || isType(item.getClass());
            case TEXT: return matchesText(item.getText()) || matchesText(ShownText.of(item));
            case ACCESSIBLE: return matchesRole(item instanceof Menu ? AccessibleRole.MENU
                    : item instanceof CheckMenuItem ? AccessibleRole.CHECK_MENU_ITEM
                    : item instanceof RadioMenuItem ? AccessibleRole.RADIO_MENU_ITEM : AccessibleRole.MENU_ITEM);
            default: return false;
        }
    }

    /** Tabs are no nodes: they have no label, and {@code role=tab} stands for the TabPane. */
    boolean matches(Tab tab) {
        switch (kind) {
            case ID: return value.equals(tab.getId());
            case STYLE_CLASS: return tab.getStyleClass().contains(value);
            case TYPE: return isType(tab.getClass());
            case ID_OR_TYPE: return value.equals(tab.getId()) || isType(tab.getClass());
            // the header draws the text as it is, the menu of hidden tabs draws it without the mnemonic
            case TEXT: return matchesText(tab.getText()) || matchesText(ShownText.withoutMnemonic(tab.getText()));
            case TOOLTIP: return tab.getTooltip() != null && matchesText(tab.getTooltip().getText());
            case ACCESSIBLE: return matchesRole(AccessibleRole.TAB_ITEM);
            default: return false;
        }
    }

    private boolean isCaptionOf(Label label) {
        return LabelFields.captions(label).anyMatch(this::matchesText);
    }

    private boolean matchesText(String actual) {
        return actual != null && (contains ? actual.contains(value) : actual.strip().equals(value));
    }

    private boolean matchesRole(AccessibleRole role) {
        String wanted = value.toUpperCase(Locale.ROOT);
        return role != null && (contains ? role.name().contains(wanted) : role.name().equals(wanted));
    }

    private boolean isType(Class<?> type) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            // the binary name covers Outer$Inner
            if (value.equals(c.getSimpleName()) || value.equals(c.getName().substring(c.getName().lastIndexOf('.') + 1))) {
                return true;
            }
        }
        return false;
    }

    /** The pattern as it was configured. */
    @Override
    public String toString() {
        return source;
    }
}
