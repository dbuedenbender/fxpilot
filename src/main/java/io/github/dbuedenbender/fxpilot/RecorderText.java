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

import javafx.event.ActionEvent;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.MenuItem;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Collects what the user types into text fields and table cell editors, and records it when it is committed. */
final class RecorderText {

    private final RecorderPlan plan;
    private final RecorderSteps steps;
    private final Map<TextInputControl, Map<String, String>> secretNames = new IdentityHashMap<>();
    private final Map<TextInputControl, String> lastValues = new LinkedHashMap<>();
    private final Map<TextInputControl, TextEdit> textEdits = new LinkedHashMap<>();

    RecorderText(RecorderPlan plan, RecorderSteps steps) {
        this.plan = plan;
        this.steps = steps;
    }

    void track(TextInputControl input) {
        lastValues.put(input, safe(input.getText()));
    }

    void forget(TextInputControl input) {
        lastValues.remove(input);
        textEdits.remove(input);
    }

    /** A change by the application or the endpoint: the new baseline for the next edit of the user. */
    void changedByApplication(TextInputControl input, String newValue) {
        lastValues.put(input, safe(newValue));
        textEdits.remove(input);
    }

    void changedByUser(TextInputControl input, String oldValue, String newValue) {
        String value = safe(newValue);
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

    void focusLost(TextInputControl input) {
        flushText(input, "focus");
    }

    /** A key the user pressed: it edits the focused text field, commits it, or is a step of its own. */
    void keyPressed(KeyEvent event, Scene scene) {
        KeyCode code = event.getCode();
        if (code == null || code == KeyCode.UNDEFINED || code.isModifierKey()) {
            return;
        }
        boolean shortcut = event.isControlDown() || event.isAltDown() || event.isMetaDown();
        Node focus = scene.getFocusOwner();
        if (focus instanceof TextInputControl) {
            TextInputControl input = (TextInputControl) focus;
            if (code == KeyCode.ENTER && textEdits.containsKey(input)) {
                flushText(input, "enter");
                return;
            }
            if (code == KeyCode.ESCAPE && textEdits.containsKey(input)) {
                textEdits.remove(input);
                recordKeyEvent(event, scene);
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
                    recordKeyEvent(event, scene);
                }
                return;
            }
            if (textEdits.containsKey(input)) {
                flushText(input, "focus");
            }
            recordKeyEvent(event, scene);
            return;
        }
        if (shortcut) {
            recordKeyEvent(event, scene);
            return;
        }
        if (code == KeyCode.SPACE) {
            recordKeyEvent(event, scene);
            return;
        }
        if (RecorderKeys.isPlainCharacterKey(code, event) || !RecorderKeys.isSpecialKey(code)) {
            return;
        }
        recordKeyEvent(event, scene);
    }

    private void recordKeyEvent(KeyEvent event, Scene scene) {
        KeyCode code = event.getCode();
        if (RecorderKeys.matchesMenuAccelerator(scene, event)) {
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
            steps.emit("fx_hotkey", args);
        } else {
            args.put("key", code.name());
            if (shift) {
                args.put("modifiers", "SHIFT");
            }
            steps.emit("fx_press_key", args);
        }
    }

    void flushAll() {
        flushExcept(null);
    }

    void flushExcept(TextInputControl keep) {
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
            plan.skip("text", "no stable selector could be resolved", Selectors.typeName(input));
            return;
        }
        if (plan.denied("text", selector, input)) {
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
        steps.emit("fx_set_text", args);
    }

    private void flushTableCellText(TextInputControl input, TextEdit edit, String current) {
        RecorderTable.CellLocation location = edit.cell;
        String selector = RecorderSelector.resolve(location.table);
        if (selector == null) {
            plan.skip("table", "no stable selector for the table of the edited cell", Selectors.typeName(location.table));
            return;
        }
        if (plan.denied("table", selector, location.table)) {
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
        steps.emit("fx_table", args);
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
        String name = plan.addSecret(base);
        byText.put(text, name);
        return name;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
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
