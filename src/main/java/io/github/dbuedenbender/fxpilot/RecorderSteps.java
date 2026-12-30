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

import javafx.application.Platform;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.MultipleSelectionModel;
import javafx.scene.control.RadioButton;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableView;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeTableView;
import javafx.scene.control.TreeView;
import javafx.scene.input.MouseEvent;
import javafx.stage.Window;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Turns what the user did into plan steps with a stable selector, or reports why there is none. */
final class RecorderSteps {

    /** The {@code clicks} limit of fx_click. */
    private static final int MAX_CLICKS = 10;

    private final RecorderPlan plan;
    final RecorderText text;
    /** One user action can change a selection several times, so its step waits for the next event-loop turn. */
    private final Set<Node> pendingSelections = new LinkedHashSet<>();
    private boolean selectionFlushScheduled;

    RecorderSteps(RecorderPlan plan) {
        this.plan = plan;
        this.text = new RecorderText(plan, this);
    }

    void emit(String tool, Map<String, Object> args) {
        flushPendingSelections();
        plan.addStep(tool, args);
    }

    /** Records everything that was still waiting for a later event. */
    void flush() {
        flushPendingSelections();
        text.flushAll();
    }

    void selectionChanged(Node node) {
        pendingSelections.add(node);
        if (!selectionFlushScheduled) {
            selectionFlushScheduled = true;
            Platform.runLater(() -> {
                selectionFlushScheduled = false;
                flushPendingSelections();
            });
        }
    }

    private void flushPendingSelections() {
        List<Node> nodes = new ArrayList<>(pendingSelections);
        pendingSelections.clear();
        if (!plan.isRecording()) {
            return;
        }
        for (Node node : nodes) {
            recordSelectionStep(node);
        }
    }

    void customClicked(Node node, MouseEvent event) {
        text.flushAll();
        String selector = RecorderSelector.resolve(node);
        if (selector == null) {
            plan.skip("click", "no stable selector could be resolved", Selectors.typeName(node));
            return;
        }
        if (plan.denied("click", selector, node)) {
            return;
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", selector);
        args.put("mode", "mouse");
        String modifiers = RecorderUi.modifiers(event.isShiftDown(), event.isControlDown(), event.isAltDown(), event.isMetaDown());
        if (!modifiers.isEmpty()) {
            args.put("modifiers", modifiers);
        }
        emitClick(args, event.getClickCount(), true);
    }

    /**
     * The second click of a double click extends the step of the first one, because a replayed {@code clicks=2} sends
     * both. If the first click led to other steps, the second one stays on its own.
     */
    private void emitClick(Map<String, Object> args, int clickCount, boolean keepCount) {
        flushPendingSelections();
        Map<String, Object> last = clickCount > 1 ? plan.lastArgs("fx_click") : null;
        if (last != null) {
            Map<String, Object> lastTarget = new LinkedHashMap<>(last);
            Object count = lastTarget.remove("clicks");
            int clicks = count == null ? 1 : (Integer) count;
            if (lastTarget.equals(args) && clicks < MAX_CLICKS) {
                last.put("clicks", clicks + 1);
                return;
            }
        }
        if (clickCount > 1 && keepCount) {
            args.put("clicks", Math.min(clickCount, MAX_CLICKS));
        }
        emit("fx_click", args);
    }

    void canvasClicked(Canvas canvas, MouseEvent event) {
        text.flushAll();
        String selector = RecorderSelector.resolve(canvas);
        if (selector == null) {
            plan.skip("click", "no stable selector could be resolved", Selectors.typeName(canvas));
            return;
        }
        if (plan.denied("click", selector, canvas)) {
            return;
        }
        Point2D local = RecorderUi.localPoint(canvas, event);
        if (local == null) {
            plan.skip("click", "Canvas click coordinates could not be resolved", selector);
            return;
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", selector);
        args.put("action", "click");
        args.put("x", RecorderUi.roundCoordinate(local.getX()));
        args.put("y", RecorderUi.roundCoordinate(local.getY()));
        emit("fx_canvas", args);
    }

    void webViewClicked(Node webView, MouseEvent event) {
        text.flushAll();
        String selector = RecorderSelector.resolve(webView);
        if (selector == null) {
            plan.skip("click", "no stable selector could be resolved", Selectors.typeName(webView));
            return;
        }
        if (plan.denied("click", selector, webView)) {
            return;
        }
        Point2D local = RecorderUi.localPoint(webView, event);
        if (local == null) {
            plan.skip("click", "WebView click coordinates could not be resolved", selector);
            return;
        }
        double x = RecorderUi.roundCoordinate(local.getX());
        double y = RecorderUi.roundCoordinate(local.getY());
        Object engine = Reflect.invokeOptional(webView, "getEngine");
        if (engine == null || engine == Reflect.NoValue.INSTANCE) {
            plan.skip("click", "WebView engine is not available", selector);
            return;
        }
        String hitScript = "(function(){var x=" + x + ",y=" + y + ";"
                + "var e=document.elementFromPoint(x,y);"
                + "if(!e)return '';"
                + "function esc(s){try{if(window.CSS&&CSS.escape)return CSS.escape(s);}catch(err){}"
                + "return String(s).replace(/([^a-zA-Z0-9_-])/g,'\\\\$1');}"
                + "if(e.id){var s='#'+esc(e.id);try{if(document.querySelector(s)===e)return s;}catch(err){}}"
                + "var parts=[];var n=e;"
                + "while(n&&n.nodeType===1&&n!==document.documentElement){"
                + "if(n.id){parts.unshift('#'+esc(n.id));break;}"
                + "var tag=n.tagName.toLowerCase();var idx=1;var sib=n;"
                + "while((sib=sib.previousElementSibling)){if(sib.tagName===n.tagName)idx++;}"
                + "parts.unshift(tag+':nth-of-type('+idx+')');n=n.parentElement;}"
                + "var sel=parts.join(' > ');"
                + "try{return document.querySelector(sel)===e?sel:'';}catch(err){return '';}})()";
        String css = null;
        try {
            Object result = Reflect.invoke(engine, "executeScript", hitScript);
            if (result instanceof String && !((String) result).isBlank()) {
                css = ((String) result).trim();
            }
        } catch (RuntimeException ignored) {
            // fall through to the relative-coordinate fallback
        }
        if (css != null) {
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("selector", selector);
            args.put("action", "click");
            args.put("css", css);
            emit("fx_web", args);
            return;
        }
        String fallbackScript = "(function(){var x=" + x + ",y=" + y + ";"
                + "var e=document.elementFromPoint(x,y)||document.documentElement;"
                + "['mousedown','mouseup','click'].forEach(function(t){"
                + "e.dispatchEvent(new MouseEvent(t,{bubbles:true,cancelable:true,view:window,clientX:x,clientY:y}));});"
                + "})()";
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", selector);
        args.put("action", "execute");
        args.put("script", fallbackScript);
        emit("fx_web", args);
        plan.warn("web", "semantic DOM selector unavailable; recorded relative viewport coordinates", selector);
    }

    void buttonClicked(Node node, MouseEvent event) {
        text.flushAll();
        String selector = RecorderSelector.resolve(node);
        if (selector == null) {
            plan.skip("click", "no stable selector could be resolved", Selectors.typeName(node));
            return;
        }
        if (plan.denied("click", selector, node)) {
            return;
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", selector);
        String modifiers = RecorderUi.modifiers(event.isShiftDown(), event.isControlDown(), event.isAltDown(), event.isMetaDown());
        if (!modifiers.isEmpty()) {
            args.put("modifiers", modifiers);
        }
        emitClick(args, event.getClickCount(), false);
    }

    void tableCellClicked(Node cellNode, MouseEvent event) {
        if (event.getClickCount() < 2) {
            return; // a single click changes the selection, which the selection model listener records
        }
        text.flushAll();
        RecorderTable.CellLocation location = RecorderTable.cellLocationOf(cellNode);
        if (location == null) {
            plan.skip("table", "table cell has no row or column", Selectors.typeName(cellNode));
            return;
        }
        String selector = RecorderSelector.resolve(location.table);
        if (selector == null) {
            plan.skip("table", "no stable selector for the table", Selectors.typeName(location.table));
            return;
        }
        if (plan.denied("table", selector, cellNode)) {
            return;
        }
        Object row = RecorderTable.safeRowArg(location.table, location.row);
        if (row == null) {
            row = Integer.valueOf(location.row);
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", selector);
        args.put("action", "click");
        args.put("row", row);
        args.put("column", location.column);
        args.put("clicks", 2);
        emit("fx_table", args);
    }

    void checkedChanged(Node node, Boolean selected) {
        boolean checked = Boolean.TRUE.equals(selected);
        if (node instanceof RadioButton) {
            RadioButton radio = (RadioButton) node;
            if (!checked && radio.getToggleGroup() != null) {
                return; // the newly selected radio button in the group records the change
            }
        }
        text.flushAll();
        String selector = RecorderSelector.resolve(node);
        if (selector == null) {
            plan.skip("toggle", "no stable selector could be resolved", Selectors.typeName(node));
            return;
        }
        if (plan.denied("toggle", selector, node)) {
            return;
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", selector);
        args.put("checked", checked);
        emit("fx_set_checked", args);
    }

    void dragged(Node source, Point2D start, MouseEvent release) {
        Object targetObj = release.getTarget();
        Node target = targetObj instanceof Node ? (Node) targetObj : null;
        if (target == null || target == source) {
            Scene scene = source.getScene();
            if (scene != null && scene.getRoot() != null) {
                Node hit = DenyList.nodeAt(scene.getRoot(), release.getSceneX(), release.getSceneY());
                Node semantic = RecorderUi.semanticDragTarget(hit);
                if (semantic != null && semantic != source) {
                    target = semantic;
                }
            }
        }
        if (target == null) {
            target = source;
        }
        boolean coordinate = source == target || source instanceof Canvas || RecorderUi.isWebView(source)
                || target instanceof Canvas || RecorderUi.isWebView(target);
        if (coordinate) {
            recordCoordinateDrag(source, target, start, release);
            return;
        }
        String sourceSelector = RecorderSelector.resolve(source);
        String targetSelector = RecorderSelector.resolve(target);
        if (sourceSelector == null || targetSelector == null) {
            plan.skip("drag", "no stable selector for the drag source or target",
                    sourceSelector == null ? Selectors.typeName(source) : Selectors.typeName(target));
            return;
        }
        if (plan.denied("drag", sourceSelector, source) || plan.denied("drag", targetSelector, target)) {
            return;
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", sourceSelector);
        args.put("target", targetSelector);
        emit("fx_drag", args);
    }

    private void recordCoordinateDrag(Node source, Node target, Point2D start, MouseEvent release) {
        Scene scene = source.getScene() != null ? source.getScene() : target.getScene();
        Window window = scene == null ? null : scene.getWindow();
        if (window == null) {
            plan.skip("drag", "drag window could not be resolved", Selectors.typeName(source));
            return;
        }
        String sourceSelector = RecorderSelector.resolve(source);
        if (sourceSelector != null && plan.denied("drag", sourceSelector, source)) {
            return;
        }
        String targetSelector = RecorderSelector.resolve(target);
        if (targetSelector != null && target != source && plan.denied("drag", targetSelector, target)) {
            return;
        }
        String windowRef = RecorderUi.windowRef(window);
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("window", windowRef);
        args.put("x1", RecorderUi.roundCoordinate(start.getX()));
        args.put("y1", RecorderUi.roundCoordinate(start.getY()));
        args.put("x2", RecorderUi.roundCoordinate(release.getSceneX()));
        args.put("y2", RecorderUi.roundCoordinate(release.getSceneY()));
        emit("fx_robot_drag", args);
        plan.warn("drag", "coordinate-based drag is layout/DPI-sensitive; recorded scene coordinates relative to the window",
                windowRef);
    }

    private void recordSelectionStep(Node node) {
        text.flushAll();
        MultipleSelectionModel<?> model = SelectionOps.selectionModel(node);
        List<Integer> indices = new ArrayList<>();
        if (model != null) {
            for (Integer index : model.getSelectedIndices()) {
                if (index != null && index >= 0) {
                    indices.add(index);
                }
            }
        }
        Collections.sort(indices);
        String selector = RecorderSelector.resolve(node);
        if (selector == null) {
            plan.skip("selection", "no stable selector could be resolved", Selectors.typeName(node));
            return;
        }
        if (plan.denied("selection", selector, node)) {
            return;
        }
        if (indices.isEmpty()) {
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("selector", selector);
            args.put("action", "clear");
            emit("fx_selection", args);
            return;
        }
        if (indices.size() > 1) {
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("selector", selector);
            args.put("action", "rows");
            StringBuilder joined = new StringBuilder();
            for (Integer index : indices) {
                if (joined.length() > 0) {
                    joined.append(',');
                }
                joined.append(index);
            }
            args.put("indices", joined.toString());
            args.put("force", true);
            emit("fx_selection", args);
            return;
        }
        int row = indices.get(0);
        if (node instanceof ListView) {
            ListView<?> list = (ListView<?>) node;
            if (row >= list.getItems().size()) {
                return;
            }
            String text = String.valueOf(list.getItems().get(row));
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("selector", selector);
            if (!text.isEmpty() && RecorderUi.isUnique(list.getItems(), text)) {
                args.put("value", text);
            } else {
                args.put("index", row);
            }
            emit("fx_select", args);
        } else if (node instanceof TreeView) {
            TreeView<?> tree = (TreeView<?>) node;
            if (row >= tree.getExpandedItemCount()) {
                return;
            }
            TreeItem<?> item = tree.getTreeItem(row);
            String text = TableInfo.treeItemText(item);
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("selector", selector);
            boolean[] unread = new boolean[1];
            if (text != null && !text.isBlank() && countTreeText(tree, text, unread) == 1) {
                args.put("value", text);
                if (unread[0]) {
                    plan.warn("selection", "collapsed branches that load on demand were not searched; a replay selects the "
                            + "first item with this text", selector);
                }
            } else {
                args.put("index", row);
            }
            emit("fx_select", args);
        } else {
            if (node instanceof TableView && row >= TableInfo.size(((TableView<?>) node).getItems())) {
                return;
            }
            if (node instanceof TreeTableView && row >= ((TreeTableView<?>) node).getExpandedItemCount()) {
                return;
            }
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("selector", selector);
            args.put("action", "select");
            args.put("row", RecorderTable.rowArg(node, row));
            emit("fx_table", args);
        }
    }

    /**
     * Counts the items with this text up to 2. A collapsed branch of a TreeItem subclass is left alone and reported
     * through {@code unread}: its getChildren() may load data, and a selection must not make the application do that.
     */
    private static int countTreeText(TreeView<?> tree, String text, boolean[] unread) {
        int count = 0;
        Deque<TreeItem<?>> open = new ArrayDeque<>();
        if (tree.getRoot() != null) {
            open.push(tree.getRoot());
        }
        while (!open.isEmpty() && count < 2) {
            TreeItem<?> item = open.pop();
            if ((item != tree.getRoot() || tree.isShowRoot()) && text.equals(TableInfo.treeItemText(item))) {
                count++;
            }
            if (item.isExpanded() || item.getClass() == TreeItem.class) {
                item.getChildren().forEach(open::push);
            } else if (!item.isLeaf()) {
                unread[0] = true;
            }
        }
        return count;
    }

    void choiceChanged(Node control, Object newValue) {
        if (newValue == null) {
            plan.skip("selection", "cleared selection is not recorded", Selectors.typeName(control));
            return;
        }
        text.flushAll();
        String selector = RecorderSelector.resolve(control);
        if (selector == null) {
            plan.skip("selection", "no stable selector could be resolved", Selectors.typeName(control));
            return;
        }
        if (plan.denied("selection", selector, control)) {
            return;
        }
        List<?> items = control instanceof ComboBox ? ((ComboBox<?>) control).getItems()
                : control instanceof ChoiceBox ? ((ChoiceBox<?>) control).getItems() : null;
        int index = control instanceof ComboBox ? ((ComboBox<?>) control).getSelectionModel().getSelectedIndex()
                : control instanceof ChoiceBox ? ((ChoiceBox<?>) control).getSelectionModel().getSelectedIndex() : -1;
        String text = String.valueOf(newValue);
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", selector);
        if (!text.isEmpty() && RecorderUi.isUnique(items, text)) {
            args.put("value", text);
        } else if (index >= 0) {
            args.put("index", index);
        } else {
            args.put("value", text);
        }
        emit("fx_select", args);
    }

    void tabSelected(TabPane pane, Tab tab) {
        try {
            DenyList.checkTab(tab, pane);
        } catch (FxPilotException e) {
            plan.skip("tab", Codes.NODE_DENIED + ": " + e.getMessage(), tab.getText());
            return;
        }
        text.flushAll();
        String selector = RecorderSelector.resolve(pane);
        if (selector == null) {
            plan.skip("tab", "no stable selector could be resolved", Selectors.typeName(pane));
            return;
        }
        if (plan.denied("tab", selector, pane)) {
            return;
        }
        int index = pane.getTabs().indexOf(tab);
        long matchingTabs = pane.getTabs().stream()
                .filter(t -> java.util.Objects.equals(t.getText(), tab.getText())).count();
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", selector);
        args.put("action", "select");
        if (tab.getText() != null && !tab.getText().isBlank() && matchingTabs == 1) {
            args.put("tab", tab.getText());
        } else {
            args.put("index", Math.max(0, index));
        }
        emit("fx_tab", args);
    }

    void menuFired(MenuItem item) {
        try {
            DenyList.checkMenuItem(item);
        } catch (FxPilotException e) {
            plan.skip("menu", Codes.NODE_DENIED + ": " + e.getMessage(), item.getText());
            return;
        }
        text.flushAll();
        MenuBar bar = RecorderMenus.menuBarOf(item);
        if (bar != null) {
            String selector = RecorderSelector.resolve(bar);
            if (selector == null) {
                plan.skip("menu", "no stable selector for the MenuBar", Selectors.typeName(bar));
                return;
            }
            if (plan.denied("menu", selector, bar)) {
                return;
            }
            String path = RecorderMenus.menuPath(item);
            if (path == null) {
                plan.skip("menu", "menu entry has no complete text path", item.getText());
                return;
            }
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("selector", selector);
            args.put("path", path);
            emit("fx_menu", args);
            return;
        }
        RecorderMenus.ContextInfo context = RecorderMenus.contextInfoOf(item);
        if (context != null) {
            Node owner = context.owner;
            if (owner == null) {
                plan.skip("menu", "context menu has no owner node", item.getText());
                return;
            }
            String selector = RecorderSelector.resolve(owner);
            if (selector == null) {
                plan.skip("menu", "no stable selector for the menu owner", Selectors.typeName(owner));
                return;
            }
            if (context.menuButton) {
                if (plan.denied("menu", selector, owner)) {
                    return;
                }
                String path = RecorderMenus.menuButtonPath(item);
                if (path == null) {
                    plan.skip("menu", "menu entry has no complete text path", item.getText());
                    return;
                }
                Map<String, Object> args = new LinkedHashMap<>();
                args.put("selector", selector);
                args.put("path", path);
                emit("fx_click_menu", args);
                return;
            }
            if (plan.denied("menu", selector, owner)) {
                return;
            }
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("selector", selector);
            args.put("item", item.getText());
            emit("fx_context_menu", args);
            return;
        }
        plan.skip("menu", "menu entry has no replayable owner", item.getText());
    }
}
