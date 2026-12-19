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
import javafx.stage.Stage;
import javafx.stage.Window;

import java.util.*;

/**
 * Window lookup and selector resolution (fx:id, CSS, {@code text=}, {@code role=}, {@code ref=} ...).
 * Parsing, search collectors and path helpers live in {@link SelectorParser}, {@link SelectorSearch} and
 * {@link SelectorPaths}.
 */
final class Selectors {

    private Selectors() {
    }

    static String normalize(String selector) {
        return SelectorParser.normalize(selector);
    }
    static List<Window> windows() {
        List<Window> result = new ArrayList<>();
        for (Window w : Window.getWindows()) {
            if (w.isShowing() && w.getScene() != null) {
                result.add(w);
            }
        }
        return result;
    }

    static Window window(String index) {
        List<Window> all = windows();
        if (all.isEmpty()) {
            throw new FxPilotException(404, Codes.WINDOW_NOT_FOUND, "No window is showing");
        }
        if (index == null || index.isBlank()) {
            for (Window w : all) {
                if (w.isFocused()) {
                    return w;
                }
            }
            return all.get(0);
        }
        String key = index.trim();
        if (key.regionMatches(true, 0, "title:", 0, 6)) {
            String needle = key.substring(6).trim().toLowerCase(java.util.Locale.ROOT);
            if (needle.isEmpty()) {
                throw new FxPilotException(400, Codes.BAD_REQUEST, "window=title: needs a text");
            }
            List<String> titles = new ArrayList<>();
            for (Window w : all) {
                String title = w instanceof Stage ? ((Stage) w).getTitle() : null;
                if (title != null) {
                    titles.add(title);
                    if (title.toLowerCase(java.util.Locale.ROOT).contains(needle)) {
                        return w;
                    }
                }
            }
            throw new FxPilotException(404, Codes.WINDOW_NOT_FOUND,
                    "No window title contains '" + key.substring(6).trim() + "'. Titles: " + titles);
        }
        int i;
        try {
            i = Integer.parseInt(key);
        } catch (NumberFormatException e) {
            throw new FxPilotException(400, Codes.BAD_REQUEST,
                    "window must be an index or title:<text>, see /windows");
        }
        if (i < 0 || i >= all.size()) {
            throw new FxPilotException(404, Codes.WINDOW_NOT_FOUND, "Window index " + i + " not found, " + all.size() + " window(s) showing");
        }
        return all.get(i);
    }

    /**
     * Resolves a selector across all showing windows. Supports CSS selectors (#id, .styleClass, Type)
     * as understood by {@link Node#lookup(String)}, a bare fx:id, {@code id=<exact fx:id>[@<n>]}
     * (literal id, so ids containing dots work), {@code text=<label>} (exact),
     * {@code text*=<part>} (substring) and {@code role=<name>} (button, textbox, checkbox, ...).
     * {@code text=} and {@code text*=<part>} prefer visible nodes when the same text exists more than once.
     */
    static Node find(String selector) {
        return find(selector, null, null);
    }

    static Node find(String selector, String within, String nth) {
        List<Node> all = findAll(selector, within);
        String index = nth == null || nth.isBlank() ? SelectorParser.inlineIdIndex(selector) : nth;
        return pickMatch(selector, all, index);
    }

    /** Index from the older {@code id=<fx:id>@<n>} selector form, or {@code null}. */
    static String inlineIdIndex(String selector) {
        return SelectorParser.inlineIdIndex(selector);
    }

    /** All nodes matching the selector across showing windows; failures are reported by the caller. */
    static Map<String, Object> matches(String selector, String within, int limit) {
        List<Node> all = findAll(selector, within);
        int max = Math.max(1, Math.min(200, limit));
        List<Map<String, Object>> nodes = new ArrayList<>();
        for (int i = 0; i < all.size() && i < max; i++) {
            nodes.add(NodeInfo.info(all.get(i)));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("count", all.size());
        m.put("truncated", all.size() > nodes.size());
        m.put("matches", nodes);
        return m;
    }

    /**
     * All matches in scene order. For CSS selectors the node that {@link Node#lookup(String)} returns
     * comes first, so {@link #find} picks the same node as before. For {@code text=} and {@code text*=<part>}
     * visible nodes come first; hidden duplicates are only used when nothing is visible. {@code within}
     * limits the search to the subtree of its own first match.
     */
    static List<Node> findAll(String selector, String within) {
        List<Node> roots = new ArrayList<>();
        if (within != null && !within.isBlank()) {
            roots.add(find(within));
        } else {
            for (Window w : windows()) {
                roots.add(w.getScene().getRoot());
            }
        }
        String sel = normalize(selector);
        if (sel.startsWith("uid=")) {
            return SelectorSearch.byUid(sel.substring(4), roots);
        }
        boolean byTooltip = sel.startsWith("tooltip=") || sel.startsWith("tooltip*=");
        if (byTooltip) {
            List<Node> found = new ArrayList<>();
            boolean tooltipContains = sel.startsWith("tooltip*=");
            for (Node root : roots) {
                SelectorSearch.collectByTooltip(root, sel.substring(sel.indexOf('=') + 1), tooltipContains, found);
            }
            return SelectorSearch.preferVisible(found);
        }
        boolean byRole = sel.startsWith("role=");
        boolean byId = sel.startsWith("id=");
        String exactId = byId ? SelectorParser.parseIdSelector(sel.substring(3)).id : null;
        boolean byAccessible = sel.startsWith("accessible=") || sel.startsWith("accessible*=");
        boolean accessibleContains = sel.startsWith("accessible*=");
        boolean byLabel = sel.startsWith("label=") || sel.startsWith("label*=");
        boolean labelContains = sel.startsWith("label*=");
        boolean byRef = sel.startsWith("ref=") || sel.startsWith("path=");
        boolean contains = sel.startsWith("text*=");
        boolean byText = contains || sel.startsWith("text=");
        int valueStart = sel.indexOf('=') + 1;
        List<Node> result = new ArrayList<>();
        Set<Node> seen = Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>());
        for (Node root : roots) {
            List<Node> found = new ArrayList<>();
            if (byRole) {
                SelectorSearch.collectByRole(root, sel.substring(5).trim(), found);
            } else if (byId) {
                SelectorSearch.collectById(root, exactId, found);
            } else if (byAccessible) {
                SelectorSearch.collectByAccessible(root, sel.substring(valueStart), accessibleContains, found);
            } else if (byLabel) {
                SelectorSearch.collectByLabel(root, sel.substring(valueStart), labelContains, found);
            } else if (byRef) {
                Node hit = SelectorPaths.findByPath(root, sel.substring(valueStart));
                if (hit != null) {
                    found.add(hit);
                }
            } else if (byText) {
                SelectorSearch.collectByText(root, contains ? sel.substring(6) : sel.substring(5), contains, found);
            } else {
                if (sel.equals("#") || sel.equals(".") || sel.endsWith("#") || sel.endsWith(".")) {
                    throw new FxPilotException(400, Codes.INVALID_SELECTOR, "Selector '" + selector + "' is incomplete");
                }
                try {
                    if (sel.matches("[A-Z][A-Za-z0-9_]*") && SelectorPaths.hasAnonymous(root, sel)) {
                        // An anonymous subclass ("new WizardPane() {...}") has the CSS type "Outer$1", so
                        // lookupAll misses it; walk the tree and let it count as its named superclass.
                        SelectorPaths.collectByType(root, sel, found);
                    } else {
                        Node first = root.lookup(sel);
                        if (first != null) {
                            found.add(first);
                        }
                        found.addAll(root.lookupAll(sel));
                    }
                } catch (RuntimeException e) {
                    // JavaFX's CSS parser throws on malformed selectors instead of reporting them
                    throw new FxPilotException(400, Codes.INVALID_SELECTOR, "Selector '" + selector + "' is not valid CSS: " + e);
                }
            }
            for (Node n : found) {
                if (seen.add(n)) {
                    result.add(n);
                }
            }
        }
        return byText || byAccessible || byLabel ? SelectorSearch.preferVisible(result) : result;
    }

    static List<Node> findAll(String selector) {
        return findAll(selector, null);
    }

    /**
     * Splits the payload of an {@code id=} selector into the literal fx:id and an optional
     * {@code @<n>} match index. A trailing {@code @} is only an index when digits follow it.
    /**
     * Splits the payload of an {@code id=} selector into the literal fx:id and an optional
     * {@code @<n>} match index. A trailing {@code @} is only an index when digits follow it.
     */
    static IdSpec parseIdSelector(String spec) {
        return SelectorParser.parseIdSelector(spec);
    }

    static final class IdSpec {
        final String id;
        final String index;

        IdSpec(String id, String index) {
            this.id = id;
            this.index = index;
        }
    }
    static Node pickMatch(String selector, List<Node> all, String nth) {
        if (all.isEmpty()) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("selector", selector);
            details.put("matches", 0);
            List<Node> similar = SelectorSearch.similar(selector);
            if (!similar.isEmpty()) {
                details.put("similar", candidates(similar, 5));
            }
            details.put("hint", "Call fx_get_view or fx_find to list the nodes of the window; selectors are case-sensitive.");
            throw new FxPilotException(404, Codes.NODE_NOT_FOUND, "No node matches selector '" + selector + "'"
                    + (similar.isEmpty() ? "" : ". Similar: " + describe(similar, 5)), details);
        }
        int index = 0;
        if (nth != null && !nth.isBlank()) {
            String n = nth.trim();
            if ("last".equalsIgnoreCase(n)) {
                index = all.size() - 1;
            } else {
                try {
                    index = Integer.parseInt(n);
                } catch (NumberFormatException e) {
                    throw new FxPilotException(400, Codes.INVALID_SELECTOR, "nth must be an integer or 'last'");
                }
                if (index < 0) {
                    throw new FxPilotException(400, Codes.INVALID_SELECTOR, "nth must be >= 0");
                }
            }
        }
        if (index >= all.size()) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("selector", selector);
            details.put("nth", nth);
            details.put("matches", all.size());
            details.put("candidates", candidates(all, 5));
            details.put("hint", "Use nth=<index> within 0.." + (all.size() - 1) + " or a more specific selector.");
            throw new FxPilotException(404, Codes.NODE_NOT_FOUND, "nth=" + nth + " but selector '" + selector
                    + "' has only " + all.size() + " match(es): " + describe(all, 5), details);
        }
        return all.get(index);
    }


    static List<Map<String, Object>> candidates(List<Node> nodes, int max) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < nodes.size() && i < max; i++) {
            Node n = nodes.get(i);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", SelectorPaths.typeName(n));
            if (n.getId() != null) {
                m.put("id", n.getId());
            }
            String text = SelectorSearch.visibleText(n);
            if (text != null && !text.isEmpty()) {
                m.put("text", text.length() > 60 ? text.substring(0, 60) + "..." : text);
            }
            m.put("ref", SelectorPaths.nodePath(n));
            m.put("uid", NodeRegistry.uid(n));
            out.add(m);
        }
        return out;
    }

    /**
     * Nodes that a selector without matches probably meant: the same text or fx:id ignoring case, or containing
     * it. Only for the text-like and id selectors, where a typo or a changed label is the usual cause.
    /** Nodes a selector without matches probably meant; see {@link SelectorSearch#similar(String)}. */
    static List<Node> similar(String selector) {
        return SelectorSearch.similar(selector);
    }

    /** Path-based reference from {@link SelectorPaths#nodePath(Node)}. */
    static String nodePath(Node node) {
        return SelectorPaths.nodePath(node);
    }

    /** CSS type name, also for anonymous subclasses from {@link SelectorPaths#typeName(Node)}. */
    static String typeName(Node node) {
        return SelectorPaths.typeName(node);
    }
    static boolean isBranchVisible(Node node) {
        for (Node n = node; n != null; n = n.getParent()) {
            if (!n.isVisible()) {
                return false;
            }
        }
        return true;
    }

    /** Compact description of matches for ambiguity messages: "Button#ok \"OK\", Button#cancel \"Cancel\"". */
    static String describe(List<Node> nodes, int max) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < nodes.size() && i < max; i++) {
            Node n = nodes.get(i);
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(SelectorPaths.typeName(n));
            if (n.getId() != null) {
                sb.append('#').append(n.getId());
            }
            String text = n instanceof PasswordField ? null
                    : n instanceof Labeled ? ((Labeled) n).getText()
                    : n instanceof TextInputControl ? ((TextInputControl) n).getText() : null;
            if (text != null && !text.isEmpty()) {
                String shortText = text.length() > 30 ? text.substring(0, 30) + "..." : text;
                sb.append(" \"").append(shortText).append('"');
            }
        }
        if (nodes.size() > max) {
            sb.append(", ... (").append(nodes.size() - max).append(" more)");
        }
        return sb.toString();
    }

    /** First node of the given type in any showing window; fails with 404 if there is none. */
    static <T extends Node> T findFirst(Class<T> type) {
        for (Window w : windows()) {
            T hit = findFirst(w.getScene().getRoot(), type);
            if (hit != null) {
                return hit;
            }
        }
        throw new FxPilotException(404, Codes.NODE_NOT_FOUND, "No " + type.getSimpleName() + " found");
    }

    static <T extends Node> T findFirst(Node node, Class<T> type) {
        if (type.isInstance(node)) {
            return type.cast(node);
        }
        if (node instanceof Parent) {
            for (Node child : ((Parent) node).getChildrenUnmodifiable()) {
                T hit = findFirst(child, type);
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }

    static List<Node> children(Node node, boolean full) {
        List<Node> result = new ArrayList<>();
        if (!(node instanceof Parent)) {
            return result;
        }
        if (full || !(node instanceof Control)) {
            result.addAll(((Parent) node).getChildrenUnmodifiable());
            return result;
        }
        if (node instanceof ScrollPane && ((ScrollPane) node).getContent() != null) {
            result.add(((ScrollPane) node).getContent());
        } else if (node instanceof TabPane) {
            for (Tab t : ((TabPane) node).getTabs()) {
                if (t.getContent() != null) {
                    result.add(t.getContent());
                }
            }
        } else if (node instanceof SplitPane) {
            result.addAll(((SplitPane) node).getItems());
        } else if (node instanceof TitledPane && ((TitledPane) node).getContent() != null) {
            result.add(((TitledPane) node).getContent());
        } else if (node instanceof Accordion) {
            result.addAll(((Accordion) node).getPanes());
        } else if (node instanceof ToolBar) {
            result.addAll(((ToolBar) node).getItems());
        }
        return result;
    }
}
