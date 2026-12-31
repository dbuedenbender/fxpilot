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

import javafx.event.Event;
import javafx.geometry.Bounds;
import javafx.geometry.Orientation;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.paint.Color;
import javafx.scene.robot.Robot;
import javafx.stage.Window;

import java.time.LocalDate;
import java.util.*;

/**
 * Core input simulation behind the action endpoints. Runs on the FX thread.
 */
final class Actions {

    private Actions() {
    }

    private static MouseEvent mouse(javafx.event.EventType<MouseEvent> type, double x, double y,
            double sx, double sy, boolean down, int clicks) {
        return new MouseEvent(type, x, y, sx, sy, MouseButton.PRIMARY, clicks,
                false, false, false, false, down, false, false, true, false, true, null);
    }

    /**
     * How a text action ends. Many forms write a value only on ENTER (onAction, a TextFormatter's commit) or when
     * the field loses focus (a listener on {@code focused}); without a commit the value stays in the field only.
     */
    enum Commit {
        /** Leave the field as it is (default). */
        NONE,
        /** ENTER on the field: fires onAction and commits a TextFormatter (also with {@code commit=true}). */
        ENTER,
        /** TAB on the field: the scene moves the focus to the next control, as a user would. */
        TAB,
        /** Commit a TextFormatter and move the focus away from the field without choosing a target. */
        FOCUS;

        static Commit parse(String raw) {
            if (raw == null || raw.isBlank() || "false".equalsIgnoreCase(raw.trim())) {
                return NONE;
            }
            switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "true":
                case "enter":
                    return ENTER;
                case "tab":
                    return TAB;
                case "focus":
                    return FOCUS;
                case "none":
                    return NONE;
                default:
                    throw new FxPilotException(400, Codes.INVALID_VALUE,
                            "commit must be true, false, enter, tab or focus, not '" + raw + "'");
            }
        }
    }

    static void setText(Node node, String text) {
        setText(node, text, Commit.NONE, false);
    }

    /**
     * Replaces the text and optionally commits it. {@code typed} clears the field and types the text key by key
     * instead, for handlers that react to key events only.
     */
    static void setText(Node node, String text, Commit commit, boolean typed) {
        TextInputControl t = textInput(node);
        if (typed) {
            if (text.length() > MAX_TYPED) {
                throw new FxPilotException(400, Codes.INVALID_VALUE, "text for type is longer than " + MAX_TYPED
                        + " characters; use setText");
            }
            checkInput(t, text, commit);
            t.requestFocus();
            t.clear();
            type(node, text, commit);
            return;
        }
        checkInput(t, "", commit);
        t.requestFocus();
        t.setText(text);
        t.positionCaret(text.length());
        Event.fireEvent(t, key(KeyEvent.KEY_RELEASED, KeyCode.END, ""));
        commit(t, commit);
    }

    /**
     * Runs the deny checks of the typed characters and of the commit key before the field changes, so a rejected
     * input leaves it as it was. {@link #pressOn} checks the key again, because the application's listeners can
     * change what it triggers (e.g. the default button) while the text goes in.
     */
    private static void checkInput(TextInputControl t, String typed, Commit commit) {
        DenyList.checkTyped(t, typed);
        if (commit == Commit.ENTER) {
            checkKey(t, KeyCode.ENTER);
        } else if (commit == Commit.TAB || commit == Commit.FOCUS) {
            checkKey(t, KeyCode.TAB); // FOCUS falls back to TAB when the field keeps the focus
        }
    }

    private static void checkKey(Node target, KeyCode code) {
        DenyList.checkKey(target, code, false, false, false, false);
    }

    static void commit(TextInputControl t, Commit commit) {
        switch (commit) {
            case ENTER:
                pressOn(t, KeyCode.ENTER);
                break;
            case TAB:
                // the scene's traversal handler moves the focus on an unconsumed TAB press
                pressOn(t, KeyCode.TAB);
                break;
            case FOCUS:
                t.commitValue();
                if (t.isFocused() && t.getScene() != null) {
                    Node root = t.getScene().getRoot();
                    root.requestFocus();
                    if (t.isFocused()) {
                        // the root refused the focus (e.g. disabled); a TAB still moves it on
                        pressOn(t, KeyCode.TAB);
                    }
                }
                break;
            default:
                break;
        }
    }

    private static void pressOn(Node target, KeyCode code) {
        checkKey(target, code);
        Event.fireEvent(target, key(KeyEvent.KEY_PRESSED, code, ""));
        Event.fireEvent(target, key(KeyEvent.KEY_RELEASED, code, ""));
    }

    /** Like {@link Params#finite} but with the INVALID_VALUE code that set_value has always reported. */
    private static double finiteValue(String v) {
        double d;
        try {
            d = Double.parseDouble(v);
        } catch (NumberFormatException e) {
            throw new FxPilotException(400, Codes.INVALID_VALUE, "'" + v + "' is not a valid number");
        }
        if (!Double.isFinite(d)) {
            throw new FxPilotException(400, Codes.INVALID_VALUE, "'" + v + "' is not a finite number");
        }
        return d;
    }

    /** Upper bound for fx_type; every character is three key events on the FX thread. */
    static final int MAX_TYPED = 10_000;

    static void type(Node node, String text) {
        type(node, text, Commit.NONE);
    }

    static void type(Node node, String text, Commit commit) {
        if (text.length() > MAX_TYPED) {
            throw new FxPilotException(400, Codes.INVALID_VALUE, "text for type is longer than " + MAX_TYPED
                    + " characters; use setText");
        }
        TextInputControl t = textInput(node);
        checkInput(t, text, commit);
        t.requestFocus();
        t.positionCaret(t.getLength()); // getText() may be null
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            String ch = new String(Character.toChars(cp));
            i += Character.charCount(cp);
            KeyCode code = KeyCode.getKeyCode(ch.toUpperCase(java.util.Locale.ROOT));
            if (code == null) {
                code = KeyCode.UNDEFINED;
            }
            Event.fireEvent(t, key(KeyEvent.KEY_PRESSED, code, ""));
            Event.fireEvent(t, new KeyEvent(KeyEvent.KEY_TYPED, ch, "", KeyCode.UNDEFINED,
                    false, false, false, false));
            Event.fireEvent(t, key(KeyEvent.KEY_RELEASED, code, ""));
        }
        commit(t, commit);
    }

    private static KeyEvent key(javafx.event.EventType<KeyEvent> type, KeyCode code, String text) {
        return new KeyEvent(type, KeyEvent.CHAR_UNDEFINED, text, code, false, false, false, false);
    }

    static TextInputControl textInput(Node node) {
        if (node instanceof TextInputControl) {
            return (TextInputControl) node;
        }
        if (node instanceof ComboBoxBase && ((ComboBoxBase<?>) node).isEditable() && node instanceof ComboBox) {
            return ((ComboBox<?>) node).getEditor();
        }
        throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node) + " is not a text input");
    }

    static void select(Node node, String value, String index) {
        TreeSelection.select(node, value, index);
    }

    static Map<String, Object> setExpanded(Node node, String value, String index, boolean expanded) {
        return TreeSelection.setExpanded(node, value, index, expanded);
    }

    static Object pick(List<?> items, String value, String index) {
        return TreeSelection.pick(items, value, index);
    }
    static void setChecked(Node node, boolean checked) {
        if (node instanceof CheckBox) {
            CheckBox cb = (CheckBox) node;
            if (cb.isSelected() != checked || cb.isIndeterminate()) {
                // set the state from which fire() moves to the wanted one, so the action handler runs once;
                // a tri-state box cycles unchecked -> indeterminate -> checked -> unchecked
                if (cb.isAllowIndeterminate()) {
                    cb.setSelected(!checked);
                    cb.setIndeterminate(checked);
                } else {
                    cb.setIndeterminate(false);
                    cb.setSelected(!checked);
                }
                cb.fire();
            }
        } else if (node instanceof Toggle && node instanceof ButtonBase) {
            if (((Toggle) node).isSelected() != checked) {
                if (node instanceof RadioButton && !checked && ((RadioButton) node).isSelected()
                        && ((RadioButton) node).getToggleGroup() != null) {
                    throw new FxPilotException(409, Codes.UNSUPPORTED_ACTION,
                            "A selected RadioButton in a ToggleGroup cannot be unchecked; select another radio button instead");
                }
                ((ButtonBase) node).fire();
                if (((Toggle) node).isSelected() != checked) {
                    throw new FxPilotException(409, Codes.ACTION_FAILED,
                            Selectors.typeName(node) + " did not change its selected state to " + checked);
                }
            }
        } else {
            javafx.beans.property.BooleanProperty selected = selectedProperty(node);
            if (selected == null) {
                throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node)
                        + " is not a CheckBox/Toggle and has no public selectedProperty()");
            }
            if (selected.get() != checked) {
                selected.set(checked);
            }
        }
    }

    /**
     * The writable {@code selectedProperty()} of a control that is neither a CheckBox nor a Toggle, such as the
     * ToggleSwitch of ControlsFX, or null. Only public methods of public classes count, so nothing is opened up.
     */
    static javafx.beans.property.BooleanProperty selectedProperty(Node node) {
        if (node instanceof Toggle || node instanceof CheckBox) {
            return null;
        }
        try {
            java.lang.reflect.Method m = node.getClass().getMethod("selectedProperty");
            if (!java.lang.reflect.Modifier.isPublic(m.getDeclaringClass().getModifiers())
                    || !javafx.beans.property.BooleanProperty.class.isAssignableFrom(m.getReturnType())) {
                return null;
            }
            javafx.beans.property.BooleanProperty p = (javafx.beans.property.BooleanProperty) m.invoke(node);
            return p == null || p.isBound() ? null : p;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** Moves the real OS mouse and clicks. Coordinates are relative to the window's scene. */
    static void robotClick(Window w, double sceneX, double sceneY) {
        Scene scene = w.getScene();
        double sx = w.getX() + scene.getX() + sceneX;
        double sy = w.getY() + scene.getY() + sceneY;
        Robot robot = new Robot();
        robot.mouseMove(sx, sy);
        robot.mouseClick(MouseButton.PRIMARY);
    }

    /** Real drag with the OS mouse, e.g. for drag and drop. Coordinates are relative to the scene. */
    static void robotDrag(Window w, double fromX, double fromY, double toX, double toY) {
        Scene scene = w.getScene();
        double offsetX = w.getX() + scene.getX();
        double offsetY = w.getY() + scene.getY();
        Robot robot = new Robot();
        robot.mouseMove(offsetX + fromX, offsetY + fromY);
        robot.mousePress(MouseButton.PRIMARY);
        int steps = 20;
        for (int i = 1; i <= steps; i++) {
            robot.mouseMove(offsetX + fromX + (toX - fromX) * i / steps,
                    offsetY + fromY + (toY - fromY) * i / steps);
        }
        robot.mouseRelease(MouseButton.PRIMARY);
    }

    /** Fires MOUSE_ENTERED/MOUSE_MOVED so hover handlers and CSS :hover styling run. */
    static void hover(Node node) {
        Bounds b = node.localToScene(node.getBoundsInLocal());
        Point2D screen = node.localToScreen(b.getWidth() / 2, b.getHeight() / 2);
        double x = b.getMinX() + b.getWidth() / 2;
        double y = b.getMinY() + b.getHeight() / 2;
        double sx = screen != null ? screen.getX() : x;
        double sy = screen != null ? screen.getY() : y;
        Event.fireEvent(node, mouse(MouseEvent.MOUSE_ENTERED, x, y, sx, sy, false, 1));
        Event.fireEvent(node, mouse(MouseEvent.MOUSE_MOVED, x, y, sx, sy, false, 1));
    }

    /**
     * Scrolls a control by {@code amount} steps (1 = a typical wheel notch, negative = up/left).
     * Uses the vertical scroll bar for virtualized controls and the vvalue of a ScrollPane.
     */
    static void scroll(Node node, double amount) {
        double steps = amount == 0 ? 1 : amount;
        if (node instanceof ScrollPane) {
            ScrollPane sp = (ScrollPane) node;
            sp.setVvalue(clamp(sp.getVvalue() + steps * 0.1, 0, 1));
            return;
        }
        for (Node n : node.lookupAll(".scroll-bar")) {
            if (n instanceof ScrollBar && ((ScrollBar) n).getOrientation() == Orientation.VERTICAL) {
                ScrollBar bar = (ScrollBar) n;
                bar.setValue(clamp(bar.getValue() + steps * 0.1, bar.getMin(), bar.getMax()));
                return;
            }
        }
        throw new FxPilotException(400, Codes.NOT_SCROLLABLE, Selectors.typeName(node)
                + " has no vertical scroll bar (not skinned yet, or not scrollable)");
    }

    /** Sets the value of a Slider, Spinner, DatePicker or ColorPicker. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void setValue(Node node, String value) {
        if (value == null) {
            throw new FxPilotException(400, Codes.INVALID_VALUE, "value is required");
        }
        String v = value.trim();
        try {
            if (node instanceof Slider) {
                Slider slider = (Slider) node;
                slider.setValue(clamp(finiteValue(v), slider.getMin(), slider.getMax()));
            } else if (node instanceof Spinner) {
                Spinner spinner = (Spinner) node;
                if (spinner.getValueFactory() == null) {
                    throw new FxPilotException(400, Codes.INVALID_VALUE, "Spinner has no value factory");
                }
                SpinnerValueFactory factory = spinner.getValueFactory();
                Object current = factory.getValue();
                Object next;
                if (current instanceof Integer) {
                    next = Integer.valueOf(v);
                } else if (current instanceof Long) {
                    next = Long.valueOf(v);
                } else if (current instanceof Double) {
                    next = finiteValue(v);
                } else if (current instanceof LocalDate) {
                    next = LocalDate.parse(v);
                } else {
                    next = v;
                }
                factory.setValue(next);
            } else if (node instanceof DatePicker) {
                DatePicker picker = (DatePicker) node;
                picker.setValue(LocalDate.parse(v)); // fires onAction itself when the value changes
            } else if (node instanceof javafx.scene.control.ColorPicker) {
                javafx.scene.control.ColorPicker picker = (javafx.scene.control.ColorPicker) node;
                picker.setValue(Color.web(v)); // fires onAction itself when the value changes
            } else {
                throw new FxPilotException(400, Codes.UNSUPPORTED_NODE, Selectors.typeName(node)
                        + " does not support set_value (Slider, Spinner, DatePicker, ColorPicker)");
            }
        } catch (NumberFormatException e) {
            throw new FxPilotException(400, Codes.INVALID_VALUE, "'" + value + "' is not a valid number");
        } catch (java.time.DateTimeException e) {
            throw new FxPilotException(400, Codes.INVALID_VALUE, "'" + value + "' is not a valid date (use ISO format yyyy-MM-dd)");
        } catch (IllegalArgumentException e) {
            throw new FxPilotException(400, Codes.INVALID_VALUE, "'" + value + "' is not a valid value: " + e.getMessage());
        }
    }
    static Map<String, Object> clickMenu(String selector, String within, String nth, String menuText, String itemText) {
        return MenuActions.clickMenu(selector, within, nth, menuText, itemText);
    }
    private static double clamp(double value, double min, double max) {
        return value < min ? min : value > max ? max : value;
    }
}