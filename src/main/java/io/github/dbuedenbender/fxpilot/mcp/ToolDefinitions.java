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
package io.github.dbuedenbender.fxpilot.mcp;

import io.github.dbuedenbender.fxpilot.mcp.ToolCatalog.Entry;
import io.github.dbuedenbender.fxpilot.mcp.ToolCatalog.Handler;
import io.github.dbuedenbender.fxpilot.mcp.ToolCatalog.Kind;
import io.github.dbuedenbender.fxpilot.mcp.ToolCatalog.Profile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The tool definitions shown by {@code tools/list}, grouped by area. The registry, policy and dispatch live in
 * {@link ToolCatalog}.
 */
final class ToolDefinitions {

    private static final boolean RECORDED = true;
    private static final boolean NOT_RECORDED = false;

    /** Repeated in every selector-based tool, so it is short; fx_find explains the forms. */
    private static final String SELECTOR_FORMS = ": fx:id, CSS, text=, role=, label=, accessible=, tooltip=, "
            + "ref= or uid= (see fx_find)";

    private ToolDefinitions() {
    }

    static List<Entry> define() {
        List<Entry> t = new ArrayList<>();
        defineReadTools(t);
        defineInputTools(t);
        defineRobotAndScreenshotTools(t);
        defineWaitAndAssertTools(t);
        defineReplayTools(t);
        defineExtendedTools(t);
        defineTableAndWidgetTools(t);
        defineContentTools(t);
        defineUtilityTools(t);
        return t;
    }

    private static void defineReadTools(List<Entry> t) {
        t.add(tool("fx_health", Profile.CORE, Kind.READ, NOT_RECORDED,
                (a, base) -> Results.text(EndpointClient.get("/health", a, base)),
                "Check whether the JavaFX app is running with the FxPilot endpoint enabled. Returns window titles "
                + "and app-specific notes/warnings. Call this first.", props()));
        t.add(tool("fx_list_windows", Profile.CORE, Kind.READ, NOT_RECORDED,
                (a, base) -> Results.text(EndpointClient.get("/windows", a, base)),
                "List all showing windows (main stage, dialogs, popups) with index, title and bounds.", props()));

        Map<String, Object> tree = selectorProps("Return only this subtree (optional)");
        tree.put("window", prop("string", "Window index or title:<text> (default: focused window)"));
        tree.put("full", prop("boolean", "Include the skin internals of controls"));
        tree.put("maxDepth", prop("integer", "Maximum depth (default 50)"));
        tree.put("limit", prop("integer", "Maximum nodes to return (default 2000, max 20000)"));
        t.add(tool("fx_get_tree", Profile.STANDARD, Kind.READ, NOT_RECORDED,
                (a, base) -> Results.text(EndpointClient.get("/tree", ToolHandlers.withSelector(a, "window", "full", "maxDepth", "limit"), base)),
                "Get the scene graph of a window as JSON: type, id (fx:id), text, value, items, selected, bounds, "
                + "and the columns and rows of tables and trees. For large UIs use fx_get_view.", tree));
        t.add(tool("fx_get_view", Profile.CORE, Kind.READ, NOT_RECORDED,
                (a, base) -> Results.text(EndpointClient.get("/view", ToolHandlers.pick(a, "window", "maxDepth", "limit"), base)),
                "Compact flat snapshot of visible, interesting nodes (controls, labels, ids, accessible text) "
                + "with ref, state and bounds. Use this instead of the full tree for large UIs.",
                props("window", "string", "Window index or title:<text> (default: focused window)",
                        "maxDepth", "integer", "Maximum depth (default 50)",
                        "limit", "integer", "Maximum nodes (default 200, max 500)")));

        t.add(tool("fx_get_node", Profile.CORE, Kind.READ, NOT_RECORDED,
                (a, base) -> Results.text(EndpointClient.get("/node", ToolHandlers.withSelector(a), base)),
                "Get the current state of one node, including rows/columns for TableView and TreeView. "
                + "If the selector may match several nodes, call fx_find first.",
                selectorProps("Node"), "selector"));

        Map<String, Object> find = selectorProps("Target nodes");
        find.put("selector", prop("string", "fx:id, CSS selector, text=<label>, text*=<part>, role=<name>, "
                + "id=<exact fx:id>[@<n>], accessible=<text>, label=<text>, tooltip=<text> (icon-only buttons), "
                + "ref=<path> or uid=<stable handle from fx_get_view or fx_find>"));
        find.put("limit", prop("integer", "Max nodes to return (default 20, max 200)"));
        t.add(tool("fx_find", Profile.CORE, Kind.READ, NOT_RECORDED,
                (a, base) -> Results.text(EndpointClient.get("/matches", ToolHandlers.withSelector(a, "limit"), base)),
                "List all nodes matching a selector with count, type, id and text. Use it to disambiguate "
                + "selectors and to assert how many items exist.", find, "selector"));

        Map<String, Object> click = actionProps("Node");
        click.put("clicks", prop("integer", "1 (default) or 2 for a double click, e.g. to start inline editing"));
        click.put("button", prop("string", "PRIMARY (default), SECONDARY or MIDDLE"));
        click.put("mode", prop("string", "fire (default) or mouse (full mouse event pipeline)"));
        click.put("modifiers", prop("string", "CTRL, SHIFT, ALT, META (comma separated)"));
        t.add(tool("fx_click", Profile.CORE, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("click", a, base),
                "Click a node. Buttons are fired by default; mode=mouse sends synthetic press/release/click. "
                + "button=SECONDARY opens context menus, modifiers=CTRL enables multi-select. "
                + "Check the notes from fx_health for buttons with real-world side effects before clicking.", click, "selector"));

        t.add(tool("fx_hover", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> Results.text(EndpointClient.post("/hover", ToolHandlers.withSelector(a), base)),
                "Move the synthetic mouse over a node (MOUSE_ENTERED/MOUSE_MOVED) to trigger hover handlers.",
                actionProps("Node"), "selector"));
    }

    private static void defineInputTools(List<Entry> t) {
        Map<String, Object> setText = actionProps("Text input");
        setText.put("text", prop("string", "New text"));
        setText.put("commit", commitProp());
        setText.put("typed", prop("boolean", "Clear the field and type key by key, for fields that react only "
                + "to typed input"));
        setText.put("sensitive", sensitiveProp());
        t.add(tool("fx_set_text", Profile.CORE, Kind.WRITE, RECORDED,
                (a, base) -> Results.text(EndpointClient.post("/setText",
                        ToolHandlers.withSelector(a, "text", "commit", "typed"), base)),
                "Replace the text of a TextField/TextArea and fire a KEY_RELEASED event so onKeyReleased handlers run. "
                + "Many forms only take a value on ENTER or when the field loses focus: use commit=enter|tab|focus.",
                setText, "selector", "text"));

        Map<String, Object> type = actionProps("Text input");
        type.put("text", prop("string", "Text to type"));
        type.put("commit", commitProp());
        type.put("sensitive", sensitiveProp());
        t.add(tool("fx_type", Profile.CORE, Kind.WRITE, RECORDED,
                (a, base) -> Results.text(EndpointClient.post("/type", ToolHandlers.withSelector(a, "text", "commit"), base)),
                "Type text key by key (KEY_PRESSED/KEY_TYPED/KEY_RELEASED) at the end of a TextField/TextArea, for "
                + "filters, auto-completion and handlers that expect real key events. Use fx_set_text to replace the "
                + "whole text, and fx_text to clear, append or replace a part.",
                type, "selector", "text"));

        Map<String, Object> key = actionProps("Target node (optional, default: focused node)");
        key.put("key", prop("string", "KeyCode name, e.g. ENTER, TAB, ESCAPE, F2"));
        key.put("modifiers", prop("string", "CTRL, SHIFT, ALT, META (comma separated)"));
        key.put("window", prop("string", "Window index or title:<text> for the focused node"));
        t.add(tool("fx_press_key", Profile.CORE, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("pressKey", a, base),
                "Send a key press/release, optionally with modifiers. Without a selector the focused node "
                + "(or the scene root) gets the event, so ESCAPE/ENTER also reach dialog and accelerator handlers.", key, "key"));

        Map<String, Object> select = actionProps("Node");
        select.put("value", prop("string", "Item text or table row text ('cell | cell')"));
        select.put("index", prop("integer", "Item or row index"));
        t.add(tool("fx_select", Profile.CORE, Kind.WRITE, RECORDED,
                (a, base) -> Results.text(EndpointClient.post("/select", ToolHandlers.withSelector(a, "value", "index"), base)),
                "Select an item in a ComboBox, ChoiceBox, ListView, TableView, TreeView or TreeTableView, "
                + "or a tab in a TabPane.", select, "selector"));

        Map<String, Object> expanded = actionProps("TreeView or TreeTableView node");
        expanded.put("value", prop("string", "Item or row text ('cell | cell')"));
        expanded.put("index", prop("integer", "Visible row index of the item"));
        expanded.put("expanded", prop("boolean", "true to expand (default), false to collapse"));
        t.add(tool("fx_set_expanded", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> Results.text(EndpointClient.post("/expand", ToolHandlers.withSelector(a, "value", "index", "expanded"), base)),
                "Expand or collapse one item of a TreeView/TreeTableView by its text or visible row index. Its "
                + "parents are expanded first. Use fx_tree for the whole tree.", expanded, "selector"));

        Map<String, Object> value = actionProps("Node");
        value.put("value", prop("string", "New value"));
        t.add(tool("fx_set_value", Profile.CORE, Kind.WRITE, RECORDED,
                (a, base) -> Results.text(EndpointClient.post("/value", ToolHandlers.withSelector(a, "value"), base)),
                "Set the value of a Slider, Spinner, DatePicker (ISO date) or ColorPicker (e.g. #ff0000).",
                value, "selector", "value"));

        Map<String, Object> scroll = actionProps("Node");
        scroll.put("amount", prop("number", "Wheel steps, default 1 (negative = up)"));
        t.add(tool("fx_scroll", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> Results.text(EndpointClient.post("/scroll", ToolHandlers.withSelector(a, "amount"), base)),
                "Scroll a ScrollPane, ListView, TableView or TreeView vertically by wheel steps of 10 % of the "
                + "scroll range, without selecting anything. Use fx_scroll_to for a row, node or absolute position. A "
                + "node without a vertical scroll bar fails with NOT_SCROLLABLE.",
                scroll, "selector"));

        Map<String, Object> checked = actionProps("Node");
        checked.put("checked", prop("boolean", "Desired state"));
        t.add(tool("fx_set_checked", Profile.CORE, Kind.WRITE, RECORDED,
                (a, base) -> Results.text(EndpointClient.post("/check", ToolHandlers.withSelector(a, "checked"), base)),
                "Set a CheckBox/ToggleButton/RadioButton to checked or unchecked (fires its action if it changes).",
                checked, "selector", "checked"));

        Map<String, Object> menu = actionProps("MenuBar node (optional, default: first MenuBar)");
        menu.put("menu", prop("string", "Text of the top-level menu"));
        menu.put("item", prop("string", "Text of the menu item"));
        menu.put("path", prop("string", "Full path, e.g. File > Export > PDF"));
        t.add(tool("fx_click_menu", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.clickMenu(a, base),
                "Fire a menu entry without opening the popup: menu and item by text, or path for submenus. selector "
                + "may name a MenuBar or a MenuButton; for a MenuButton, path starts inside its items. Without item "
                + "the menu is only opened.", menu));
    }

    private static void defineRobotAndScreenshotTools(List<Entry> t) {
        t.add(tool("fx_robot_click", Profile.ALL, Kind.WRITE, RECORDED,
                (a, base) -> Results.text(EndpointClient.post("/robotClick", ToolHandlers.pick(a, "window", "x", "y"), base)),
                "Move the REAL mouse and click at scene coordinates of a window. Use only when there is no "
                + "node to address (e.g. inside a WebView or canvas).",
                props("window", "string", "Window index or title:<text>", "x", "number", "Scene x", "y", "number", "Scene y"),
                "x", "y"));
        t.add(tool("fx_robot_drag", Profile.ALL, Kind.WRITE, RECORDED,
                (a, base) -> Results.text(EndpointClient.post("/robotDrag", ToolHandlers.pick(a, "window", "x1", "y1", "x2", "y2"), base)),
                "Drag with the REAL mouse from one scene coordinate to another, e.g. drag and drop or a canvas.",
                props("window", "string", "Window index or title:<text>", "x1", "number", "Start x", "y1", "number", "Start y",
                        "x2", "number", "End x", "y2", "number", "End y"), "x1", "y1", "x2", "y2"));

        Map<String, Object> shot = selectorProps("Only this node (optional)");
        shot.put("window", prop("string", "Window index or title:<text> (default: focused window)"));
        shot.put("x", prop("number", "Crop X"));
        shot.put("y", prop("number", "Crop Y"));
        shot.put("width", prop("number", "Crop width"));
        shot.put("height", prop("number", "Crop height"));
        t.add(tool("fx_screenshot", Profile.CORE, Kind.READ, NOT_RECORDED,
                (a, base) -> ScreenshotTools.screenshot(ToolHandlers.withSelector(a, "window", "x", "y", "width", "height"), base),
                "Take a PNG screenshot of a window or a single node, optionally cropped to a region.", shot));

        Map<String, Object> diff = selectorProps("Only this node (optional)");
        diff.put("window", prop("string", "Window index or title:<text>"));
        diff.put("baseline", prop("string", "Baseline PNG (created if missing or update=true; a replay needs "
                + "updateBaselines=true for that)"));
        diff.put("tolerance", prop("number", "Allowed fraction of differing pixels, default 0.01"));
        diff.put("update", prop("boolean", "Write the screenshot as the new baseline (not recorded, ignored "
                + "in a replay)"));
        diff.put("saveDiff", prop("string", "Optional path for a red/black diff PNG"));
        t.add(tool("fx_screenshot_diff", Profile.STANDARD, Kind.LOCAL, RECORDED,
                (a, base) -> ScreenshotTools.screenshotDiff(a, base),
                "Compare a screenshot with a baseline PNG (pixel diff with tolerance) for visual regression. "
                + "Passing checks are recorded and replayed.", diff, "baseline"));
    }

    private static void defineWaitAndAssertTools(List<Entry> t) {
        Map<String, Object> wait = selectorProps("Node");
        wait.put("timeoutMs", prop("integer", "Default 5000, at most 120000"));
        wait.put("text", prop("string", "Wait for exactly this text"));
        wait.put("value", prop("string", "Wait for exactly this value"));
        wait.put("count", prop("integer", "Wait for this many matching nodes"));
        wait.put("visible", prop("boolean", "Visible in the scene, including its parents"));
        wait.put("enabled", prop("boolean", "Visible and not disabled"));
        wait.put("exists", prop("boolean", "Default true; false waits until the node is gone"));
        wait.put("focused", prop("boolean", "Has focus"));
        wait.put("selected", prop("boolean", "Is selected"));
        wait.put("checked", prop("boolean", "Is checked"));
        wait.put("selectedIndex", prop("integer", "Selected index"));
        wait.put("selectedIndices", prop("string", "Selected indices, e.g. 0,2,3"));
        wait.put("rowCount", prop("integer", "Row count"));
        wait.put("progress", prop("number", "Progress value"));
        wait.put("tooltip", prop("string", "Tooltip text"));
        wait.put("accessibleText", prop("string", "Accessible text"));
        wait.put("property", prop("string", "JavaFX property to compare"));
        wait.put("propertyValue", prop("string", "Expected value of property"));
        t.add(tool("fx_wait_for", Profile.CORE, Kind.READ, RECORDED,
                (a, base) -> ToolHandlers.waitFor(a, base),
                "Wait until a node matches the selector and all given state checks; exists=false waits until it is "
                + "gone. Returns PASS with the elapsed time or a timeout error with the last unmet conditions. Use "
                + "this after an action that changes the UI; use fx_idle for fixed settling and fx_retry to repeat a "
                + "failed call.",
                wait, "selector"));
        t.add(tool("fx_wait_for_window", Profile.STANDARD, Kind.READ, NOT_RECORDED,
                (a, base) -> ToolHandlers.waitForWindow(a, base),
                "Wait until a window with a matching title exists.",
                props("title", "string", "Window title (contains, case-insensitive)", "timeoutMs", "integer", "Default 5000, at most 120000"),
                "title"));

        Map<String, Object> assertion = selectorProps("Node");
        assertion.put("text", prop("string", "Expected text"));
        assertion.put("value", prop("string", "Expected value"));
        assertion.put("exists", prop("boolean", "Default true; false expects no match"));
        assertion.put("count", prop("integer", "Expected number of matching nodes"));
        assertion.put("visible", prop("boolean", "Visible in the scene, including its parents"));
        assertion.put("enabled", prop("boolean", "Is not disabled"));
        assertion.put("checked", prop("boolean", "Is checked"));
        assertion.put("selected", prop("boolean", "Is selected"));
        assertion.put("selectedIndex", prop("integer", "Selected index"));
        assertion.put("selectedIndices", prop("string", "Selected indices, e.g. 0,2,3"));
        assertion.put("rowCount", prop("integer", "Row count"));
        assertion.put("focused", prop("boolean", "Has focus"));
        assertion.put("progress", prop("number", "Progress value"));
        assertion.put("tooltip", prop("string", "Tooltip text"));
        assertion.put("accessibleText", prop("string", "Accessible text"));
        assertion.put("property", prop("string", "JavaFX property to compare"));
        assertion.put("propertyValue", prop("string", "Expected value of property"));
        t.add(tool("fx_assert", Profile.CORE, Kind.READ, NOT_RECORDED,
                (a, base) -> Assertions.assertNode(a),
                "Check once whether a node exists and its text, value, selection or other state is as expected; "
                + "fx_wait_for waits for it instead. Passing assertions are recorded and replayed.",
                assertion, "selector"));
    }

    private static void defineReplayTools(List<Entry> t) {
        Map<String, Object> batchCall = new LinkedHashMap<>();
        batchCall.put("type", "object");
        batchCall.put("properties", props("tool", "string", "Tool name, e.g. fx_click",
                "args", "object", "Arguments of that tool"));
        batchCall.put("required", List.of("tool"));
        Map<String, Object> batch = new LinkedHashMap<>();
        batch.put("calls", Map.of("type", "array", "description", "List of {tool, args} objects", "items", batchCall));
        t.add(tool("fx_batch", Profile.CORE, Kind.WRITE, NOT_RECORDED,
                (a, base) -> ToolHandlers.batch(a),
                "Run several tool calls in order in one request. Each entry of calls is {tool: string, args: "
                + "object}, runs like a normal call, uses the batch's port when it has none, and is recorded during a "
                + "recording. All calls run even if one fails; the result lists ok/FAIL per call and is an error when "
                + "any failed. Nested fx_batch is rejected. Use separate calls when you need an intermediate result.",
                batch, "calls"));

        t.add(tool("fx_record_start", Profile.STANDARD, Kind.LOCAL, NOT_RECORDED,
                (a, base) -> Recorder.startRecording(a),
                "Start recording a plan for fx_replay. source=agent records the tools that change the UI and "
                + "passing fx_assert calls; source=user records real interactions in the app (clicks, text, "
                + "selections, menus). The port is not recorded.",
                props("name", "string", "Plan name (default: recording)",
                        "source", "string", "agent (default) or user")));
        t.add(tool("fx_record_stop", Profile.STANDARD, Kind.LOCAL, NOT_RECORDED,
                (a, base) -> Recorder.stopRecording(a),
                "Stop recording and return the JSON plan, or write it to file. Actions that could not be recorded "
                + "are reported.",
                props("file", "string", "Target JSON file (optional)", "name", "string", "Plan name override")));
        t.add(tool("fx_record_pause", Profile.STANDARD, Kind.LOCAL, NOT_RECORDED,
                (a, base) -> Recorder.pauseRecording(a),
                "Pause the recording: pending text edits are saved and further actions ignored until "
                + "fx_record_resume.", props()));
        t.add(tool("fx_record_resume", Profile.STANDARD, Kind.LOCAL, NOT_RECORDED,
                (a, base) -> Recorder.resumeRecording(a),
                "Resume a paused recording.", props()));
        t.add(tool("fx_record_discard", Profile.STANDARD, Kind.LOCAL, NOT_RECORDED,
                (a, base) -> Recorder.discardRecording(a),
                "Discard the active recording without a plan and report how many steps were dropped.",
                props()));
        t.add(tool("fx_replay", Profile.STANDARD, Kind.WRITE, NOT_RECORDED,
                (a, base) -> ReplayRunner.replay(a),
                "Replay a recorded plan against the running app and report the passed and failed steps. Also a CLI: "
                + "--replay plan.json.",
                props("file", "string", "Plan JSON file",
                        "stopOnError", "boolean", "Stop at the first failing step (default true)",
                        "delayMs", "integer", "Delay between steps in ms (default 300)",
                        "variables", "object", "Values for ${name} placeholders",
                        "retries", "integer", "Retries per failing step (default 0); a step that changes the "
                                + "UI only if nothing happened (NODE_NOT_FOUND, ...)",
                        "screenshotOnFailure", "boolean", "Save fxpilot/failure-step-N.png",
                        "updateBaselines", "boolean", "Write new fx_screenshot_diff baselines (default false: a "
                                + "missing one fails the step)",
                        "junitReport", "string", "Optional JUnit XML report path",
                        "dryRun", "boolean", "Only check the plan, its variables and tools; nothing is sent "
                                + "to the app",
                        "listSteps", "boolean", "Only list the steps (implies dryRun)")));
    }

    private static void defineExtendedTools(List<Entry> t) {
        t.add(tool("fx_exec", Profile.CORE, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.execGeneric(a, base),
                "Run an endpoint operation that has no fx_* tool, or whose tool the active profile hides, e.g. "
                + "tableCell, propertyGet or webQuery. Prefer a listed tool: it validates arguments and reports "
                + "errors more precisely. The same token, deny-list, read-only and dangerous policy applies, and the "
                + "call is recorded for replay. FXPILOT_EXEC=false hides fx_exec; FXPILOT_DANGEROUS=false rejects "
                + "dangerous operations such as webExecute or propertySet. Example: op=tableCell, "
                + "args={selector:\"orders\", row:\"Order=4711\", column:\"State\"}.",
                props("op", "string", "Operation name, e.g. tableCell, or actionStatus "
                        + "(args: actionId of a pending action)", "args", "object",
                        "Operation arguments"), "op"));
        t.add(tool("fx_hotkey", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("hotkey", a, base),
                "Send a key combination such as CTRL+S, CTRL+SHIFT+T or ALT+F4 to the focused node.",
                props("keys", "string", "Key combination", "window", "string", "Window index or title:<text>"), "keys"));
        t.add(tool("fx_clipboard", Profile.ALL, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.clipboard(a, base),
                "Read or write the system clipboard.",
                props("action", "string", "get or set", "text", "string", "Text for set"), "action"));
        t.add(tool("fx_wheel", Profile.ALL, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("wheel", a, base),
                "Fire a real ScrollEvent (mouse wheel) on a node, e.g. for custom scroll handlers.",
                props("selector", "string", "Target node", "deltaX", "number", "Horizontal delta, default 0",
                        "deltaY", "number", "Vertical delta, default 0", "modifiers", "string", "CTRL, SHIFT, ALT, META"),
                "selector"));
        t.add(tool("fx_scroll_to", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("scrollTo", a, base),
                "Scroll to a known position without selecting anything: lists, tables and trees to index, "
                + "ScrollPane to a target node inside it or to vvalue/hvalue, ScrollBar to value. Use fx_scroll for "
                + "relative steps. A node that cannot scroll this way fails with UNSUPPORTED_NODE.",
                props("selector", "string", "Scrollable control", "index", "integer", "Row/index",
                        "row", "integer", "Alias for index", "target", "string", "Target node inside a ScrollPane",
                        "targetWithin", "string", "Limit the target search to this subtree",
                        "targetNth", "string", "Target match index or 'last'",
                        "vvalue", "number", "ScrollPane vertical value 0..1", "hvalue", "number",
                        "ScrollPane horizontal value 0..1", "value", "number", "ScrollBar value"), "selector"));
        t.add(tool("fx_drag", Profile.ALL, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("drag", a, base),
                "Drag with synthetic mouse events from one node to another (drag and drop).",
                props("selector", "string", "Source node", "target", "string", "Target node", "targetWithin", "string",
                        "Limit target search", "targetNth", "string", "Target match index", "steps", "integer",
                        "Intermediate move steps, default 10"), "selector", "target"));
        t.add(tool("fx_focus", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("focus", a, base),
                "Move keyboard focus to a node without clicking it, so no action or selection fires. Use it before "
                + "fx_press_key or fx_hotkey, or to trigger focus-lost validation on the previous field. fx_set_text "
                + "and fx_type focus their field themselves.",
                props("selector", "string", "Node that should receive keyboard focus"), "selector"));
        t.add(tool("fx_popup", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("popup", a, base),
                "Open or close the popup of a ComboBox, ChoiceBox, DatePicker, ColorPicker or MenuButton without "
                + "changing its value, e.g. to read the offered items with fx_get_view. To pick a value use fx_select "
                + "or fx_set_value.",
                props("selector", "string", "Control that owns the popup", "action", "string",
                        "open (default) or close"),
                "selector"));
        t.add(tool("fx_step", Profile.ALL, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("step", a, base),
                "Increment or decrement a Slider, Spinner, DatePicker or ScrollBar.",
                props("selector", "string", "Target control", "amount", "number", "Step amount, default 1"),
                "selector"));
        t.add(tool("fx_text", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("textAction", a, base),
                "Edit part of a TextField/TextArea in place; copy, cut and paste use the system clipboard. Fires "
                + "KEY_RELEASED afterwards. Use fx_set_text to replace the whole text and fx_type to simulate typing. "
                + "copy and cut are refused on PasswordField.",
                props("selector", "string", "TextField or TextArea", "action", "string",
                        "clear, append, selectAll, selectRange, caret, replace, copy, paste or cut",
                        "value", "string", "append/replace: text to insert",
                        "start", "integer", "selectRange/caret/replace: start offset (0-based)",
                        "end", "integer", "selectRange/replace: end offset, exclusive (default: end)"),
                "selector", "action"));
    }

    private static void defineTableAndWidgetTools(List<Entry> t) {
        t.add(tool("fx_select_rows", Profile.ALL, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("selectRows", a, base),
                "Select several rows/items in a ListView, TableView, TreeView or TreeTableView.",
                props("selector", "string", "Target control", "indices", "string", "Comma/space separated indices",
                        "force", "boolean", "Switch a single-selection control to multiple selection (default false)"),
                "selector", "indices"));
        t.add(tool("fx_selection", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.selection(a, base),
                "Set the selection of a ListView, TableView, TreeView or TreeTableView by row index: rows selects "
                + "exactly the given indices, all every row, clear none. Use fx_select for one item by text and "
                + "fx_table action=select for a row by content. Several rows on a single-selection control need "
                + "force=true, which leaves it in multiple-selection mode.",
                props("selector", "string", "ListView, TableView, TreeView or TreeTableView", "action", "string",
                        "rows, all or clear",
                        "indices", "string", "rows: 0-based visible row indices, e.g. 0,2,5",
                        "force", "boolean", "rows: switch a single-selection control to multiple selection"),
                "selector", "action"));
        Map<String, Object> table = props("selector", "string", "Table control", "action", "string",
                "rows, diff, cell, click, lookup, edit, cellSet, sort, column, select, scroll",
                "column", "string", "Column text or index", "value", "string", "Value",
                "clicks", "integer", "click: 1 (default) to select, 2 to start the cell editor, up to 3",
                "button", "string", "click: PRIMARY (default), SECONDARY or MIDDLE",
                "modifiers", "string", "click: CTRL, SHIFT, ALT, META (comma separated)",
                "buttonIndex", "integer", "lookup: index of the button in the cell editor (default 0)",
                "order", "string", "ASCENDING or DESCENDING",
                "where", "string", "rows: return the indices of rows matching "
                        + "Column=Value[;Column=Value] as 'matches'",
                "cells", "boolean", "rows: also return the cells of each row as a list",
                "raw", "boolean", "rows, cell: model values instead of the shown text",
                "from", "integer", "rows: first row index (default 0)",
                "to", "integer", "rows: last row index",
                "limit", "integer", "rows: maximum rows (default 1000, max 5000)",
                "snapshot", "string", "rows: keep the rows under this name; diff: name to compare with "
                        + "(default 'default')",
                "key", "string", "diff: header of the column that identifies a row");
        table.put("row", Map.of("type", List.of("integer", "string"), "description",
                "Row index, or the row's content as Column=Value[;Column=Value]"));
        t.add(tool("fx_table", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.table(a, base),
                "Read, edit and operate a TableView/TreeTableView. Reads: rows, cell, column and diff (rows added, "
                + "removed or changed since a snapshot). Changes: edit, cellSet, sort, select and scroll. Mouse: "
                + "click and lookup (clicks the lookup button of a cell editor). Address rows by content "
                + "(row=Order=4711) so steps survive sorting; no match is ROW_NOT_FOUND, several are NODE_AMBIGUOUS. "
                + "Use fx_selection for multi-selection. Clicking or editing runs the application's own handlers.",
                table, "selector", "action"));
        t.add(tool("fx_tree", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("tree", a, base),
                "Expand or collapse a TreeView/TreeTableView: the whole tree (expandAll, collapseAll; a hidden root "
                + "stays expanded) or one item by text or row index (expand, collapse). Use expandAll before reading "
                + "a tree with fx_get_view, and fx_select to select an item.",
                props("selector", "string", "TreeView or TreeTableView", "action", "string",
                        "expandAll, collapseAll, expand or collapse",
                        "value", "string", "expand/collapse: item or row text ('cell | cell')",
                        "index", "string", "expand/collapse: visible row index (0-based)"), "selector", "action"));
        t.add(tool("fx_tab", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("tab", a, base),
                "Select, close or move one tab of a TabPane, found by index or else by exact text. close works like "
                + "the tab's close button: it fires onCloseRequest, fails if the app vetoes or the tab is not "
                + "closable, then fires onClosed; it is refused when dangerous operations are off "
                + "(FXPILOT_DANGEROUS=false or fxpilot.dangerous=false). Tabs on the deny list are refused.",
                props("selector", "string", "TabPane", "action", "string", "select (default), close or move",
                        "tab", "string", "Exact tab text (used when index is not given)",
                        "index", "integer", "0-based tab position; wins over tab",
                        "to", "integer", "move: 0-based target position (default: last)"), "selector", "action"));
        t.add(tool("fx_accordion", Profile.ALL, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("accordion", a, base),
                "Expand a TitledPane in an Accordion.",
                props("selector", "string", "Accordion", "pane", "string", "Pane text", "index", "integer",
                        "Pane index"), "selector"));
        t.add(tool("fx_pagination", Profile.ALL, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("pagination", a, base),
                "Pagination operations: set, next or prev.",
                props("selector", "string", "Pagination", "action", "string", "set, next or prev",
                        "page", "integer", "Page index"), "selector", "action"));
        t.add(tool("fx_menu", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("menu", a, base),
                "Fire a MenuBar or MenuButton entry by its full path without opening popups. Disabled items fail "
                + "with NODE_DISABLED. Use fx_context_menu for a node's right-click menu. Check the fx_health notes "
                + "for entries with real-world side effects.",
                props("selector", "string", "MenuBar or MenuButton (default: first MenuBar)",
                        "path", "string", "Menu texts, e.g. File > Export > PDF"),
                "path"));
        t.add(tool("fx_context_menu", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.contextMenu(a, base),
                "Request a context menu on a node and optionally fire an item from it.",
                props("selector", "string", "Target node", "item", "string", "Menu item text (optional)"), "selector"));
        t.add(tool("fx_window", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("window", a, base),
                "Window and dialog actions. accept and dismiss press the confirming or cancelling button of a "
                + "dialog, by default the newest modal one; the others act on the focused window unless window is "
                + "given. close fires WINDOW_CLOSE_REQUEST like the title bar's X, so the app can veto it: the result "
                + "then reports stillOpen, and force=true hides the window without asking. move uses x/y, resize "
                + "width/height; absent values stay unchanged.",
                props("window", "string", "Window index or title:<text>", "action", "string",
                        "focus, close, iconify, restore, maximize, unmaximize, move, "
                                + "resize, accept or dismiss",
                        "x", "number", "X", "y", "number", "Y", "width", "number", "Width", "height", "number", "Height",
                        "force", "boolean", "close: hide the window without asking the app"),
                "action"));
    }

    private static void defineContentTools(List<Entry> t) {
        t.add(tool("fx_property", Profile.ALL, Kind.DANGEROUS, RECORDED,
                (a, base) -> ToolHandlers.property(a, base),
                "Read or write a JavaFX bean property or a value from Node.getProperties().",
                props("selector", "string", "Target node", "action", "string", "get or set", "name", "string",
                        "Property name", "value", "string", "New value"), "selector", "action", "name"));
        t.add(tool("fx_web", Profile.ALL, Kind.DANGEROUS, RECORDED,
                (a, base) -> ToolHandlers.web(a, base),
                "WebView bridge: execute JavaScript, query an element, click it or read the HTML.",
                props("selector", "string", "WebView", "action", "string", "execute, query, click or html",
                        "script", "string", "JavaScript", "css", "string", "CSS selector", "property", "string",
                        "DOM property, default outerHTML"), "selector", "action"));
        t.add(tool("fx_chart", Profile.ALL, Kind.READ, NOT_RECORDED,
                (a, base) -> ToolHandlers.exec("chart", a, base),
                "Read chart title, series and data points.",
                props("selector", "string", "Chart node"), "selector"));
        t.add(tool("fx_canvas", Profile.ALL, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.canvas(a, base),
                "Canvas pixel read or synthetic click at local coordinates.",
                props("selector", "string", "Canvas", "action", "string", "pixel or click", "x", "number", "X",
                        "y", "number", "Y"), "selector", "action"));
        t.add(tool("fx_media", Profile.ALL, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.media(a, base),
                "MediaView actions: play, pause, stop, seek, volume, mute, rate or status.",
                props("selector", "string", "MediaView", "action", "string", "Media action", "value", "string",
                        "Action value"), "selector", "action"));
        t.add(tool("fx_image", Profile.ALL, Kind.DANGEROUS, NOT_RECORDED,
                (a, base) -> ToolHandlers.exec("image", a, base),
                "Save the image of an ImageView as a PNG file. An existing file is only replaced with overwrite=true.",
                props("selector", "string", "ImageView", "file", "string", "Target PNG file",
                        "overwrite", "boolean", "Replace an existing file"), "selector", "file"));
        t.add(tool("fx_tooltip", Profile.ALL, Kind.READ, NOT_RECORDED,
                (a, base) -> ToolHandlers.exec("tooltip", a, base),
                "Read the tooltip text of a control.",
                props("selector", "string", "Target node"), "selector"));
    }

    private static void defineUtilityTools(List<Entry> t) {
        t.add(tool("fx_idle", Profile.STANDARD, Kind.READ, NOT_RECORDED,
                (a, base) -> ToolHandlers.exec("idle", a, base),
                "Wait for the FX thread to process queued work (best effort).", props()));
        t.add(tool("fx_retry", Profile.STANDARD, Kind.WRITE, NOT_RECORDED,
                (a, base) -> ToolHandlers.retryTool(a),
                "Call a tool repeatedly until it succeeds or the attempts are used up. A tool that changes the UI "
                + "is retried only after errors that show nothing happened (NODE_NOT_FOUND, NODE_DISABLED, ...), so a "
                + "click that failed half-way cannot fire twice; force=true retries every error.",
                props("tool", "string", "Tool name", "args", "object", "Tool arguments",
                        "attempts", "integer", "Maximum attempts, default 3",
                        "delayMs", "integer", "Delay between attempts, default 300",
                        "force", "boolean", "Retry after every error (default false)"),
                "tool"));
    }
    /** Props shared by every selector-based tool. */
    private static Map<String, Object> selectorProps(String selectorDescription) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("selector", prop("string", selectorDescription + SELECTOR_FORMS));
        m.put("within", prop("string", "Search only inside this selector"));
        m.put("nth", prop("string", "Match index (default 0) or 'last'"));
        return m;
    }

    /** Props of the tools that act on a node; reads ignore these three, so they do not offer them. */
    private static Map<String, Object> actionProps(String selectorDescription) {
        Map<String, Object> m = selectorProps(selectorDescription);
        m.put("requireVisible", prop("boolean", "Fail if hidden"));
        m.put("requireEnabled", prop("boolean", "Fail if disabled"));
        m.put("settleMs", prop("integer", "Also report dialogs that open within this many ms (max 10000)"));
        return m;
    }

    private static Map<String, Object> commitProp() {
        return prop("string", "Then: enter, tab or focus (leave the field); default none");
    }

    private static Map<String, Object> sensitiveProp() {
        return prop("boolean", "The text is a secret: a recording stores a ${variable} instead");
    }

    private static Map<String, Object> prop(String type, String description) {
        return Map.of("type", type, "description", description);
    }    private static Entry tool(String name, Profile profile, Kind kind, boolean recorded, Handler handler,
            String description, Map<String, Object> properties, String... required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        properties.put("port", Map.of("type", "integer", "description", "App port (default: FXPILOT_URL)"));
        schema.put("properties", properties);
        if (required.length > 0) {
            schema.put("required", List.of(required));
        }
        Map<String, Object> annotations = new LinkedHashMap<>();
        annotations.put("readOnlyHint", kind == Kind.READ);
        annotations.put("destructiveHint", kind == Kind.WRITE || kind == Kind.DANGEROUS);
        annotations.put("idempotentHint", kind == Kind.READ);
        annotations.put("openWorldHint", false);
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("name", name);
        t.put("description", description);
        t.put("inputSchema", schema);
        t.put("annotations", annotations);
        return new Entry(name, profile, kind, recorded, handler, t);
    }
    /** props(name, type, description, name, type, description, ...) */
    static Map<String, Object> props(String... spec) {
        if (spec.length % 3 != 0) {
            throw new IllegalArgumentException("props() needs name/type/description triples, got " + spec.length + " arguments");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < spec.length; i += 3) {
            m.put(spec[i], Map.of("type", spec[i + 1], "description", spec[i + 2]));
        }
        return m;
    }
}