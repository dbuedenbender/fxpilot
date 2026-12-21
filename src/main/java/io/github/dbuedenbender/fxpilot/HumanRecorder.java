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
import javafx.scene.control.ListView;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.MultipleSelectionModel;
import javafx.scene.control.PasswordField;
import javafx.scene.control.RadioButton;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumnBase;
import javafx.scene.control.TableView;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.Toggle;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeTableCell;
import javafx.scene.control.TreeTableView;
import javafx.scene.control.TreeView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.PopupWindow;
import javafx.stage.Window;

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
            RecorderTable.CellLocation location = RecorderTable.cellLocationOf(input);
            if (location != null) {
                edit.cell = location;
                edit.cellRowArg = RecorderTable.safeRowArg(location.table, location.row);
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
            if (!shortcut && RecorderKeys.isPlainCharacterKey(code, event)) {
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
        if (RecorderKeys.isPlainCharacterKey(code, event) || !RecorderKeys.isSpecialKey(code)) {
            return;
        }
        recordKeyEvent(event);
    }

    private void recordKeyEvent(KeyEvent event) {
        if (state != State.RECORDING || !isUserInputActive()) {
            return;
        }
        KeyCode code = event.getCode();
        if (code == null || code == KeyCode.UNDEFINED || code.isModifierKey()) {
            return;
        }
        if (RecorderKeys.matchesMenuAccelerator(event)) {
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
        String selector = RecorderSelector.resolve(input);
        if (selector == null) {
            skip("text", "no stable selector could be resolved", Selectors.typeName(input));
            return;
        }
        if (denied("text", selector, input)) {
            return;
        }
        boolean sensitive = RecorderUi.isSensitive(input);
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
        RecorderTable.CellLocation location = edit.cell;
        String selector = RecorderSelector.resolve(location.table);
        if (selector == null) {
            skip("table", "no stable selector for the table of the edited cell", Selectors.typeName(location.table));
            return;
        }
        if (denied("table", selector, location.table)) {
            return;
        }
        Object row = edit.cellRowArg != null ? edit.cellRowArg : RecorderTable.safeRowArg(location.table, location.row);
        if (row == null) {
            row = Integer.valueOf(location.row);
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", selector);
        args.put("action", "cellSet");
        args.put("row", row);
        args.put("column", location.column);
        if (RecorderUi.isSensitive(input) && !current.isEmpty()) {
            args.put("value", "${" + secretVariable(input, current, input instanceof PasswordField) + "}");
            args.put("sensitive", true);
        } else {
            args.put("value", current);
        }
        emitStep("fx_table", args);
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
            if (RecorderUi.isWebView(current)) {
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
            if (RecorderUi.isCustomActionable(current)) {
                recordCustomClick(current, event);
                return;
            }
            current = current.getParent();
        }
    }

    private void recordCustomClick(Node node, MouseEvent event) {
        flushAllTextEdits();
        String selector = RecorderSelector.resolve(node);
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
        String modifiers = RecorderUi.modifiers(event.isShiftDown(), event.isControlDown(), event.isAltDown(), event.isMetaDown());
        if (!modifiers.isEmpty()) {
            args.put("modifiers", modifiers);
        }
        clickedCustomNodes.add(node);
        Platform.runLater(() -> clickedCustomNodes.remove(node));
        emitStep("fx_click", args);
    }

    private void handleCanvasClick(Canvas canvas, MouseEvent event) {
        flushAllTextEdits();
        String selector = RecorderSelector.resolve(canvas);
        if (selector == null) {
            skip("click", "no stable selector could be resolved", Selectors.typeName(canvas));
            return;
        }
        if (denied("click", selector, canvas)) {
            return;
        }
        Point2D local = RecorderUi.localPoint(canvas, event);
        if (local == null) {
            skip("click", "Canvas click coordinates could not be resolved", selector);
            return;
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("selector", selector);
        args.put("action", "click");
        args.put("x", RecorderUi.roundCoordinate(local.getX()));
        args.put("y", RecorderUi.roundCoordinate(local.getY()));
        emitStep("fx_canvas", args);
    }

    private void handleWebViewClick(Node webView, MouseEvent event) {
        flushAllTextEdits();
        String selector = RecorderSelector.resolve(webView);
        if (selector == null) {
            skip("click", "no stable selector could be resolved", Selectors.typeName(webView));
            return;
        }
        if (denied("click", selector, webView)) {
            return;
        }
        Point2D local = RecorderUi.localPoint(webView, event);
        if (local == null) {
            skip("click", "WebView click coordinates could not be resolved", selector);
            return;
        }
        double x = RecorderUi.roundCoordinate(local.getX());
        double y = RecorderUi.roundCoordinate(local.getY());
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

    private void recordButtonClick(Node node, MouseEvent event) {
        flushAllTextEdits();
        String selector = RecorderSelector.resolve(node);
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
        String modifiers = RecorderUi.modifiers(event.isShiftDown(), event.isControlDown(), event.isAltDown(), event.isMetaDown());
        if (!modifiers.isEmpty()) {
            args.put("modifiers", modifiers);
        }
        emitStep("fx_click", args);
    }

    private void handleTableCellClick(Node cellNode, MouseEvent event) {
        if (event.getClickCount() < 2) {
            return; // a single click changes the selection, which the selection model listener records
        }
        flushAllTextEdits();
        RecorderTable.CellLocation location = RecorderTable.cellLocationOf(cellNode);
        if (location == null) {
            skip("table", "table cell has no row or column", Selectors.typeName(cellNode));
            return;
        }
        String selector = RecorderSelector.resolve(location.table);
        if (selector == null) {
            skip("table", "no stable selector for the table", Selectors.typeName(location.table));
            return;
        }
        if (denied("table", selector, cellNode)) {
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
        String selector = RecorderSelector.resolve(node);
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
            recordCoordinateDrag(source, target, release);
            return;
        }
        String sourceSelector = RecorderSelector.resolve(source);
        String targetSelector = RecorderSelector.resolve(target);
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

    private void recordCoordinateDrag(Node source, Node target, MouseEvent release) {
        Scene scene = source.getScene() != null ? source.getScene() : target.getScene();
        Window window = scene == null ? null : scene.getWindow();
        if (window == null) {
            skip("drag", "drag window could not be resolved", Selectors.typeName(source));
            return;
        }
        String sourceSelector = RecorderSelector.resolve(source);
        if (sourceSelector != null && denied("drag", sourceSelector, source)) {
            return;
        }
        String targetSelector = RecorderSelector.resolve(target);
        if (targetSelector != null && target != source && denied("drag", targetSelector, target)) {
            return;
        }
        String windowRef = RecorderUi.windowRef(window);
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("window", windowRef);
        args.put("x1", RecorderUi.roundCoordinate(dragStartSceneX));
        args.put("y1", RecorderUi.roundCoordinate(dragStartSceneY));
        args.put("x2", RecorderUi.roundCoordinate(release.getSceneX()));
        args.put("y2", RecorderUi.roundCoordinate(release.getSceneY()));
        emitStep("fx_robot_drag", args);
        warn("drag", "coordinate-based drag is layout/DPI-sensitive; recorded scene coordinates relative to the window",
                windowRef);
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
        String selector = RecorderSelector.resolve(node);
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
            if (!text.isEmpty() && RecorderUi.isUnique(list.getItems(), text)) {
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
            args.put("row", RecorderTable.rowArg(node, row));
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
        String selector = RecorderSelector.resolve(control);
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
        if (!text.isEmpty() && RecorderUi.isUnique(items, text)) {
            args.put("value", text);
        } else if (index >= 0) {
            args.put("index", index);
        } else {
            args.put("value", text);
        }
        emitStep("fx_select", args);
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
        String selector = RecorderSelector.resolve(pane);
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
        MenuItem item = RecorderMenus.menuItemFromPopup((Node) target);
        if (item == null || item instanceof Menu || item.isDisable()) {
            return;
        }
        suppressedMenuActions.add(item);
        Platform.runLater(() -> suppressedMenuActions.remove(item));
        menuAction(item);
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
        MenuBar bar = RecorderMenus.menuBarOf(item);
        if (bar != null) {
            String selector = RecorderSelector.resolve(bar);
            if (selector == null) {
                skip("menu", "no stable selector for the MenuBar", Selectors.typeName(bar));
                return;
            }
            if (denied("menu", selector, bar)) {
                return;
            }
            String path = RecorderMenus.menuPath(item);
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
        RecorderMenus.ContextInfo context = RecorderMenus.contextInfoOf(item);
        if (context != null) {
            Node owner = context.owner;
            if (owner == null) {
                skip("menu", "context menu has no owner node", item.getText());
                return;
            }
            String selector = RecorderSelector.resolve(owner);
            if (selector == null) {
                skip("menu", "no stable selector for the menu owner", Selectors.typeName(owner));
                return;
            }
            if (context.menuButton) {
                if (denied("menu", selector, owner)) {
                    return;
                }
                String path = RecorderMenus.menuButtonPath(item);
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

    // ---------------------------------------------------------------- reporting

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
        RecorderTable.CellLocation cell;
        Object cellRowArg;

        TextEdit(String baseline, String current) {
            this.baseline = baseline;
            this.current = current;
        }
    }
}
