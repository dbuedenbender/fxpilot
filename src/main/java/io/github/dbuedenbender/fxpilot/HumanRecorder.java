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
import javafx.beans.property.BooleanProperty;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.event.ActionEvent;
import javafx.event.EventHandler;
import javafx.event.EventType;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ComboBoxBase;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Control;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.ListView;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.MultipleSelectionModel;
import javafx.scene.control.PasswordField;
import javafx.scene.control.RadioButton;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumnBase;
import javafx.scene.control.TableView;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.Toggle;
import javafx.scene.control.Tooltip;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeTableCell;
import javafx.scene.control.TreeTableView;
import javafx.scene.control.TreeView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.PopupWindow;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Records a developer's semantic interactions with the running JavaFX application into the same
 * planVersion=1 replay plan format as the MCP-side recorder. Everything that FxPilot itself causes is
 * ignored via {@link FxThread#isSynthetic()}. State and listeners live on the FX thread.
 */
final class HumanRecorder {

    private enum State { IDLE, RECORDING, PAUSED }

    private static final String SENSITIVE_STYLE_CLASS = "fxpilot-sensitive";

    private State state = State.IDLE;
    private String recordingName;
    private String startedAt;
    private final List<Map<String, Object>> steps = new ArrayList<>();
    private final List<Map<String, Object>> skipped = new ArrayList<>();
    private final List<Map<String, Object>> warnings = new ArrayList<>();
    private final Set<String> secretOrder = new LinkedHashSet<>();
    private final Map<TextInputControl, Map<String, String>> secretNames = new IdentityHashMap<>();
    private final Map<TextInputControl, String> lastValues = new LinkedHashMap<>();
    private final Map<TextInputControl, TextEdit> textEdits = new LinkedHashMap<>();
    private final Set<TextInputControl> trackedInputs = Collections.newSetFromMap(new IdentityHashMap<TextInputControl, Boolean>());
    private final Set<Node> trackedSelected = Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>());
    private final Set<Node> trackedChoices = Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>());
    private final Set<Node> trackedSelections = Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>());
    private final Set<MenuItem> trackedMenuItems = Collections.newSetFromMap(new IdentityHashMap<MenuItem, Boolean>());
    private final Set<ObservableList<MenuItem>> trackedMenuLists =
            Collections.newSetFromMap(new IdentityHashMap<ObservableList<MenuItem>, Boolean>());
    private final Set<ObservableList<Menu>> trackedMenuBars =
            Collections.newSetFromMap(new IdentityHashMap<ObservableList<Menu>, Boolean>());
    private final Map<Window, WindowAttachment> windowAttachments = new IdentityHashMap<>();
    private final ListChangeListener<Window> windowsListener = this::windowsChanged;
    private final Set<Node> pendingSelections = Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>());
    private final Set<Node> clickedCustomNodes = Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>());
    private final Set<MenuItem> suppressedMenuActions = Collections.newSetFromMap(new IdentityHashMap<MenuItem, Boolean>());
    private boolean selectionFlushScheduled;
    private long selectionGeneration;
    private boolean inSelectionFlush;
    private boolean userInputActive;
    private long inputGeneration;
    private boolean suppressClickAfterDrag;
    private Node dragSourceNode;
    private double dragStartSceneX;
    private double dragStartSceneY;
    private boolean dragActive;

    Map<String, Object> start(String name) {
        if (state != State.IDLE) {
            throw conflict("Already recording" + (recordingName == null ? "" : " '" + recordingName + "'")
                    + ". Stop or discard the current recording first.");
        }
        recordingName = name == null || name.isBlank() ? "recording" : name;
        startedAt = Instant.now().toString();
        steps.clear();
        skipped.clear();
        warnings.clear();
        secretOrder.clear();
        secretNames.clear();
        lastValues.clear();
        textEdits.clear();
        pendingSelections.clear();
        clickedCustomNodes.clear();
        suppressedMenuActions.clear();
        selectionGeneration++;
        inputGeneration++;
        selectionFlushScheduled = false;
        userInputActive = false;
        suppressClickAfterDrag = false;
        dragSourceNode = null;
        dragActive = false;
        state = State.RECORDING;
        attachWindows();
        return statusMap();
    }

    Map<String, Object> status() {
        return statusMap();
    }

    Map<String, Object> pause() {
        if (state == State.IDLE) {
            throw conflict("Not recording. Start a recording first.");
        }
        if (state == State.PAUSED) {
            throw conflict("Recording is already paused.");
        }
        flushPendingSelections();
        flushAllTextEdits();
        state = State.PAUSED;
        return statusMap();
    }

    Map<String, Object> resume() {
        if (state == State.IDLE) {
            throw conflict("Not recording. Start a recording first.");
        }
        if (state == State.RECORDING) {
            throw conflict("Recording is not paused.");
        }
        state = State.RECORDING;
        return statusMap();
    }

    Map<String, Object> discard() {
        if (state == State.IDLE) {
            throw conflict("Not recording. Start a recording first.");
        }
        int count = steps.size();
        detachAll();
        resetFields();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "discarded");
        result.put("discardedSteps", count);
        result.put("recording", false);
        return result;
    }

    Map<String, Object> stop() {
        if (state == State.IDLE) {
            throw conflict("Not recording. Start a recording first.");
        }
        flushPendingSelections();
        flushAllTextEdits();
        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("fxpilot", FxPilotServer.version());
        plan.put("planVersion", 1);
        plan.put("name", recordingName);
        plan.put("createdAt", startedAt);
        if (!secretOrder.isEmpty()) {
            plan.put("secrets", new ArrayList<>(secretOrder));
        }
        plan.put("source", "user");
        List<Map<String, Object>> skippedCopy = copySkipped();
        if (!skippedCopy.isEmpty()) {
            plan.put("skipped", skippedCopy);
        }
        List<Map<String, Object>> warningCopy = copyWarnings();
        if (!warningCopy.isEmpty()) {
            plan.put("warnings", warningCopy);
        }
        plan.put("steps", new ArrayList<>(steps));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "stopped");
        result.put("name", recordingName);
        result.put("steps", steps.size());
        if (!secretOrder.isEmpty()) {
            result.put("secrets", new ArrayList<>(secretOrder));
        }
        if (!skippedCopy.isEmpty()) {
            result.put("skipped", skippedCopy);
        }
        if (!warningCopy.isEmpty()) {
            result.put("warnings", warningCopy);
        }
        result.put("plan", plan);
        detachAll();
        resetFields();
        return result;
    }

    /** Called when the endpoint stops: removes all listeners from the still running application. */
    void shutdown() {
        try {
            if (Platform.isFxApplicationThread()) {
                detachAll();
                resetFields();
                return;
            }
            FxThread.query(() -> {
                detachAll();
                resetFields();
                return null;
            });
        } catch (RuntimeException e) {
            // toolkit is already gone; the scenes cannot deliver events any more, only forget the state
            windowAttachments.clear();
            resetFields();
        }
    }

    private Map<String, Object> statusMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        String label = state == State.IDLE ? "idle" : state == State.RECORDING ? "recording" : "paused";
        m.put("status", label);
        m.put("recording", state != State.IDLE);
        m.put("paused", state == State.PAUSED);
        if (state != State.IDLE) {
            m.put("name", recordingName);
            m.put("startedAt", startedAt);
            m.put("steps", steps.size());
            if (!secretOrder.isEmpty()) {
                m.put("secrets", new ArrayList<>(secretOrder));
            }
            if (!skipped.isEmpty()) {
                m.put("skipped", copySkipped());
            }
            if (!warnings.isEmpty()) {
                m.put("warnings", copyWarnings());
            }
        }
        return m;
    }

    private List<Map<String, Object>> copySkipped() {
        return copyEntries(skipped);
    }

    private List<Map<String, Object>> copyWarnings() {
        return copyEntries(warnings);
    }

    private static List<Map<String, Object>> copyEntries(List<Map<String, Object>> entries) {
        List<Map<String, Object>> copy = new ArrayList<>();
        for (Map<String, Object> item : entries) {
            copy.add(new LinkedHashMap<>(item));
        }
        return copy;
    }

    private void resetFields() {
        state = State.IDLE;
        recordingName = null;
        startedAt = null;
        steps.clear();
        skipped.clear();
        warnings.clear();
        secretOrder.clear();
        secretNames.clear();
        lastValues.clear();
        textEdits.clear();
        pendingSelections.clear();
        clickedCustomNodes.clear();
        suppressedMenuActions.clear();
        trackedInputs.clear();
        trackedSelected.clear();
        trackedChoices.clear();
        trackedSelections.clear();
        trackedMenuItems.clear();
        trackedMenuLists.clear();
        trackedMenuBars.clear();
        selectionGeneration++;
        inputGeneration++;
        selectionFlushScheduled = false;
        userInputActive = false;
        suppressClickAfterDrag = false;
        dragSourceNode = null;
        dragActive = false;
    }

    private static FxPilotException conflict(String message) {
        return new FxPilotException(409, Codes.CONFLICT, message);
    }

    // ---------------------------------------------------------------- window and scene binding

    private void attachWindows() {
        Window.getWindows().addListener(windowsListener);
        for (Window window : new ArrayList<>(Window.getWindows())) {
            attachWindow(window);
        }
    }

    private void windowsChanged(ListChangeListener.Change<? extends Window> change) {
        if (state == State.IDLE) {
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
            if (state == State.IDLE) {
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

    private void detachAll() {
        Window.getWindows().removeListener(windowsListener);
        for (WindowAttachment attachment : new ArrayList<>(windowAttachments.values())) {
            attachment.detachAll();
        }
        windowAttachments.clear();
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

    private final class SceneAttachment {
        final Scene scene;
        final boolean popup;
        final List<Runnable> cleanups = new ArrayList<>();
        boolean active = true;

        SceneAttachment(Scene scene, boolean popup) {
            this.scene = scene;
            this.popup = popup;
        }

        void attach() {
            EventHandler<MouseEvent> markMouse = e -> beginUserInput();
            for (EventType<MouseEvent> type : List.of(MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED,
                    MouseEvent.MOUSE_CLICKED, MouseEvent.MOUSE_MOVED, MouseEvent.MOUSE_DRAGGED,
                    MouseEvent.DRAG_DETECTED)) {
                scene.addEventFilter(type, markMouse);
                cleanups.add(() -> scene.removeEventFilter(type, markMouse));
            }
            EventHandler<KeyEvent> markKey = e -> beginUserInput();
            for (EventType<KeyEvent> type : List.of(KeyEvent.KEY_PRESSED, KeyEvent.KEY_TYPED, KeyEvent.KEY_RELEASED)) {
                scene.addEventFilter(type, markKey);
                cleanups.add(() -> scene.removeEventFilter(type, markKey));
            }
            if (popup) {
                // Popup menus and combo popups: resolve clicked menu entries from the live model and rely on the
                // owner control's listeners for ComboBox/ChoiceBox selection. Do not mirror internal popup nodes.
                EventHandler<MouseEvent> popupClick = HumanRecorder.this::handlePopupClick;
                scene.addEventFilter(MouseEvent.MOUSE_CLICKED, popupClick);
                cleanups.add(() -> scene.removeEventFilter(MouseEvent.MOUSE_CLICKED, popupClick));
                return;
            }
            EventHandler<MouseEvent> mouse = e -> handleClick(e, this);
            scene.addEventFilter(MouseEvent.MOUSE_CLICKED, mouse);
            cleanups.add(() -> scene.removeEventFilter(MouseEvent.MOUSE_CLICKED, mouse));
            EventHandler<MouseEvent> press = e -> handleMousePressed(e, this);
            scene.addEventFilter(MouseEvent.MOUSE_PRESSED, press);
            cleanups.add(() -> scene.removeEventFilter(MouseEvent.MOUSE_PRESSED, press));
            EventHandler<MouseEvent> release = e -> handleMouseReleased(e, this);
            scene.addEventFilter(MouseEvent.MOUSE_RELEASED, release);
            cleanups.add(() -> scene.removeEventFilter(MouseEvent.MOUSE_RELEASED, release));
            EventHandler<MouseEvent> drag = e -> handleDragDetected(e);
            scene.addEventFilter(MouseEvent.DRAG_DETECTED, drag);
            cleanups.add(() -> scene.removeEventFilter(MouseEvent.DRAG_DETECTED, drag));
            EventHandler<KeyEvent> key = e -> handleKey(e, this);
            scene.addEventFilter(KeyEvent.KEY_PRESSED, key);
            cleanups.add(() -> scene.removeEventFilter(KeyEvent.KEY_PRESSED, key));
            ChangeListener<Node> focus = (obs, oldFocus, newFocus) -> handleFocusChange(this, oldFocus, newFocus);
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
            for (int i = cleanups.size() - 1; i >= 0; i--) {
                try {
                    cleanups.get(i).run();
                } catch (RuntimeException ignored) {
                    // keep detaching the rest of the listeners
                }
            }
            cleanups.clear();
        }

        void trackTextInput(TextInputControl input) {
            if (!active || !trackedInputs.add(input)) {
                return;
            }
            lastValues.put(input, safe(input.getText()));
            ChangeListener<String> listener = (obs, oldValue, newValue) -> textChanged(input, oldValue, newValue);
            input.textProperty().addListener(listener);
            cleanups.add(() -> {
                input.textProperty().removeListener(listener);
                trackedInputs.remove(input);
                lastValues.remove(input);
                textEdits.remove(input);
            });
        }

        <T> void listen(ObservableValue<T> property, ChangeListener<? super T> listener) {
            property.addListener(listener);
            cleanups.add(() -> property.removeListener(listener));
        }
    }

    /**
     * Marks the start of a user mouse/key dispatch. The flag stays set until a later event-loop turn
     * (FIFO Platform.runLater), so synchronous side effects of the dispatch are attributed to the user
     * while later asynchronous updates, timelines and background tasks are not.
     */
    private void beginUserInput() {
        if (state == State.IDLE || FxThread.isSynthetic()) {
            return;
        }
        userInputActive = true;
        long generation = ++inputGeneration;
        Platform.runLater(() -> {
            if (inputGeneration == generation) {
                userInputActive = false;
            }
        });
    }

    private boolean isUserInputActive() {
        return userInputActive && !FxThread.isSynthetic();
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
            trackSelected(node, ((CheckBox) node).selectedProperty(), attachment);
        } else if (node instanceof Toggle && node instanceof ButtonBase) {
            trackSelected(node, ((Toggle) node).selectedProperty(), attachment);
        } else {
            BooleanProperty selected = Actions.selectedProperty(node);
            if (selected != null) {
                trackSelected(node, selected, attachment);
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

    private void trackSelected(Node node, BooleanProperty property, SceneAttachment attachment) {
        if (!trackedSelected.add(node)) {
            return;
        }
        ChangeListener<Boolean> listener = (obs, oldValue, newValue) -> selectedChanged(node, newValue);
        attachment.listen(property, listener);
        attachment.cleanups.add(() -> trackedSelected.remove(node));
    }

    private void trackChoice(Node node, SceneAttachment attachment) {
        if (!trackedChoices.add(node)) {
            return;
        }
        if (node instanceof ComboBox) {
            attachment.listen(((ComboBox<?>) node).valueProperty(), (obs, oldValue, newValue) ->
                    choiceChanged(node, newValue));
        } else if (node instanceof ChoiceBox) {
            attachment.listen(((ChoiceBox<?>) node).valueProperty(), (obs, oldValue, newValue) ->
                    choiceChanged(node, newValue));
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
        ListChangeListener<Integer> listener = change -> selectionIndicesChanged(node);
        indices.addListener(listener);
        attachment.cleanups.add(() -> {
            indices.removeListener(listener);
            trackedSelections.remove(node);
        });
    }

    private void selectionIndicesChanged(Node node) {
        if (state != State.RECORDING || !isUserInputActive()) {
            return;
        }
        pendingSelections.add(node);
        if (selectionFlushScheduled) {
            return;
        }
        selectionFlushScheduled = true;
        long generation = ++selectionGeneration;
        Platform.runLater(() -> {
            if (selectionGeneration == generation) {
                flushPendingSelections();
            }
        });
    }

    private void flushPendingSelections() {
        if (inSelectionFlush || pendingSelections.isEmpty()) {
            selectionFlushScheduled = false;
            return;
        }
        selectionFlushScheduled = false;
        selectionGeneration++;
        List<Node> nodes = new ArrayList<>(pendingSelections);
        pendingSelections.clear();
        inSelectionFlush = true;
        try {
            for (Node node : nodes) {
                recordSelectionStep(node);
            }
        } finally {
            inSelectionFlush = false;
        }
    }

    private void trackTabPane(TabPane pane, SceneAttachment attachment) {
        if (!trackedSelections.add(pane)) {
            return;
        }
        attachment.listen(pane.getSelectionModel().selectedItemProperty(), (obs, oldValue, newValue) ->
                tabSelectionChanged(pane, newValue));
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
        EventHandler<ActionEvent> handler = event -> {
            if (suppressedMenuActions.remove(item)) {
                return;
            }
            menuAction(item);
        };
        item.addEventHandler(ActionEvent.ACTION, handler);
        attachment.cleanups.add(() -> {
            item.removeEventHandler(ActionEvent.ACTION, handler);
            trackedMenuItems.remove(item);
        });
    }

    // ---------------------------------------------------------------- text input recording

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private void textChanged(TextInputControl input, String oldValue, String newValue) {
        String value = safe(newValue);
        Scene scene = input.getScene();
        SceneAttachment attachment = scene == null ? null : attachmentFor(scene);
        if (attachment != null && state != State.IDLE) {
            attachment.trackTextInput(input);
        }
        if (state != State.RECORDING || !isUserInputActive()) {
            lastValues.put(input, value);
            textEdits.remove(input);
            return;
        }
        TextEdit edit = textEdits.get(input);
        if (edit == null) {
            String baseline = lastValues.containsKey(input) ? lastValues.get(input) : safe(oldValue);
            edit = new TextEdit(safe(baseline), value);
            CellLocation location = cellLocationOf(input);
            if (location != null) {
                edit.cell = location;
                edit.cellRowArg = safeTableRowArg(location.table, location.row);
            }
            textEdits.put(input, edit);
        } else {
            edit.current = value;
        }
        lastValues.put(input, value);
    }

    private SceneAttachment attachmentFor(Scene scene) {
        for (WindowAttachment attachment : windowAttachments.values()) {
            if (attachment.scene != null && attachment.scene.scene == scene) {
                return attachment.scene;
            }
        }
        return null;
    }

    private void handleFocusChange(SceneAttachment attachment, Node oldFocus, Node newFocus) {
        if (state == State.IDLE) {
            return;
        }
        if (newFocus instanceof TextInputControl) {
            attachment.trackTextInput((TextInputControl) newFocus);
        }
        if (state != State.RECORDING || !isUserInputActive()) {
            return;
        }
        if (oldFocus instanceof TextInputControl && textEdits.containsKey(oldFocus)) {
            flushText((TextInputControl) oldFocus, "focus");
        }
    }

    private void handleKey(KeyEvent event, SceneAttachment attachment) {
        if (state != State.RECORDING || !isUserInputActive()) {
            return;
        }
        KeyCode code = event.getCode();
        if (code == null || code == KeyCode.UNDEFINED || code.isModifierKey()) {
            return;
        }
        boolean shortcut = event.isControlDown() || event.isAltDown() || event.isMetaDown();
        Node focus = attachment.scene.getFocusOwner();
        if (focus instanceof TextInputControl) {
            TextInputControl input = (TextInputControl) focus;
            if (code == KeyCode.ENTER && textEdits.containsKey(input)) {
                flushText(input, "enter");
                return;
            }
            if (code == KeyCode.ESCAPE && textEdits.containsKey(input)) {
                textEdits.remove(input);
                recordKeyEvent(event);
                return;
            }
            if (code == KeyCode.BACK_SPACE || code == KeyCode.DELETE) {
                return; // text editing, captured by the coalesced text edit
            }
            if (!shortcut && isPlainCharacterKey(code, event)) {
                return;
            }
            if (code == KeyCode.TAB && textEdits.containsKey(input)) {
                if (!event.isShiftDown() && !shortcut) {
                    flushText(input, "tab");
                } else {
                    flushText(input, "focus");
                    recordKeyEvent(event);
                }
                return;
            }
            if (textEdits.containsKey(input)) {
                flushText(input, "focus");
            }
            recordKeyEvent(event);
            return;
        }
        if (shortcut) {
            recordKeyEvent(event);
            return;
        }
        if (code == KeyCode.SPACE) {
            recordKeyEvent(event);
            return;
        }
        if (isPlainCharacterKey(code, event) || !isSpecialKey(code)) {
            return;
        }
        recordKeyEvent(event);
    }

    private static boolean isPlainCharacterKey(KeyCode code, KeyEvent event) {
        if (code == KeyCode.SPACE) {
            return true;
        }
        if (code.isLetterKey() || code.isDigitKey() || code.isKeypadKey()) {
            return true;
        }
        if (isSpecialKey(code)) {
            return false;
        }
        String text = event.getText();
        return text != null && text.length() == 1 && !Character.isISOControl(text.charAt(0));
    }

    private static boolean isSpecialKey(KeyCode code) {
        if (code.isFunctionKey() || code.isNavigationKey() || code.isMediaKey()) {
            return true;
        }
        switch (code) {
            case ENTER:
            case ESCAPE:
            case TAB:
            case BACK_SPACE:
            case DELETE:
            case INSERT:
            case UP:
            case DOWN:
            case LEFT:
            case RIGHT:
            case HOME:
            case END:
            case PAGE_UP:
            case PAGE_DOWN:
            case CONTEXT_MENU:
            case PRINTSCREEN:
            case PAUSE:
            case HELP:
                return true;
            default:
                return false;
        }
    }

    private void recordKeyEvent(KeyEvent event) {
        if (state != State.RECORDING || !isUserInputActive()) {
            return;
        }
        KeyCode code = event.getCode();
        if (code == null || code == KeyCode.UNDEFINED || code.isModifierKey()) {
            return;
        }
        if (matchesMenuAccelerator(event)) {
            return; // the MenuItem ActionEvent handler records the semantic fx_menu/fx_context_menu step
        }
        boolean control = event.isControlDown();
        boolean shift = event.isShiftDown();
        boolean alt = event.isAltDown();
        boolean meta = event.isMetaDown();
        Map<String, Object> args = new LinkedHashMap<>();
        if (control || alt || meta) {
            List<String> parts = new ArrayList<>();
            if (control) {
                parts.add("CTRL");
            }
            if (shift) {
                parts.add("SHIFT");
            }
            if (alt) {
                parts.add("ALT");
            }
            if (meta) {
                parts.add("META");
            }
            parts.add(code.name());
            args.put("keys", String.join("+", parts));
            emitStep("fx_hotkey", args);
        } else {
            args.put("key", code.name());
            if (shift) {
                args.put("modifiers", "SHIFT");
            }
            emitStep("fx_press_key", args);
        }
    }

    private boolean matchesMenuAccelerator(KeyEvent event) {
        for (Window window : Selectors.windows()) {
            if (window.getScene() != null && window.getScene().getRoot() != null
                    && hasMatchingAccelerator(window.getScene().getRoot(), event)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasMatchingAccelerator(Node node, KeyEvent event) {
        if (node instanceof MenuBar) {
            for (Menu menu : ((MenuBar) node).getMenus()) {
                if (itemsMatchAccelerator(menu.getItems(), event)) {
                    return true;
                }
            }
        }
        if (node instanceof MenuButton && itemsMatchAccelerator(((MenuButton) node).getItems(), event)) {
            return true;
        }
        if (node instanceof Control && ((Control) node).getContextMenu() != null
                && itemsMatchAccelerator(((Control) node).getContextMenu().getItems(), event)) {
            return true;
        }
        if (node instanceof TabPane) {
            for (Tab tab : ((TabPane) node).getTabs()) {
                if (tab.getContextMenu() != null && itemsMatchAccelerator(tab.getContextMenu().getItems(), event)) {
                    return true;
                }
            }
        }
        if (node instanceof TableView && columnsMatchAccelerator(((TableView<?>) node).getColumns(), event)) {
            return true;
        }
        if (node instanceof TreeTableView
                && columnsMatchAccelerator(((TreeTableView<?>) node).getColumns(), event)) {
            return true;
        }
        for (Node child : Selectors.children(node, false)) {
            if (hasMatchingAccelerator(child, event)) {
                return true;
            }
        }
        return false;
    }

    private static boolean columnsMatchAccelerator(List<? extends TableColumnBase<?, ?>> columns, KeyEvent event) {
        for (TableColumnBase<?, ?> column : columns) {
            if (column.getContextMenu() != null && itemsMatchAccelerator(column.getContextMenu().getItems(), event)) {
                return true;
            }
            if (columnsMatchAccelerator(column.getColumns(), event)) {
                return true;
            }
        }
        return false;
    }

    private static boolean itemsMatchAccelerator(List<MenuItem> items, KeyEvent event) {
        for (MenuItem item : items) {
            if (item.getAccelerator() != null && !item.isDisable() && item.getAccelerator().match(event)) {
                return true;
            }
            if (item instanceof Menu && itemsMatchAccelerator(((Menu) item).getItems(), event)) {
                return true;
            }
        }
        return false;
    }

    private void flushAllTextEdits() {
        flushTextEditsExcept(null);
    }

    private void flushTextEditsExcept(TextInputControl keep) {
        for (TextInputControl input : new ArrayList<>(textEdits.keySet())) {
            if (input != keep) {
                flushText(input, "focus");
            }
        }
    }

    private void flushText(TextInputControl input, String commit) {
        TextEdit edit = textEdits.remove(input);
        if (edit == null) {
            return;
        }
        String current = safe(edit.current);
        if (current.equals(edit.baseline)) {
            return;
        }
        if (edit.cell != null) {
            flushTableCellText(input, edit, current);
            return;
        }
        String selector = resolveSelector(input);
        if (selector == null) {
            skip("text", "no stable selector could be resolved", Selectors.typeName(input));
            return;
        }
        if (denied("text", selector, input)) {
            return;
        }
        boolean sensitive = isSensitive(input);
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", selector);
        if (sensitive && !current.isEmpty()) {
            args.put("text", "${" + secretVariable(input, current, input instanceof PasswordField) + "}");
            args.put("sensitive", true);
        } else {
            args.put("text", current);
        }
        args.put("commit", commit);
        emitStep("fx_set_text", args);
    }

    private void flushTableCellText(TextInputControl input, TextEdit edit, String current) {
        CellLocation location = edit.cell;
        String selector = resolveSelector(location.table);
        if (selector == null) {
            skip("table", "no stable selector for the table of the edited cell", Selectors.typeName(location.table));
            return;
        }
        if (denied("table", selector, location.table)) {
            return;
        }
        Object row = edit.cellRowArg != null ? edit.cellRowArg : safeTableRowArg(location.table, location.row);
        if (row == null) {
            row = Integer.valueOf(location.row);
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", selector);
        args.put("action", "cellSet");
        args.put("row", row);
        args.put("column", location.column);
        if (isSensitive(input) && !current.isEmpty()) {
            args.put("value", "${" + secretVariable(input, current, input instanceof PasswordField) + "}");
            args.put("sensitive", true);
        } else {
            args.put("value", current);
        }
        emitStep("fx_table", args);
    }

    private boolean isSensitive(TextInputControl input) {
        if (input instanceof PasswordField) {
            return true;
        }
        for (Node n = input; n != null; n = n.getParent()) {
            Object marked = n.getProperties().get("fxpilot.sensitive");
            if (Boolean.TRUE.equals(marked) || marked instanceof String
                    && ("true".equalsIgnoreCase(((String) marked).trim()) || "1".equals(((String) marked).trim()))) {
                return true;
            }
            if (n.getStyleClass().contains(SENSITIVE_STYLE_CLASS)) {
                return true;
            }
        }
        String id = input.getId();
        if (id != null) {
            String lower = id.toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("password") || lower.contains("secret") || lower.contains("token")
                    || lower.contains("passwd") || lower.contains("credential")
                    || lower.startsWith("pin") || lower.endsWith("pin")) {
                return true;
            }
        }
        return false;
    }

    private String secretVariable(TextInputControl field, String text, boolean passwordField) {
        Map<String, String> byText = secretNames.get(field);
        if (byText == null) {
            byText = new LinkedHashMap<>();
            secretNames.put(field, byText);
        }
        String known = byText.get(text);
        if (known != null) {
            return known;
        }
        String id = field.getId();
        String base = passwordField && id != null && id.matches("[A-Za-z0-9_.-]+") ? id : "password";
        String name = base;
        for (int n = 2; secretOrder.contains(name); n++) {
            name = base + n;
        }
        byText.put(text, name);
        secretOrder.add(name);
        return name;
    }

    // ---------------------------------------------------------------- clicks, toggles, tables

    private void handleClick(MouseEvent event, SceneAttachment attachment) {
        if (state != State.RECORDING || FxThread.isSynthetic()) {
            return;
        }
        if (event.getButton() != MouseButton.PRIMARY) {
            return;
        }
        if (suppressClickAfterDrag) {
            suppressClickAfterDrag = false;
            return;
        }
        Object source = event.getTarget();
        if (!(source instanceof Node)) {
            return;
        }
        Node current = (Node) source;
        while (current != null) {
            if (current instanceof Canvas) {
                handleCanvasClick((Canvas) current, event);
                return;
            }
            if (isWebView(current)) {
                handleWebViewClick(current, event);
                return;
            }
            if (current instanceof TextInputControl) {
                flushTextEditsExcept((TextInputControl) current);
                attachment.trackTextInput((TextInputControl) current);
                return;
            }
            if (current instanceof ButtonBase) {
                if (current instanceof MenuButton) {
                    return;
                }
                if (current instanceof Toggle || current instanceof CheckBox) {
                    if (current instanceof CheckBox) {
                        trackSelected(current, ((CheckBox) current).selectedProperty(), attachment);
                    } else {
                        trackSelected(current, ((Toggle) current).selectedProperty(), attachment);
                    }
                    return;
                }
                recordButtonClick(current, event);
                return;
            }
            if (current instanceof TableCell || current instanceof TreeTableCell) {
                handleTableCellClick(current, event);
                return;
            }
            if (current instanceof ComboBoxBase || current instanceof ChoiceBox || current instanceof ListView
                    || current instanceof TableView || current instanceof TreeTableView || current instanceof TreeView
                    || current instanceof TabPane || current instanceof MenuBar) {
                return;
            }
            if (isCustomActionable(current)) {
                recordCustomClick(current, event);
                return;
            }
            current = current.getParent();
        }
    }

    private static boolean isCustomActionable(Node node) {
        if (node.getOnMouseClicked() != null || node.getOnMousePressed() != null
                || node.getOnMouseReleased() != null || node.getOnMouseDragged() != null) {
            return true;
        }
        if (Actions.selectedProperty(node) != null) {
            return true;
        }
        String className = node.getClass().getName();
        if (!className.startsWith("javafx.") && !className.startsWith("com.sun.")) {
            return true;
        }
        return hasRegisteredMouseHandler(node);
    }

    /**
     * Best-effort detection of handlers added with addEventHandler (no public getter exists). Falls back
     * to false if the JavaFX internals are not accessible, in which case onMouse* properties and custom
     * node classes still count.
     */
    private static boolean hasRegisteredMouseHandler(Node node) {
        try {
            Field dispatcherField = Node.class.getDeclaredField("internalEventDispatcher");
            dispatcherField.setAccessible(true);
            Object dispatcher = dispatcherField.get(node);
            if (dispatcher == null) {
                return false;
            }
            Method managerGetter = dispatcher.getClass().getMethod("getEventHandlerManager");
            Object manager = managerGetter.invoke(dispatcher);
            Field mapField = manager.getClass().getDeclaredField("eventHandlerMap");
            mapField.setAccessible(true);
            Object map = mapField.get(manager);
            if (!(map instanceof Map)) {
                return false;
            }
            Map<?, ?> handlers = (Map<?, ?>) map;
            return handlers.containsKey(MouseEvent.MOUSE_CLICKED)
                    || handlers.containsKey(MouseEvent.MOUSE_PRESSED)
                    || handlers.containsKey(MouseEvent.MOUSE_RELEASED);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    private void recordCustomClick(Node node, MouseEvent event) {
        flushAllTextEdits();
        String selector = resolveSelector(node);
        if (selector == null) {
            skip("click", "no stable selector could be resolved", Selectors.typeName(node));
            return;
        }
        if (denied("click", selector, node)) {
            return;
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", selector);
        args.put("mode", "mouse");
        if (event.getClickCount() > 1) {
            args.put("clicks", event.getClickCount());
        }
        String modifiers = modifiers(event.isShiftDown(), event.isControlDown(), event.isAltDown(), event.isMetaDown());
        if (!modifiers.isEmpty()) {
            args.put("modifiers", modifiers);
        }
        clickedCustomNodes.add(node);
        Platform.runLater(() -> clickedCustomNodes.remove(node));
        emitStep("fx_click", args);
    }

    private void handleCanvasClick(Canvas canvas, MouseEvent event) {
        flushAllTextEdits();
        String selector = resolveSelector(canvas);
        if (selector == null) {
            skip("click", "no stable selector could be resolved", Selectors.typeName(canvas));
            return;
        }
        if (denied("click", selector, canvas)) {
            return;
        }
        Point2D local = localPoint(canvas, event);
        if (local == null) {
            skip("click", "Canvas click coordinates could not be resolved", selector);
            return;
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", selector);
        args.put("action", "click");
        args.put("x", roundCoordinate(local.getX()));
        args.put("y", roundCoordinate(local.getY()));
        emitStep("fx_canvas", args);
    }

    private static boolean isWebView(Node node) {
        return node != null && "javafx.scene.web.WebView".equals(node.getClass().getName());
    }

    private void handleWebViewClick(Node webView, MouseEvent event) {
        flushAllTextEdits();
        String selector = resolveSelector(webView);
        if (selector == null) {
            skip("click", "no stable selector could be resolved", Selectors.typeName(webView));
            return;
        }
        if (denied("click", selector, webView)) {
            return;
        }
        Point2D local = localPoint(webView, event);
        if (local == null) {
            skip("click", "WebView click coordinates could not be resolved", selector);
            return;
        }
        double x = roundCoordinate(local.getX());
        double y = roundCoordinate(local.getY());
        Object engine = Reflect.invokeOptional(webView, "getEngine");
        if (engine == null || engine == Reflect.NoValue.INSTANCE) {
            skip("click", "WebView engine is not available", selector);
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
            emitStep("fx_web", args);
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
        emitStep("fx_web", args);
        warn("web", "semantic DOM selector unavailable; recorded relative viewport coordinates", selector);
    }

    private static Point2D localPoint(Node node, MouseEvent event) {
        Point2D local = node.sceneToLocal(event.getSceneX(), event.getSceneY());
        if (local != null && Double.isFinite(local.getX()) && Double.isFinite(local.getY())
                && node.getBoundsInLocal().contains(local)) {
            return local;
        }
        Point2D direct = new Point2D(event.getX(), event.getY());
        if (Double.isFinite(direct.getX()) && Double.isFinite(direct.getY())
                && node.getBoundsInLocal().contains(direct)) {
            return direct;
        }
        return local != null && Double.isFinite(local.getX()) && Double.isFinite(local.getY()) ? local : null;
    }

    private static double roundCoordinate(double value) {
        double rounded = Math.round(value * 100.0) / 100.0;
        return rounded == 0 ? 0 : rounded;
    }

    private void recordButtonClick(Node node, MouseEvent event) {
        flushAllTextEdits();
        String selector = resolveSelector(node);
        if (selector == null) {
            skip("click", "no stable selector could be resolved", Selectors.typeName(node));
            return;
        }
        if (denied("click", selector, node)) {
            return;
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", selector);
        if (event.getClickCount() > 1) {
            args.put("clicks", event.getClickCount());
        }
        String modifiers = modifiers(event.isShiftDown(), event.isControlDown(), event.isAltDown(), event.isMetaDown());
        if (!modifiers.isEmpty()) {
            args.put("modifiers", modifiers);
        }
        emitStep("fx_click", args);
    }

    private static String modifiers(boolean shift, boolean control, boolean alt, boolean meta) {
        List<String> parts = new ArrayList<>();
        if (control) {
            parts.add("CTRL");
        }
        if (shift) {
            parts.add("SHIFT");
        }
        if (alt) {
            parts.add("ALT");
        }
        if (meta) {
            parts.add("META");
        }
        return String.join(",", parts);
    }

    private void handleTableCellClick(Node cellNode, MouseEvent event) {
        if (event.getClickCount() < 2) {
            return; // a single click changes the selection, which the selection model listener records
        }
        flushAllTextEdits();
        CellLocation location = cellLocationOf(cellNode);
        if (location == null) {
            skip("table", "table cell has no row or column", Selectors.typeName(cellNode));
            return;
        }
        String selector = resolveSelector(location.table);
        if (selector == null) {
            skip("table", "no stable selector for the table", Selectors.typeName(location.table));
            return;
        }
        if (denied("table", selector, cellNode)) {
            return;
        }
        Object row = safeTableRowArg(location.table, location.row);
        if (row == null) {
            row = Integer.valueOf(location.row);
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", selector);
        args.put("action", "click");
        args.put("row", row);
        args.put("column", location.column);
        args.put("clicks", 2);
        emitStep("fx_table", args);
    }

    private void selectedChanged(Node node, Boolean selected) {
        if (state != State.RECORDING || !isUserInputActive() || clickedCustomNodes.contains(node)) {
            return;
        }
        boolean checked = Boolean.TRUE.equals(selected);
        if (node instanceof RadioButton) {
            RadioButton radio = (RadioButton) node;
            if (!checked && radio.getToggleGroup() != null) {
                return; // the newly selected radio button in the group records the change
            }
        }
        flushAllTextEdits();
        String selector = resolveSelector(node);
        if (selector == null) {
            skip("toggle", "no stable selector could be resolved", Selectors.typeName(node));
            return;
        }
        if (denied("toggle", selector, node)) {
            return;
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", selector);
        args.put("checked", checked);
        emitStep("fx_set_checked", args);
    }

    private void handleMousePressed(MouseEvent event, SceneAttachment attachment) {
        dragActive = false;
        dragSourceNode = null;
        if (state != State.RECORDING || FxThread.isSynthetic() || event.getButton() != MouseButton.PRIMARY) {
            return;
        }
        Object target = event.getTarget();
        if (!(target instanceof Node)) {
            return;
        }
        Node source = (Node) target;
        for (Node n = source; n != null; n = n.getParent()) {
            if (n instanceof TextInputControl) {
                return; // dragging text selection inside an editor is not a drag-and-drop action
            }
        }
        dragSourceNode = source;
        dragStartSceneX = event.getSceneX();
        dragStartSceneY = event.getSceneY();
    }

    private void handleDragDetected(MouseEvent event) {
        if (state != State.RECORDING || FxThread.isSynthetic() || dragSourceNode == null) {
            return;
        }
        dragActive = true;
    }

    private void handleMouseReleased(MouseEvent event, SceneAttachment attachment) {
        if (!dragActive) {
            return;
        }
        dragActive = false;
        Node source = dragSourceNode;
        dragSourceNode = null;
        if (state != State.RECORDING || FxThread.isSynthetic() || source == null) {
            return;
        }
        recordDrag(source, event);
        suppressClickAfterDrag = true;
        Platform.runLater(() -> suppressClickAfterDrag = false);
    }

    private void recordDrag(Node source, MouseEvent release) {
        Object targetObj = release.getTarget();
        Node target = targetObj instanceof Node ? (Node) targetObj : null;
        if (target == null || target == source) {
            Scene scene = source.getScene();
            if (scene != null && scene.getRoot() != null) {
                Node hit = DenyList.nodeAt(scene.getRoot(), release.getSceneX(), release.getSceneY());
                Node semantic = semanticDragTarget(hit);
                if (semantic != null && semantic != source) {
                    target = semantic;
                }
            }
        }
        if (target == null) {
            target = source;
        }
        boolean coordinate = source == target || source instanceof Canvas || isWebView(source)
                || target instanceof Canvas || isWebView(target);
        if (coordinate) {
            recordCoordinateDrag(source, target, release);
            return;
        }
        String sourceSelector = resolveSelector(source);
        String targetSelector = resolveSelector(target);
        if (sourceSelector == null || targetSelector == null) {
            skip("drag", "no stable selector for the drag source or target",
                    sourceSelector == null ? Selectors.typeName(source) : Selectors.typeName(target));
            return;
        }
        if (denied("drag", sourceSelector, source) || denied("drag", targetSelector, target)) {
            return;
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", sourceSelector);
        args.put("target", targetSelector);
        emitStep("fx_drag", args);
    }

    private static Node semanticDragTarget(Node hit) {
        for (Node n = hit; n != null; n = n.getParent()) {
            if (n.getOnDragDetected() != null || n.getOnMouseDragged() != null || n.getOnMouseReleased() != null
                    || n.getOnDragOver() != null || n.getOnDragDropped() != null || n.getId() != null
                    || n instanceof Control) {
                return n;
            }
        }
        return hit;
    }

    private void recordCoordinateDrag(Node source, Node target, MouseEvent release) {
        Scene scene = source.getScene() != null ? source.getScene() : target.getScene();
        Window window = scene == null ? null : scene.getWindow();
        if (window == null) {
            skip("drag", "drag window could not be resolved", Selectors.typeName(source));
            return;
        }
        String sourceSelector = resolveSelector(source);
        if (sourceSelector != null && denied("drag", sourceSelector, source)) {
            return;
        }
        String targetSelector = resolveSelector(target);
        if (targetSelector != null && target != source && denied("drag", targetSelector, target)) {
            return;
        }
        String windowRef = windowRef(window);
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("window", windowRef);
        args.put("x1", roundCoordinate(dragStartSceneX));
        args.put("y1", roundCoordinate(dragStartSceneY));
        args.put("x2", roundCoordinate(release.getSceneX()));
        args.put("y2", roundCoordinate(release.getSceneY()));
        emitStep("fx_robot_drag", args);
        warn("drag", "coordinate-based drag is layout/DPI-sensitive; recorded scene coordinates relative to the window",
                windowRef);
    }

    private static String windowRef(Window window) {
        if (window instanceof Stage) {
            String title = ((Stage) window).getTitle();
            if (title != null && !title.isBlank()) {
                return "title:" + title;
            }
        }
        int index = Selectors.windows().indexOf(window);
        return String.valueOf(Math.max(0, index));
    }

    private static final class CellLocation {
        final Node table;
        final int row;
        final String column;

        CellLocation(Node table, int row, String column) {
            this.table = table;
            this.row = row;
            this.column = column;
        }
    }

    private CellLocation cellLocationOf(Node node) {
        for (Node current = node; current != null; current = current.getParent()) {
            if (current instanceof TableCell) {
                TableCell<?, ?> cell = (TableCell<?, ?>) current;
                Node table = cell.getTableView();
                if (table != null && cell.getIndex() >= 0 && cell.getTableColumn() != null) {
                    return new CellLocation(table, cell.getIndex(), columnName(cell.getTableColumn()));
                }
            } else if (current instanceof TreeTableCell) {
                TreeTableCell<?, ?> cell = (TreeTableCell<?, ?>) current;
                Node table = cell.getTreeTableView();
                if (table != null && cell.getIndex() >= 0 && cell.getTableColumn() != null) {
                    return new CellLocation(table, cell.getIndex(), columnName(cell.getTableColumn()));
                }
            }
        }
        return null;
    }

    private static String columnName(TableColumnBase<?, ?> column) {
        String text = column.getText();
        return text == null || text.isBlank() ? "0" : text;
    }

    private Object safeTableRowArg(Node table, int row) {
        try {
            return tableRowArg(table, row);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Content condition "Column=Value" when a cell uniquely identifies the row, else the row index. It uses the model
     * values: they cost no rendering (a click must not wait for the cell factories of a large table), and a replay
     * compares model values first, so the condition finds the same row.
     */
    private Object tableRowArg(Node table, int row) {
        TableGrid.Grid grid = TableGrid.grid(table);
        List<String> columns = grid.columns();
        List<String> cells = grid.raws(row);
        for (int i = 0; i < columns.size() && i < cells.size(); i++) {
            String column = columns.get(i);
            String value = safe(cells.get(i)).trim();
            if (column == null || column.isBlank() || value.isEmpty()
                    || column.contains(";") || column.contains("=") || value.contains(";")) {
                continue;
            }
            int matches = 0;
            for (int r = 0; r < grid.rowCount(); r++) {
                if (safe(grid.raw(r, i)).trim().equals(value)) {
                    matches++;
                }
            }
            if (matches == 1) {
                return column + "=" + value;
            }
        }
        List<String> conditions = new ArrayList<>();
        boolean allSafe = !columns.isEmpty() && columns.size() == cells.size();
        for (int i = 0; allSafe && i < columns.size(); i++) {
            String column = columns.get(i);
            String value = safe(cells.get(i)).trim();
            if (column == null || column.isBlank() || column.contains(";") || column.contains("=")) {
                allSafe = false;
            } else if (!value.isEmpty() && !value.contains(";")) {
                conditions.add(column + "=" + value);
            }
        }
        if (allSafe && !conditions.isEmpty()) {
            int matches = 0;
            for (int r = 0; r < grid.rowCount(); r++) {
                if (matchesConditions(grid, r, conditions)) {
                    matches++;
                }
            }
            if (matches == 1) {
                return String.join(";", conditions);
            }
        }
        return Integer.valueOf(row);
    }

    private static boolean matchesConditions(TableGrid.Grid grid, int row, List<String> conditions) {
        List<String> columns = grid.columns();
        for (String condition : conditions) {
            int eq = condition.indexOf('=');
            int columnIndex = columns.indexOf(condition.substring(0, eq));
            if (columnIndex < 0 || !safe(grid.raw(row, columnIndex)).trim()
                    .equals(condition.substring(eq + 1))) {
                return false;
            }
        }
        return true;
    }

    private void recordSelectionStep(Node node) {
        if (state != State.RECORDING) {
            return;
        }
        flushAllTextEdits();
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
        String selector = resolveSelector(node);
        if (selector == null) {
            skip("selection", "no stable selector could be resolved", Selectors.typeName(node));
            return;
        }
        if (denied("selection", selector, node)) {
            return;
        }
        if (indices.isEmpty()) {
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("selector", selector);
            args.put("action", "clear");
            emitStep("fx_selection", args);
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
            emitStep("fx_selection", args);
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
            if (!text.isEmpty() && isUnique(list.getItems(), text)) {
                args.put("value", text);
            } else {
                args.put("index", row);
            }
            emitStep("fx_select", args);
        } else if (node instanceof TreeView) {
            TreeView<?> tree = (TreeView<?>) node;
            if (row >= tree.getExpandedItemCount()) {
                return;
            }
            TreeItem<?> item = tree.getTreeItem(row);
            String text = TableInfo.treeItemText(item);
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("selector", selector);
            if (text != null && !text.isBlank() && countTreeText(tree, text) == 1) {
                args.put("value", text);
            } else {
                args.put("index", row);
            }
            emitStep("fx_select", args);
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
            args.put("row", tableRowArg(node, row));
            emitStep("fx_table", args);
        }
    }

    private static int countTreeText(TreeView<?> tree, String text) {
        if (tree.getRoot() == null) {
            return 0;
        }
        int count = tree.isShowRoot() && text.equals(TableInfo.treeItemText(tree.getRoot())) ? 1 : 0;
        for (TreeItem<?> child : tree.getRoot().getChildren()) {
            count += countTreeText(child, text);
        }
        return count;
    }

    private static int countTreeText(TreeItem<?> item, String text) {
        int count = text.equals(TableInfo.treeItemText(item)) ? 1 : 0;
        for (TreeItem<?> child : item.getChildren()) {
            count += countTreeText(child, text);
        }
        return count;
    }

    // ---------------------------------------------------------------- combo, list, tabs

    private void choiceChanged(Node control, Object newValue) {
        if (state != State.RECORDING || !isUserInputActive()) {
            return;
        }
        if (newValue == null) {
            skip("selection", "cleared selection is not recorded", Selectors.typeName(control));
            return;
        }
        flushAllTextEdits();
        String selector = resolveSelector(control);
        if (selector == null) {
            skip("selection", "no stable selector could be resolved", Selectors.typeName(control));
            return;
        }
        if (denied("selection", selector, control)) {
            return;
        }
        List<?> items = control instanceof ComboBox ? ((ComboBox<?>) control).getItems()
                : control instanceof ChoiceBox ? ((ChoiceBox<?>) control).getItems() : null;
        int index = control instanceof ComboBox ? ((ComboBox<?>) control).getSelectionModel().getSelectedIndex()
                : control instanceof ChoiceBox ? ((ChoiceBox<?>) control).getSelectionModel().getSelectedIndex() : -1;
        String text = String.valueOf(newValue);
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", selector);
        if (!text.isEmpty() && isUnique(items, text)) {
            args.put("value", text);
        } else if (index >= 0) {
            args.put("index", index);
        } else {
            args.put("value", text);
        }
        emitStep("fx_select", args);
    }

    private static boolean isUnique(List<?> items, String text) {
        if (items == null) {
            return false;
        }
        int count = 0;
        for (Object item : items) {
            if (item != null && text.equals(String.valueOf(item))) {
                count++;
            }
        }
        return count == 1;
    }

    private void tabSelectionChanged(TabPane pane, Tab tab) {
        if (state != State.RECORDING || !isUserInputActive() || tab == null) {
            return;
        }
        try {
            DenyList.checkTab(tab, pane);
        } catch (FxPilotException e) {
            skip("tab", Codes.NODE_DENIED + ": " + e.getMessage(), tab.getText());
            return;
        }
        flushAllTextEdits();
        String selector = resolveSelector(pane);
        if (selector == null) {
            skip("tab", "no stable selector could be resolved", Selectors.typeName(pane));
            return;
        }
        if (denied("tab", selector, pane)) {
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
        emitStep("fx_tab", args);
    }

    // ---------------------------------------------------------------- menu items

    private void handlePopupClick(MouseEvent event) {
        if (state != State.RECORDING || FxThread.isSynthetic() || event.getButton() != MouseButton.PRIMARY) {
            return;
        }
        Object target = event.getTarget();
        if (!(target instanceof Node)) {
            return;
        }
        MenuItem item = menuItemFromPopup((Node) target);
        if (item == null || item instanceof Menu || item.isDisable()) {
            return;
        }
        suppressedMenuActions.add(item);
        Platform.runLater(() -> suppressedMenuActions.remove(item));
        menuAction(item);
    }

    private static MenuItem menuItemFromPopup(Node target) {
        for (Node node = target; node != null; node = node.getParent()) {
            String className = node.getClass().getName();
            if (className.contains("MenuItemContainer") || node.getStyleClass().contains("menu-item")) {
                try {
                    Method method = node.getClass().getMethod("getItem");
                    if (!method.canAccess(node)) {
                        try {
                            method.setAccessible(true);
                        } catch (RuntimeException ignored) {
                            // fall through to the call; classpath JavaFX allows public access
                        }
                    }
                    Object item = method.invoke(node);
                    if (item instanceof MenuItem) {
                        return (MenuItem) item;
                    }
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    return null;
                }
            }
        }
        return null;
    }

    private void menuAction(MenuItem item) {
        if (state != State.RECORDING || FxThread.isSynthetic()) {
            return;
        }
        try {
            DenyList.checkMenuItem(item);
        } catch (FxPilotException e) {
            skip("menu", Codes.NODE_DENIED + ": " + e.getMessage(), item.getText());
            return;
        }
        flushAllTextEdits();
        MenuBar bar = menuBarOf(item);
        if (bar != null) {
            String selector = resolveSelector(bar);
            if (selector == null) {
                skip("menu", "no stable selector for the MenuBar", Selectors.typeName(bar));
                return;
            }
            if (denied("menu", selector, bar)) {
                return;
            }
            String path = menuPath(item);
            if (path == null) {
                skip("menu", "menu entry has no complete text path", item.getText());
                return;
            }
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("selector", selector);
            args.put("path", path);
            emitStep("fx_menu", args);
            return;
        }
        ContextInfo context = contextInfoOf(item);
        if (context != null) {
            Node owner = context.owner;
            if (owner == null) {
                skip("menu", "context menu has no owner node", item.getText());
                return;
            }
            String selector = resolveSelector(owner);
            if (selector == null) {
                skip("menu", "no stable selector for the menu owner", Selectors.typeName(owner));
                return;
            }
            if (context.menuButton) {
                if (denied("menu", selector, owner)) {
                    return;
                }
                String path = menuButtonPath(item);
                if (path == null) {
                    skip("menu", "menu entry has no complete text path", item.getText());
                    return;
                }
                Map<String, Object> args = new LinkedHashMap<>();
                args.put("selector", selector);
                args.put("path", path);
                emitStep("fx_click_menu", args);
                return;
            }
            if (denied("menu", selector, owner)) {
                return;
            }
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("selector", selector);
            args.put("item", item.getText());
            emitStep("fx_context_menu", args);
            return;
        }
        skip("menu", "menu entry has no replayable owner", item.getText());
    }

    private ContextInfo contextInfoOf(MenuItem item) {
        ContextMenu popup = null;
        for (MenuItem current = item; current != null; current = current.getParentMenu()) {
            ContextMenu found = current.getParentPopup();
            if (found != null) {
                popup = found;
                break;
            }
        }
        for (Window window : Selectors.windows()) {
            if (window.getScene() != null && window.getScene().getRoot() != null) {
                ContextInfo found = findContextMenu(window.getScene().getRoot(), item, popup);
                if (found != null) {
                    return found;
                }
            }
        }
        if (popup == null) {
            return null;
        }
        Node owner = popup.getOwnerNode();
        return new ContextInfo(owner, owner instanceof MenuButton);
    }

    private ContextInfo findContextMenu(Node node, MenuItem item, ContextMenu known) {
        if (node instanceof Control) {
            ContextMenu menu = ((Control) node).getContextMenu();
            if (menu != null && (menu == known || containsInList(menu.getItems(), item))) {
                return new ContextInfo(node, false);
            }
        }
        if (node instanceof MenuButton && containsInList(((MenuButton) node).getItems(), item)) {
            return new ContextInfo(node, true);
        }
        if (node instanceof TabPane) {
            for (Tab tab : ((TabPane) node).getTabs()) {
                if (tab.getContextMenu() != null && (tab.getContextMenu() == known
                        || containsInList(tab.getContextMenu().getItems(), item))) {
                    return new ContextInfo(node, false);
                }
            }
        }
        if (node instanceof TableView) {
            ContextInfo info = findColumnContextMenu(((TableView<?>) node).getColumns(), item, known, node);
            if (info != null) {
                return info;
            }
        } else if (node instanceof TreeTableView) {
            ContextInfo info = findColumnContextMenu(((TreeTableView<?>) node).getColumns(), item, known, node);
            if (info != null) {
                return info;
            }
        }
        for (Node child : Selectors.children(node, false)) {
            ContextInfo found = findContextMenu(child, item, known);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private ContextInfo findColumnContextMenu(List<? extends TableColumnBase<?, ?>> columns, MenuItem item,
            ContextMenu known, Node owner) {
        for (TableColumnBase<?, ?> column : columns) {
            if (column.getContextMenu() != null && (column.getContextMenu() == known
                    || containsInList(column.getContextMenu().getItems(), item))) {
                return new ContextInfo(owner, false);
            }
            ContextInfo nested = findColumnContextMenu(column.getColumns(), item, known, owner);
            if (nested != null) {
                return nested;
            }
        }
        return null;
    }

    private static String menuButtonPath(MenuItem item) {
        List<String> parts = new ArrayList<>();
        for (MenuItem current = item; current != null; current = current.getParentMenu()) {
            if (current.getText() == null || current.getText().isBlank()) {
                return null;
            }
            parts.add(0, current.getText());
        }
        return parts.isEmpty() ? null : String.join(" > ", parts);
    }

    private static boolean containsInList(List<MenuItem> items, MenuItem target) {
        for (MenuItem item : items) {
            if (containsMenuItem(item, target)) {
                return true;
            }
        }
        return false;
    }

    private static final class ContextInfo {
        final Node owner;
        final boolean menuButton;

        ContextInfo(Node owner, boolean menuButton) {
            this.owner = owner;
            this.menuButton = menuButton;
        }
    }

    private MenuBar menuBarOf(MenuItem item) {
        List<MenuBar> bars = new ArrayList<>();
        for (Window window : Selectors.windows()) {
            if (window.getScene() != null && window.getScene().getRoot() != null) {
                collectMenuBars(window.getScene().getRoot(), bars);
            }
        }
        for (MenuBar bar : bars) {
            for (Menu menu : bar.getMenus()) {
                if (containsMenuItem(menu, item)) {
                    return bar;
                }
            }
        }
        return null;
    }

    private static void collectMenuBars(Node node, List<MenuBar> out) {
        if (node instanceof MenuBar) {
            out.add((MenuBar) node);
        }
        for (Node child : Selectors.children(node, false)) {
            collectMenuBars(child, out);
        }
    }

    private static boolean containsMenuItem(MenuItem container, MenuItem target) {
        if (container == target) {
            return true;
        }
        if (container instanceof Menu) {
            for (MenuItem child : ((Menu) container).getItems()) {
                if (containsMenuItem(child, target)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String menuPath(MenuItem item) {
        List<String> parts = new ArrayList<>();
        for (MenuItem current = item; current != null; current = current.getParentMenu()) {
            if (current.getText() == null || current.getText().isBlank()) {
                return null;
            }
            parts.add(0, current.getText());
        }
        return parts.size() < 2 ? null : String.join(" > ", parts);
    }

    // ---------------------------------------------------------------- selector resolution and reporting

    private String resolveSelector(Node node) {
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

    private boolean denied(String action, String selector, Node node) {
        try {
            DenyList.checkDenied(selector, node);
            return false;
        } catch (FxPilotException e) {
            skip(action, Codes.NODE_DENIED + ": " + e.getMessage(), selector);
            return true;
        }
    }

    private void skip(String action, String reason, String target) {
        skipped.add(reportEntry(action, reason, target));
    }

    private void warn(String action, String reason, String target) {
        warnings.add(reportEntry(action, reason, target));
    }

    private static Map<String, Object> reportEntry(String action, String reason, String target) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("action", action);
        entry.put("reason", reason);
        if (target != null && !target.isEmpty()) {
            entry.put("target", target);
        }
        return entry;
    }

    private void emitStep(String tool, Map<String, Object> args) {
        if (!inSelectionFlush) {
            flushPendingSelections();
        }
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("tool", tool);
        step.put("args", args);
        steps.add(step);
    }

    private static final class TextEdit {
        final String baseline;
        String current;
        CellLocation cell;
        Object cellRowArg;

        TextEdit(String baseline, String current) {
            this.baseline = baseline;
            this.current = current;
        }
    }
}
