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
     * {@code text=} and {@code text*=<part>} prefer visible nodes when the same text exists more than once, and
     * accept the caption without its mnemonic markup ("Delete all" for "_Delete all") when nothing has the exact text.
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
        if (!all.isEmpty() && labelInferred(selector, within)) {
            m.put("labelInferred", true);
        }
        return m;
    }

    /**
     * All matches in scene order. For CSS selectors the node that {@link Node#lookup(String)} returns
     * comes first, so {@link #find} picks the same node as before. For {@code text=} and {@code text*=<part>}
     * visible nodes come first; hidden duplicates are only used when nothing is visible. While a modal dialog is
     * open, matches in the windows it blocks come last (see {@link #reachableFirst}). {@code within}
     * limits the search to the subtree of its own first match.
     */
    static List<Node> findAll(String selector, String within) {
        List<Node> roots = roots(within);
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
            return reachableFirst(SelectorSearch.preferVisible(found));
        }
        boolean byRole = sel.startsWith("role=");
        boolean byId = sel.startsWith("id=");
        String exactId = byId ? SelectorParser.parseIdSelector(sel.substring(3)).id : null;
        boolean byAccessible = sel.startsWith("accessible=") || sel.startsWith("accessible*=");
        boolean accessibleContains = sel.startsWith("accessible*=");
        boolean byLabel = sel.startsWith("label=") || sel.startsWith("label*=");
        boolean byRef = sel.startsWith("ref=") || sel.startsWith("path=");
        boolean contains = sel.startsWith("text*=");
        boolean byText = contains || sel.startsWith("text=");
        int valueStart = sel.indexOf('=') + 1;
        if (byLabel) {
            boolean part = sel.startsWith("label*=");
            List<Node> fields = SelectorSearch.linkedByLabel(roots, sel.substring(valueStart), part);
            if (fields.isEmpty() && !FxThread.strictSelectors()) {
                fields = SelectorSearch.inferredByLabel(roots, sel.substring(valueStart), part);
            }
            return reachableFirst(SelectorSearch.preferVisible(new ArrayList<>(new LinkedHashSet<>(fields))));
        }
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
            } else if (byRef) {
                Node hit = SelectorPaths.findByPath(root, sel.substring(valueStart));
                if (hit != null) {
                    found.add(hit);
                }
            } else if (byText) {
                SelectorSearch.collectByText(root, sel.substring(valueStart), contains, false, found);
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
        if (byText && result.isEmpty()) {
            // only without a match of the text itself, so selectors in existing plans keep their node
            for (Node root : roots) {
                SelectorSearch.collectByText(root, sel.substring(valueStart), contains, true, result);
            }
        }
        return reachableFirst(byText || byAccessible ? SelectorSearch.preferVisible(result) : result);
    }

    private static List<Node> roots(String within) {
        List<Node> roots = new ArrayList<>();
        if (within != null && !within.isBlank()) {
            roots.add(find(within));
        } else {
            for (Window w : windows()) {
                roots.add(w.getScene().getRoot());
            }
        }
        return roots;
    }

    /**
     * Whether a {@code label=} selector that has a match found it only by its place next to the label, because no
     * label with that text is linked with {@link Label#setLabelFor(Node)}.
     */
    static boolean labelInferred(String selector, String within) {
        String sel = normalize(selector);
        if (!sel.startsWith("label=") && !sel.startsWith("label*=")) {
            return false;
        }
        return SelectorSearch.linkedByLabel(roots(within), sel.substring(sel.indexOf('=') + 1),
                sel.startsWith("label*=")).isEmpty();
    }

    /** The first match as {@link NodeInfo#info} describes it, marked when its label was only inferred. */
    static Map<String, Object> node(String selector, String within, String nth) {
        Map<String, Object> m = new LinkedHashMap<>(NodeInfo.info(find(selector, within, nth)));
        if (labelInferred(selector, within)) {
            m.put("labelInferred", true);
        }
        return m;
    }

    /**
     * Puts the matches a user can reach first: while a modal dialog is open, nodes in the windows it blocks come
     * after the nodes of the dialog (and of the windows it owns), each group in its previous order. Without a modal
     * dialog the order is unchanged.
     */
    static List<Node> reachableFirst(List<Node> nodes) {
        if (nodes.size() < 2) {
            return nodes;
        }
        Stage modal = activeModal();
        if (modal == null) {
            return nodes;
        }
        List<Node> reachable = new ArrayList<>(nodes.size());
        List<Node> blocked = new ArrayList<>();
        for (Node n : nodes) {
            Window w = n.getScene() == null ? null : n.getScene().getWindow();
            (blockedBy(w, modal) == null ? reachable : blocked).add(n);
        }
        reachable.addAll(blocked);
        return reachable;
    }

    /** The modal dialog that blocks user input to the node's window, or {@code null} when a user can reach it. */
    static Stage blockingModal(Node node) {
        Window w = node.getScene() == null ? null : node.getScene().getWindow();
        return blockedBy(w, activeModal());
    }

    /**
     * The modal dialog a user works with now, or {@code null}: the newest showing modal stage that does not own
     * another showing modal stage (a dialog opened from a dialog blocks its owner).
     */
    static Stage activeModal() {
        List<Stage> modals = new ArrayList<>();
        for (Window w : windows()) {
            if (w instanceof Stage && ((Stage) w).getModality() != javafx.stage.Modality.NONE) {
                modals.add((Stage) w);
            }
        }
        for (int i = modals.size() - 1; i >= 0; i--) {
            Stage candidate = modals.get(i);
            boolean ownsAnother = false;
            for (Stage other : modals) {
                if (other != candidate && isOwnedBy(other, candidate)) {
                    ownsAnother = true;
                    break;
                }
            }
            if (!ownsAnother) {
                return candidate;
            }
        }
        return null;
    }

    /** The modal dialog that blocks the window, or {@code null}. A window-modal dialog blocks only its owners. */
    static Stage blockedBy(Window window, Stage modal) {
        if (modal == null || window == null || window == modal || isOwnedBy(window, modal)) {
            return null;
        }
        if (modal.getModality() == javafx.stage.Modality.WINDOW_MODAL) {
            return isOwnedBy(modal, window) ? modal : null;
        }
        return modal;
    }

    private static boolean isOwnedBy(Window window, Window owner) {
        for (Window w = ownerOf(window); w != null; w = ownerOf(w)) {
            if (w == owner) {
                return true;
            }
        }
        return false;
    }

    private static Window ownerOf(Window window) {
        if (window instanceof Stage) {
            return ((Stage) window).getOwner();
        }
        if (window instanceof javafx.stage.PopupWindow) {
            return ((javafx.stage.PopupWindow) window).getOwnerWindow();
        }
        return null;
    }

    static List<Node> findAll(String selector) {
        return findAll(selector, null);
    }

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
