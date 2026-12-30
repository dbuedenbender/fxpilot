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

import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.control.Control;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.MouseEvent;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Small JavaFX helpers for detecting interactive nodes and normalising recorded coordinates. */
final class RecorderUi {

    private static final String SENSITIVE_STYLE_CLASS = "fxpilot-sensitive";

    private RecorderUi() {
    }

    static boolean hasMouseProperty(Node node) {
        return node.getOnMouseClicked() != null || node.getOnMousePressed() != null
                || node.getOnMouseReleased() != null || node.getOnMouseDragged() != null;
    }

    static boolean isCustomActionable(Node node) {
        if (hasMouseProperty(node)) {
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

    static boolean isWebView(Node node) {
        return node != null && "javafx.scene.web.WebView".equals(node.getClass().getName());
    }

    static Point2D localPoint(Node node, MouseEvent event) {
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

    static double roundCoordinate(double value) {
        double rounded = Math.round(value * 100.0) / 100.0;
        return rounded == 0 ? 0 : rounded;
    }

    static String modifiers(boolean shift, boolean control, boolean alt, boolean meta) {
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

    static Node semanticDragTarget(Node hit) {
        for (Node n = hit; n != null; n = n.getParent()) {
            if (n.getOnDragDetected() != null || n.getOnMouseDragged() != null || n.getOnMouseReleased() != null
                    || n.getOnDragOver() != null || n.getOnDragDropped() != null || n.getId() != null
                    || n instanceof Control) {
                return n;
            }
        }
        return hit;
    }

    static String windowRef(Window window) {
        if (window instanceof Stage) {
            String title = ((Stage) window).getTitle();
            if (title != null && !title.isBlank()) {
                return "title:" + title;
            }
        }
        int index = Selectors.windows().indexOf(window);
        return String.valueOf(Math.max(0, index));
    }

    static boolean isSensitive(TextInputControl input) {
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

    static boolean isUnique(List<?> items, String text) {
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
}
