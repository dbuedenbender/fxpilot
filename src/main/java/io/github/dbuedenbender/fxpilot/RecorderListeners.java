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

import javafx.beans.property.BooleanProperty;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.event.ActionEvent;
import javafx.event.EventHandler;
import javafx.event.EventType;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Control;
import javafx.scene.control.ListView;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.MultipleSelectionModel;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumnBase;
import javafx.scene.control.TableView;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.Toggle;
import javafx.scene.control.TreeTableView;
import javafx.scene.control.TreeView;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.stage.PopupWindow;
import javafx.stage.Window;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Attaches the listeners of a recording to all windows, scenes and controls, and removes them again. */
final class RecorderListeners {

    private final RecorderPlan plan;
    private final RecorderText text;
    private final RecorderInput input;
    private final Set<TextInputControl> trackedInputs = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Node> trackedSelected = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Node> trackedChoices = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Node> trackedSelections = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<MenuItem> trackedMenuItems = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<ObservableList<MenuItem>> trackedMenuLists =
            Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<ObservableList<Menu>> trackedMenuBars =
            Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<Window, WindowAttachment> windowAttachments = new IdentityHashMap<>();
    private final ListChangeListener<Window> windowsListener = this::windowsChanged;

    RecorderListeners(RecorderPlan plan, RecorderText text, RecorderInput input) {
        this.plan = plan;
        this.text = text;
        this.input = input;
    }

    void attach() {
        Window.getWindows().addListener(windowsListener);
        for (Window window : new ArrayList<>(Window.getWindows())) {
            attachWindow(window);
        }
    }

    void detach() {
        Window.getWindows().removeListener(windowsListener);
        for (WindowAttachment attachment : new ArrayList<>(windowAttachments.values())) {
            attachment.detachAll();
        }
        windowAttachments.clear();
    }

    private void windowsChanged(ListChangeListener.Change<? extends Window> change) {
        if (plan.state() == RecorderPlan.State.FINISHED) {
            return;
        }
        while (change.next()) {
            if (change.wasRemoved()) {
                for (Window window : change.getRemoved()) {
                    detachWindow(window);
                }
            }
            if (change.wasAdded()) {
                for (Window window : change.getAddedSubList()) {
                    attachWindow(window);
                }
            }
        }
    }

    private void attachWindow(Window window) {
        if (windowAttachments.containsKey(window) || !window.isShowing()) {
            return;
        }
        WindowAttachment attachment = new WindowAttachment(window);
        ChangeListener<Scene> sceneListener = (obs, oldScene, newScene) -> {
            if (plan.state() == RecorderPlan.State.FINISHED) {
                return;
            }
            attachment.detachScene();
            attachment.attachScene(newScene);
        };
        attachment.sceneListener = sceneListener;
        window.sceneProperty().addListener(sceneListener);
        windowAttachments.put(window, attachment);
        attachment.attachScene(window.getScene());
    }

    private void detachWindow(Window window) {
        WindowAttachment attachment = windowAttachments.remove(window);
        if (attachment != null) {
            attachment.detachAll();
        }
    }

    private final class WindowAttachment {
        final Window window;
        ChangeListener<Scene> sceneListener;
        SceneAttachment scene;

        WindowAttachment(Window window) {
            this.window = window;
        }

        void attachScene(Scene newScene) {
            if (newScene == null) {
                return;
            }
            scene = new SceneAttachment(newScene, window instanceof PopupWindow);
            scene.attach();
        }

        void detachScene() {
            if (scene != null) {
                scene.detach();
                scene = null;
            }
        }

        void detachAll() {
            if (sceneListener != null) {
                window.sceneProperty().removeListener(sceneListener);
                sceneListener = null;
            }
            detachScene();
        }
    }

    final class SceneAttachment {
        final Scene scene;
        final boolean popup;
        final List<Runnable> cleanups = new ArrayList<>();
        boolean active = true;

        SceneAttachment(Scene scene, boolean popup) {
            this.scene = scene;
            this.popup = popup;
        }

        void attach() {
            EventHandler<MouseEvent> markMouse = e -> input.beginUserInput();
            for (EventType<MouseEvent> type : List.of(MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED,
                    MouseEvent.MOUSE_CLICKED, MouseEvent.MOUSE_MOVED, MouseEvent.MOUSE_DRAGGED,
                    MouseEvent.DRAG_DETECTED)) {
                scene.addEventFilter(type, markMouse);
                cleanups.add(() -> scene.removeEventFilter(type, markMouse));
            }
            EventHandler<KeyEvent> markKey = e -> input.beginUserInput();
            for (EventType<KeyEvent> type : List.of(KeyEvent.KEY_PRESSED, KeyEvent.KEY_TYPED, KeyEvent.KEY_RELEASED)) {
                scene.addEventFilter(type, markKey);
                cleanups.add(() -> scene.removeEventFilter(type, markKey));
            }
            if (popup) {
                // Popup menus and combo popups: resolve clicked menu entries from the live model and rely on the
                // owner control's listeners for ComboBox/ChoiceBox selection. Do not mirror internal popup nodes.
                EventHandler<MouseEvent> popupClick = input::popupClicked;
                scene.addEventFilter(MouseEvent.MOUSE_CLICKED, popupClick);
                cleanups.add(() -> scene.removeEventFilter(MouseEvent.MOUSE_CLICKED, popupClick));
                return;
            }
            EventHandler<MouseEvent> mouse = e -> input.mouseClicked(e, this);
            scene.addEventFilter(MouseEvent.MOUSE_CLICKED, mouse);
            cleanups.add(() -> scene.removeEventFilter(MouseEvent.MOUSE_CLICKED, mouse));
            EventHandler<MouseEvent> press = e -> input.mousePressed(e);
            scene.addEventFilter(MouseEvent.MOUSE_PRESSED, press);
            cleanups.add(() -> scene.removeEventFilter(MouseEvent.MOUSE_PRESSED, press));
            EventHandler<MouseEvent> release = e -> input.mouseReleased(e, this);
            scene.addEventFilter(MouseEvent.MOUSE_RELEASED, release);
            cleanups.add(() -> scene.removeEventFilter(MouseEvent.MOUSE_RELEASED, release));
            EventHandler<MouseEvent> drag = input::dragDetected;
            scene.addEventFilter(MouseEvent.DRAG_DETECTED, drag);
            cleanups.add(() -> scene.removeEventFilter(MouseEvent.DRAG_DETECTED, drag));
            EventHandler<KeyEvent> key = e -> input.keyPressed(e, scene);
            scene.addEventFilter(KeyEvent.KEY_PRESSED, key);
            cleanups.add(() -> scene.removeEventFilter(KeyEvent.KEY_PRESSED, key));
            ChangeListener<Node> focus = (obs, oldFocus, newFocus) -> input.focusChanged(this, oldFocus, newFocus);
            scene.focusOwnerProperty().addListener(focus);
            cleanups.add(() -> scene.focusOwnerProperty().removeListener(focus));
            if (scene.getRoot() != null) {
                walk(scene.getRoot(), this);
            }
        }

        void detach() {
            if (!active) {
                return;
            }
            active = false;
            input.forget(scene);
            for (int i = cleanups.size() - 1; i >= 0; i--) {
                try {
                    cleanups.get(i).run();
                } catch (RuntimeException ignored) {
                    // keep detaching the rest of the listeners
                }
            }
            cleanups.clear();
        }

        void trackTextInput(TextInputControl field) {
            if (!active || !trackedInputs.add(field)) {
                return;
            }
            text.track(field);
            listen(field.textProperty(), (obs, oldValue, newValue) -> input.textChanged(field, oldValue, newValue));
            cleanups.add(() -> {
                trackedInputs.remove(field);
                text.forget(field);
            });
        }

        void trackSelected(Node node, BooleanProperty property) {
            if (!active || !trackedSelected.add(node)) {
                return;
            }
            ChangeListener<Boolean> listener = (obs, oldValue, newValue) -> input.selectedChanged(node, newValue);
            listen(property, listener);
            cleanups.add(() -> trackedSelected.remove(node));
        }

        <T> void listen(ObservableValue<T> property, ChangeListener<? super T> listener) {
            property.addListener(listener);
            cleanups.add(() -> property.removeListener(listener));
        }
    }

    private void walk(Node node, SceneAttachment attachment) {
        attachNode(node, attachment);
        for (Node child : Selectors.children(node, false)) {
            walk(child, attachment);
        }
    }

    private void attachNode(Node node, SceneAttachment attachment) {
        if (node instanceof TextInputControl) {
            attachment.trackTextInput((TextInputControl) node);
        }
        if (node instanceof CheckBox) {
            attachment.trackSelected(node, ((CheckBox) node).selectedProperty());
        } else if (node instanceof Toggle && node instanceof ButtonBase) {
            attachment.trackSelected(node, ((Toggle) node).selectedProperty());
        } else {
            BooleanProperty selected = Actions.selectedProperty(node);
            if (selected != null) {
                attachment.trackSelected(node, selected);
            }
        }
        if (node instanceof ComboBox || node instanceof ChoiceBox) {
            trackChoice(node, attachment);
        } else if (node instanceof ListView || node instanceof TableView
                || node instanceof TreeTableView || node instanceof TreeView) {
            trackSelectionModel(node, attachment);
        } else if (node instanceof TabPane) {
            trackTabPane((TabPane) node, attachment);
        }
        registerMenus(node, attachment);
    }

    private void trackChoice(Node node, SceneAttachment attachment) {
        if (!trackedChoices.add(node)) {
            return;
        }
        if (node instanceof ComboBox) {
            attachment.listen(((ComboBox<?>) node).valueProperty(), (obs, oldValue, newValue) ->
                    input.choiceChanged(node, newValue));
        } else if (node instanceof ChoiceBox) {
            attachment.listen(((ChoiceBox<?>) node).valueProperty(), (obs, oldValue, newValue) ->
                    input.choiceChanged(node, newValue));
        }
        attachment.cleanups.add(() -> trackedChoices.remove(node));
    }

    private void trackSelectionModel(Node node, SceneAttachment attachment) {
        if (!trackedSelections.add(node)) {
            return;
        }
        MultipleSelectionModel<?> model = SelectionOps.selectionModel(node);
        if (model == null) {
            trackedSelections.remove(node);
            return;
        }
        ObservableList<Integer> indices = model.getSelectedIndices();
        ListChangeListener<Integer> listener = change -> input.selectionChanged(node);
        indices.addListener(listener);
        attachment.cleanups.add(() -> {
            indices.removeListener(listener);
            trackedSelections.remove(node);
        });
    }

    private void trackTabPane(TabPane pane, SceneAttachment attachment) {
        if (!trackedSelections.add(pane)) {
            return;
        }
        attachment.listen(pane.getSelectionModel().selectedItemProperty(), (obs, oldValue, newValue) ->
                input.tabChanged(pane, newValue));
        attachment.cleanups.add(() -> trackedSelections.remove(pane));
    }

    private void registerMenus(Node node, SceneAttachment attachment) {
        if (node instanceof MenuBar) {
            ObservableList<Menu> menus = ((MenuBar) node).getMenus();
            if (trackedMenuBars.add(menus)) {
                ListChangeListener<Menu> menuListener = change -> {
                    while (change.next()) {
                        if (change.wasAdded()) {
                            for (Menu menu : change.getAddedSubList()) {
                                registerMenuItemTree(menu, attachment);
                            }
                        }
                    }
                };
                menus.addListener(menuListener);
                attachment.cleanups.add(() -> {
                    menus.removeListener(menuListener);
                    trackedMenuBars.remove(menus);
                });
            }
            for (Menu menu : menus) {
                registerMenuItemTree(menu, attachment);
            }
        }
        if (node instanceof MenuButton) {
            registerMenuItemList(((MenuButton) node).getItems(), attachment);
        }
        if (node instanceof Control) {
            ContextMenu menu = ((Control) node).getContextMenu();
            if (menu != null) {
                registerMenuItemList(menu.getItems(), attachment);
            }
        }
        if (node instanceof TabPane) {
            for (Tab tab : ((TabPane) node).getTabs()) {
                if (tab.getContextMenu() != null) {
                    registerMenuItemList(tab.getContextMenu().getItems(), attachment);
                }
            }
        }
        if (node instanceof TableView) {
            registerColumnMenus(((TableView<?>) node).getColumns(), attachment);
        } else if (node instanceof TreeTableView) {
            registerColumnMenus(((TreeTableView<?>) node).getColumns(), attachment);
        }
    }

    private void registerColumnMenus(List<? extends TableColumnBase<?, ?>> columns, SceneAttachment attachment) {
        for (TableColumnBase<?, ?> column : columns) {
            if (column.getContextMenu() != null) {
                registerMenuItemList(column.getContextMenu().getItems(), attachment);
            }
            registerColumnMenus(column.getColumns(), attachment);
        }
    }

    private void registerMenuItemList(ObservableList<MenuItem> items, SceneAttachment attachment) {
        if (trackedMenuLists.add(items)) {
            ListChangeListener<MenuItem> listener = change -> {
                while (change.next()) {
                    if (change.wasAdded()) {
                        for (MenuItem item : change.getAddedSubList()) {
                            registerMenuItemTree(item, attachment);
                        }
                    }
                }
            };
            items.addListener(listener);
            attachment.cleanups.add(() -> {
                items.removeListener(listener);
                trackedMenuLists.remove(items);
            });
        }
        for (MenuItem item : items) {
            registerMenuItemTree(item, attachment);
        }
    }

    private void registerMenuItemTree(MenuItem item, SceneAttachment attachment) {
        if (item instanceof Menu) {
            registerMenuItemList(((Menu) item).getItems(), attachment);
            return;
        }
        if (!trackedMenuItems.add(item)) {
            return;
        }
        EventHandler<ActionEvent> handler = event -> input.menuFired(item);
        item.addEventHandler(ActionEvent.ACTION, handler);
        attachment.cleanups.add(() -> {
            item.removeEventHandler(ActionEvent.ACTION, handler);
            trackedMenuItems.remove(item);
        });
    }
}
