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
import javafx.scene.control.ButtonBase;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.ComboBoxBase;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableView;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.Toggle;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeTableCell;
import javafx.scene.control.TreeTableView;
import javafx.scene.control.TreeView;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * Attributes events and property changes to the user, the application or the endpoint, and passes on what the user
 * did: a change counts as the user's while a mouse or key event of the user is being dispatched.
 */
final class RecorderInput {

    private final RecorderPlan plan;
    private final RecorderSteps steps;
    private boolean userInputActive;
    private long inputGeneration;
    /** Custom nodes and menu items whose step is recorded, so the same action is not recorded twice. */
    private final Set<Object> recordedThisTurn = Collections.newSetFromMap(new IdentityHashMap<>());
    /** The pressed node and its parents, innermost first; empty if no primary press was seen. */
    private List<Node> pressedPath = List.of();
    /** Releases that were handled and whose MOUSE_CLICKED is still to come. */
    private final List<MouseEvent> handledReleases = new ArrayList<>();
    private Node dragSourceNode;
    private Point2D dragStart;
    private boolean dragActive;

    RecorderInput(RecorderPlan plan, RecorderSteps steps) {
        this.plan = plan;
        this.steps = steps;
    }

    /**
     * Marks the start of a user mouse/key dispatch. The flag stays set until a later event-loop turn
     * (FIFO Platform.runLater), so synchronous side effects of the dispatch are attributed to the user
     * while later asynchronous updates, timelines and background tasks are not.
     */
    void beginUserInput() {
        if (plan.state() == RecorderPlan.State.FINISHED || FxThread.isSynthetic()) {
            return;
        }
        userInputActive = true;
        long generation = ++inputGeneration;
        Platform.runLater(() -> {
            if (inputGeneration == generation) {
                userInputActive = false;
                recordedThisTurn.clear();
            }
        });
    }

    private boolean isUserActive() {
        return plan.isRecording() && userInputActive && !FxThread.isSynthetic();
    }

    private boolean byUser(MouseEvent event) {
        return plan.isRecording() && !FxThread.isSynthetic() && event.getButton() == MouseButton.PRIMARY;
    }

    /** The scene is gone, so the click events of its releases will not come. */
    void forget(Scene scene) {
        handledReleases.removeIf(release -> sceneOf(release) == scene);
    }

    // ---------------------------------------------------------------- mouse

    void mousePressed(MouseEvent event) {
        dragActive = false;
        dragSourceNode = null;
        pressedPath = List.of();
        if (!byUser(event)) {
            return;
        }
        Object target = event.getTarget();
        if (!(target instanceof Node)) {
            return;
        }
        Node source = (Node) target;
        pressedPath = pathOf(source);
        for (Node n = source; n != null; n = n.getParent()) {
            if (n instanceof TextInputControl) {
                return; // dragging text selection inside an editor is not a drag-and-drop action
            }
        }
        dragSourceNode = source;
        dragStart = new Point2D(event.getSceneX(), event.getSceneY());
    }

    void dragDetected(MouseEvent event) {
        if (plan.isRecording() && !FxThread.isSynthetic() && dragSourceNode != null) {
            dragActive = true;
        }
    }

    void mouseReleased(MouseEvent event, RecorderListeners.SceneAttachment attachment) {
        if (event.getButton() != MouseButton.PRIMARY) {
            return;
        }
        Node dragged = dragActive ? dragSourceNode : null;
        List<Node> pressed = pressedPath;
        dragActive = false;
        dragSourceNode = null;
        pressedPath = List.of();
        if (!byUser(event)) {
            return;
        }
        Node clicked = clickTarget(pressed, event);
        if (dragged != null && !firesButton(clicked)) {
            handledReleases.add(event);
            steps.dragged(dragged, dragStart, event);
        } else if (clicked != null) {
            handledReleases.add(event);
            recordClick(clicked, event, attachment);
        }
    }

    /**
     * Clicks are recorded on release, before the handlers run: a button fires on release, and its handler may open
     * a modal dialog or close the window, so MOUSE_CLICKED arrives late or never. This handles only the click
     * events without a release that was seen, e.g. ones the application fires itself.
     */
    void mouseClicked(MouseEvent event, RecorderListeners.SceneAttachment attachment) {
        if (!byUser(event)) {
            return;
        }
        for (int i = handledReleases.size() - 1; i >= 0; i--) {
            if (isClickOf(handledReleases.get(i), event)) {
                handledReleases.remove(i);
                return;
            }
        }
        if (event.getTarget() instanceof Node) {
            recordClick((Node) event.getTarget(), event, attachment);
        }
    }

    void popupClicked(MouseEvent event) {
        if (!byUser(event)) {
            return;
        }
        Object target = event.getTarget();
        if (!(target instanceof Node)) {
            return;
        }
        MenuItem item = RecorderMenus.menuItemFromPopup((Node) target);
        if (item == null || item instanceof Menu || item.isDisable()) {
            return;
        }
        recordedThisTurn.add(item);
        steps.menuFired(item);
    }

    /** JavaFX copies the position and click count of the release into the click event it derives from it. */
    private static boolean isClickOf(MouseEvent release, MouseEvent click) {
        return release.getScreenX() == click.getScreenX() && release.getScreenY() == click.getScreenY()
                && release.getClickCount() == click.getClickCount()
                && sceneOf(release) == sceneOf(click);
    }

    private static Scene sceneOf(MouseEvent event) {
        return event.getSource() instanceof Scene ? (Scene) event.getSource() : null;
    }

    private static List<Node> pathOf(Node node) {
        List<Node> path = new ArrayList<>();
        for (Node n = node; n != null; n = n.getParent()) {
            path.add(n);
        }
        return path;
    }

    /**
     * The node that gets the click event of this release: like JavaFX, the innermost node that was both pressed and
     * released on. The release itself always goes to the pressed node, wherever the pointer is.
     */
    private static Node clickTarget(List<Node> pressed, MouseEvent release) {
        Node released = release.getPickResult() == null ? null : release.getPickResult().getIntersectedNode();
        if (released == null && release.getTarget() instanceof Node) {
            // an event without a pick, fired by code, or a real one outside of the window
            Node target = (Node) release.getTarget();
            Point2D local = target.sceneToLocal(release.getSceneX(), release.getSceneY());
            released = local != null && target.contains(local) ? target : null;
        }
        List<Node> path = pathOf(released);
        Node common = null;
        for (int i = pressed.size() - 1, j = path.size() - 1; i >= 0 && j >= 0 && pressed.get(i) == path.get(j); i--, j--) {
            common = pressed.get(i);
        }
        return common;
    }

    /** True if this release fires the button around the node, however far the mouse moved while it was down. */
    private static boolean firesButton(Node clicked) {
        for (Node n = clicked; n != null; n = n.getParent()) {
            if (n instanceof ButtonBase) {
                return !(n instanceof MenuButton) && ((ButtonBase) n).isArmed();
            }
        }
        return false;
    }

    private void recordClick(Node target, MouseEvent event, RecorderListeners.SceneAttachment attachment) {
        Node current = target;
        while (current != null) {
            if (current instanceof Canvas) {
                steps.canvasClicked((Canvas) current, event);
                return;
            }
            if (RecorderUi.isWebView(current)) {
                steps.webViewClicked(current, event);
                return;
            }
            if (current instanceof TextInputControl) {
                steps.text.flushExcept((TextInputControl) current);
                attachment.trackTextInput((TextInputControl) current);
                return;
            }
            if (current instanceof ButtonBase) {
                if (current instanceof MenuButton) {
                    return;
                }
                if (current instanceof Toggle || current instanceof CheckBox) {
                    if (current instanceof CheckBox) {
                        attachment.trackSelected(current, ((CheckBox) current).selectedProperty());
                    } else {
                        attachment.trackSelected(current, ((Toggle) current).selectedProperty());
                    }
                    return;
                }
                steps.buttonClicked(current, event);
                return;
            }
            if (current instanceof TableCell || current instanceof TreeTableCell) {
                steps.tableCellClicked(current, event);
                return;
            }
            if (current instanceof ListCell || current instanceof TreeCell) {
                boolean row = current instanceof TreeCell || ((ListCell<?>) current).getListView() != null;
                if (row && (event.getClickCount() > 1 || RecorderUi.hasMouseProperty(current))) {
                    customClicked(current, event);
                }
                return; // a single click changes the selection, which the selection model listener records
            }
            if (current instanceof ComboBoxBase || current instanceof ChoiceBox || current instanceof ListView
                    || current instanceof TableView || current instanceof TreeTableView || current instanceof TreeView
                    || current instanceof TabPane || current instanceof MenuBar) {
                return;
            }
            if (RecorderUi.isCustomActionable(current)) {
                customClicked(current, event);
                return;
            }
            current = current.getParent();
        }
    }

    private void customClicked(Node node, MouseEvent event) {
        recordedThisTurn.add(node);
        steps.customClicked(node, event);
    }

    // ---------------------------------------------------------------- keys, focus and property changes

    void keyPressed(KeyEvent event, Scene scene) {
        if (isUserActive()) {
            steps.text.keyPressed(event, scene);
        }
    }

    void focusChanged(RecorderListeners.SceneAttachment attachment, Node oldFocus, Node newFocus) {
        if (newFocus instanceof TextInputControl) {
            attachment.trackTextInput((TextInputControl) newFocus);
        }
        if (oldFocus instanceof TextInputControl && isUserActive()) {
            steps.text.focusLost((TextInputControl) oldFocus);
        }
    }

    void textChanged(TextInputControl field, String oldValue, String newValue) {
        if (isUserActive()) {
            steps.text.changedByUser(field, oldValue, newValue);
        } else {
            steps.text.changedByApplication(field, newValue);
        }
    }

    void selectedChanged(Node node, Boolean selected) {
        if (isUserActive() && !recordedThisTurn.contains(node)) {
            steps.checkedChanged(node, selected);
        }
    }

    void selectionChanged(Node node) {
        if (isUserActive()) {
            steps.selectionChanged(node);
        }
    }

    void choiceChanged(Node control, Object newValue) {
        if (isUserActive()) {
            steps.choiceChanged(control, newValue);
        }
    }

    void tabChanged(TabPane pane, Tab tab) {
        if (isUserActive() && tab != null) {
            steps.tabSelected(pane, tab);
        }
    }

    /** Needs no active user input: a native menu fires its items without a mouse or key event in the scene. */
    void menuFired(MenuItem item) {
        if (plan.isRecording() && !FxThread.isSynthetic() && !recordedThisTurn.remove(item)) {
            steps.menuFired(item);
        }
    }
}
