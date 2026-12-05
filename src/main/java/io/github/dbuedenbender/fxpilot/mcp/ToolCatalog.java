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

import io.github.dbuedenbender.fxpilot.internal.Json;

import java.io.IOException;
import java.net.ConnectException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.*;

/**
 * The MCP tools as one registry: each entry holds the definition shown by {@code tools/list}, the profile
 * it belongs to, what it does to the app (which drives the MCP annotations and {@code FXPILOT_DANGEROUS}),
 * whether it is recorded, and its handler.
 */
final class ToolCatalog {

    /**
     * Which tools {@code tools/list} offers ({@code FXPILOT_TOOLS=core|standard|all}, default standard). Every
     * endpoint operation stays reachable through {@code fx_exec}, which is part of every profile.
     */
    enum Profile { CORE, STANDARD, ALL }

    /** What a tool does to the app. */
    enum Kind {
        /** Only reads the UI. */
        READ,
        /** Writes only FxPilot's own state or files (plans, baselines). */
        LOCAL,
        /** Drives the UI; the app may have real side effects. */
        WRITE,
        /** JavaScript, reflective setters or file writes; hidden with {@code FXPILOT_DANGEROUS=false}. */
        DANGEROUS
    }

    interface Handler {
        Map<String, Object> call(Map<String, Object> args, String base) throws Exception;
    }

    static final class Entry {
        final String name;
        final Profile profile;
        final Kind kind;
        final boolean recorded;
        final Handler handler;
        final Map<String, Object> definition;

        Entry(String name, Profile profile, Kind kind, boolean recorded, Handler handler, Map<String, Object> definition) {
            this.name = name;
            this.profile = profile;
            this.kind = kind;
            this.recorded = recorded;
            this.handler = handler;
            this.definition = definition;
        }
    }

    private static final boolean RECORDED = true;
    private static final boolean NOT_RECORDED = false;

    /** Endpoint operations that {@code FXPILOT_DANGEROUS=false} rejects, like {@code fxpilot.dangerous} on the endpoint. */
    static final Set<String> DANGEROUS_OPS = Set.of("propertySet", "webExecute", "image");

    /** WebView operations that execute JavaScript but are classified as read/write on the endpoint. */
    private static final Set<String> WEB_SCRIPT_OPS = Set.of("webQuery", "webHtml", "webClick");

    private static final Map<String, Entry> ENTRIES = new LinkedHashMap<>();

    static {
        for (Entry e : define()) {
            if (ENTRIES.put(e.name, e) != null) {
                throw new IllegalStateException("duplicate tool " + e.name);
            }
        }
    }

    private static volatile Profile profile = parseProfile(System.getenv("FXPILOT_TOOLS"));
    private static volatile boolean dangerousAllowed = !"false".equalsIgnoreCase(
            String.valueOf(System.getenv("FXPILOT_DANGEROUS")).trim());
    /**
     * {@code FXPILOT_EXEC=false} hides fx_exec, which reaches every endpoint operation and so bypasses the tool
     * profile. On by default in 1.x for compatibility.
     */
    private static volatile boolean execAllowed = !"false".equalsIgnoreCase(
            String.valueOf(System.getenv("FXPILOT_EXEC")).trim());

    private ToolCatalog() {
    }

    static Profile parseProfile(String raw) {
        if (raw == null || raw.isBlank()) {
            return Profile.STANDARD;
        }
        try {
            return Profile.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            System.err.println("[fxpilot] unknown FXPILOT_TOOLS='" + raw + "', using standard (core, standard, all)");
            return Profile.STANDARD;
        }
    }

    /** For tests; the server reads FXPILOT_TOOLS and FXPILOT_DANGEROUS at startup. */
    static void configure(Profile newProfile, boolean allowDangerous) {
        profile = newProfile;
        dangerousAllowed = allowDangerous;
    }

    /** For tests; the server reads FXPILOT_EXEC at startup. */
    static void configureExec(boolean allowExec) {
        execAllowed = allowExec;
    }

    static boolean execAllowed() {
        return execAllowed;
    }

    static Profile profile() {
        return profile;
    }

    static boolean enabled(Entry e) {
        return e.profile.ordinal() <= profile.ordinal() && (e.kind != Kind.DANGEROUS || dangerousAllowed)
                && (execAllowed || !"fx_exec".equals(e.name));
    }

    /** Definitions for {@code tools/list}: the tools of the active profile. */
    static List<Object> list() {
        List<Object> out = new ArrayList<>();
        for (Entry e : ENTRIES.values()) {
            if (enabled(e)) {
                out.add(e.definition);
            }
        }
        return out;
    }

    static Collection<Entry> entries() {
        return Collections.unmodifiableCollection(ENTRIES.values());
    }

    static boolean isRecorded(String tool) {
        Entry e = ENTRIES.get(tool);
        return e != null && e.recorded;
    }

    /** The entry of a tool, or null for an unknown name. */
    static Entry entry(String tool) {
        return ENTRIES.get(tool);
    }

    private static List<Entry> define() {
        List<Entry> t = new ArrayList<>();
        t.add(tool("fx_health", Profile.CORE, Kind.READ, NOT_RECORDED,
                (a, base) -> Results.text(EndpointClient.get("/health", a, base)),
                "Check whether the JavaFX app is running with the FxPilot endpoint enabled. Returns window "
                + "titles and app-specific notes/warnings. Call this first.", props()));
        t.add(tool("fx_list_windows", Profile.CORE, Kind.READ, NOT_RECORDED,
                (a, base) -> Results.text(EndpointClient.get("/windows", a, base)),
                "List all showing windows (main stage, dialogs, popups) with index, title and bounds.", props()));

        Map<String, Object> tree = selectorProps("Only return the subtree of this node (optional)");
        tree.put("window", prop("string", "Window index or title:<text> (default: focused window)"));
        tree.put("full", prop("boolean", "Include skin internals of controls"));
        tree.put("maxDepth", prop("integer", "Maximum depth (default 50)"));
        t.add(tool("fx_get_tree", Profile.STANDARD, Kind.READ, NOT_RECORDED,
                (a, base) -> Results.text(EndpointClient.get("/tree", ToolHandlers.withSelector(a, "window", "full", "maxDepth"), base)),
                "Get the scene graph of a window as JSON: type, id (fx:id), text, value, items, selected, bounds. "
                + "TableView/TreeView nodes also include columns and rows. Controls are not expanded into their skin internals "
                + "unless full=true.", tree));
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
                selectorProps("fx:id, CSS selector, text=<label> or role=<name>"), "selector"));

        Map<String, Object> find = selectorProps("fx:id, CSS selector, text=<label>, text*=<part> or role=<name>");
        find.put("limit", prop("integer", "Max nodes to return (default 20, max 200)"));
        t.add(tool("fx_find", Profile.CORE, Kind.READ, NOT_RECORDED,
                (a, base) -> Results.text(EndpointClient.get("/matches", ToolHandlers.withSelector(a, "limit"), base)),
                "List all nodes matching a selector with count, type, id and text. Use it to disambiguate "
                + "selectors and to assert how many items exist.", find, "selector"));

        Map<String, Object> click = selectorProps("fx:id, CSS selector, text=<label> or role=<name>");
        click.put("clicks", prop("integer", "1 (default) or 2 for a double click, e.g. to start inline editing"));
        click.put("button", prop("string", "PRIMARY (default), SECONDARY or MIDDLE"));
        click.put("mode", prop("string", "fire (default, fires ButtonBase) or mouse (full mouse event pipeline)"));
        click.put("modifiers", prop("string", "CTRL, SHIFT, ALT, META (comma separated)"));
        click.put("requireVisible", prop("boolean", "Fail when the node is hidden"));
        click.put("requireEnabled", prop("boolean", "Fail when the node is disabled"));
        t.add(tool("fx_click", Profile.CORE, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("click", a, base),
                "Click a node. Buttons are fired by default; mode=mouse sends synthetic press/release/click. "
                + "button=SECONDARY opens context menus, modifiers=CTRL enables multi-select. clicks=2 starts inline editing. "
                + "Check the notes from fx_health for buttons with real-world side effects before clicking.", click, "selector"));

        t.add(tool("fx_hover", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> Results.text(EndpointClient.post("/hover", ToolHandlers.withSelector(a), base)),
                "Move the synthetic mouse over a node (MOUSE_ENTERED/MOUSE_MOVED) to trigger hover handlers.",
                selectorProps("fx:id, CSS selector, text=<label> or role=<name>"), "selector"));

        Map<String, Object> setText = selectorProps("Target text input");
        setText.put("text", prop("string", "New text"));
        setText.put("commit", commitProp());
        setText.put("typed", prop("boolean", "Clear the field and type the text key by key, for fields that react only "
                + "to typed input (e.g. filters or auto-completion)"));
        setText.put("sensitive", sensitiveProp());
        t.add(tool("fx_set_text", Profile.CORE, Kind.WRITE, RECORDED,
                (a, base) -> Results.text(EndpointClient.post("/setText",
                        ToolHandlers.withSelector(a, "text", "commit", "typed"), base)),
                "Replace the text of a TextField/TextArea and fire a KEY_RELEASED event so onKeyReleased handlers run. "
                + "Many forms only take a value on ENTER or when the field loses focus: use commit=enter|tab|focus.",
                setText, "selector", "text"));

        Map<String, Object> type = selectorProps("Target text input");
        type.put("text", prop("string", "Text to type"));
        type.put("commit", commitProp());
        type.put("sensitive", sensitiveProp());
        t.add(tool("fx_type", Profile.CORE, Kind.WRITE, RECORDED,
                (a, base) -> Results.text(EndpointClient.post("/type", ToolHandlers.withSelector(a, "text", "commit"), base)),
                "Type text character by character (KEY_PRESSED/KEY_TYPED/KEY_RELEASED) at the end of a "
                + "TextField/TextArea, for filters, auto-completion and handlers that expect real key events. Use "
                + "fx_set_text to replace the whole text at once, and fx_text for clear, append, select or replace "
                + "actions. commit=enter|tab|focus commits the value afterwards; sensitive=true records a "
                + "${password} variable instead of the text.",
                type, "selector", "text"));

        Map<String, Object> key = selectorProps("Target node (optional, default: focused node)");
        key.put("key", prop("string", "KeyCode name, e.g. ENTER, TAB, ESCAPE, F2"));
        key.put("modifiers", prop("string", "CTRL, SHIFT, ALT, META (comma separated)"));
        key.put("window", prop("string", "Window index or title:<text> for the focused node"));
        t.add(tool("fx_press_key", Profile.CORE, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("pressKey", a, base),
                "Send a key press/release, optionally with modifiers. Without a selector the focused node "
                + "(or the scene root) gets the event, so ESCAPE/ENTER also reach dialog and accelerator handlers.", key, "key"));

        Map<String, Object> select = selectorProps("Target node");
        select.put("value", prop("string", "Item text or table row text ('cell | cell')"));
        select.put("index", prop("integer", "Item or row index"));
        t.add(tool("fx_select", Profile.CORE, Kind.WRITE, RECORDED,
                (a, base) -> Results.text(EndpointClient.post("/select", ToolHandlers.withSelector(a, "value", "index"), base)),
                "Select an item in a ComboBox, ChoiceBox, ListView, TableView, TreeView or TreeTableView, "
                + "or a tab in a TabPane.", select, "selector"));

        Map<String, Object> expanded = selectorProps("TreeView or TreeTableView node");
        expanded.put("value", prop("string", "Item text or row text ('cell | cell')"));
        expanded.put("index", prop("integer", "Visible row index of the item"));
        expanded.put("expanded", prop("boolean", "true to expand (default), false to collapse"));
        t.add(tool("fx_set_expanded", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> Results.text(EndpointClient.post("/expand", ToolHandlers.withSelector(a, "value", "index", "expanded"), base)),
                "Expand or collapse an item of a TreeView/TreeTableView by item or row text, or by "
                + "visible row index. Parents are expanded automatically first.", expanded, "selector"));

        Map<String, Object> value = selectorProps("Target node");
        value.put("value", prop("string", "New value"));
        t.add(tool("fx_set_value", Profile.CORE, Kind.WRITE, RECORDED,
                (a, base) -> Results.text(EndpointClient.post("/value", ToolHandlers.withSelector(a, "value"), base)),
                "Set the value of a Slider, Spinner, DatePicker (ISO date) or ColorPicker (e.g. #ff0000).",
                value, "selector", "value"));

        Map<String, Object> scroll = selectorProps("Target node");
        scroll.put("amount", prop("number", "Wheel steps, default 1 (negative = up)"));
        t.add(tool("fx_scroll", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> Results.text(EndpointClient.post("/scroll", ToolHandlers.withSelector(a, "amount"), base)),
                "Scroll a scrollable node (ScrollPane, ListView, TableView, TreeView) vertically by a relative "
                + "number of wheel steps: amount defaults to 1, one step moves 10 % of the scroll range and a "
                + "negative amount scrolls up. Use fx_scroll_to instead to bring a row, node or absolute value into "
                + "view. The action changes the scroll position and can fire the control's scroll handlers; it does "
                + "not select or activate anything. A node without a vertical scroll bar fails with NOT_SCROLLABLE.",
                scroll, "selector"));

        Map<String, Object> checked = selectorProps("Target node");
        checked.put("checked", prop("boolean", "Desired state"));
        t.add(tool("fx_set_checked", Profile.CORE, Kind.WRITE, RECORDED,
                (a, base) -> Results.text(EndpointClient.post("/check", ToolHandlers.withSelector(a, "checked"), base)),
                "Set a CheckBox/ToggleButton/RadioButton to checked or unchecked (fires its action if it changes).",
                checked, "selector", "checked"));

        Map<String, Object> menu = selectorProps("MenuBar node (optional, default: first MenuBar)");
        menu.put("menu", prop("string", "Text of the top-level menu"));
        menu.put("item", prop("string", "Text of the menu item"));
        menu.put("path", prop("string", "Full path, e.g. File > Export > PDF"));
        t.add(tool("fx_click_menu", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.clickMenu(a, base),
                "Fire a menu entry without opening the popup: pick the top-level menu and item by text, "
                + "or use path for nested submenus. Leave item out to just open the menu.", menu));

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
        shot.put("x", prop("number", "Optional crop X"));
        shot.put("y", prop("number", "Optional crop Y"));
        shot.put("width", prop("number", "Optional crop width"));
        shot.put("height", prop("number", "Optional crop height"));
        t.add(tool("fx_screenshot", Profile.CORE, Kind.READ, NOT_RECORDED,
                (a, base) -> ToolHandlers.screenshot(ToolHandlers.withSelector(a, "window", "x", "y", "width", "height"), base),
                "Take a PNG screenshot of a window or a single node, optionally cropped to a region.", shot));

        Map<String, Object> diff = selectorProps("Only this node (optional)");
        diff.put("window", prop("string", "Window index or title:<text>"));
        diff.put("baseline", prop("string", "Path to the baseline PNG (created if missing or update=true)"));
        diff.put("tolerance", prop("number", "Allowed fraction of differing pixels, default 0.01"));
        diff.put("update", prop("boolean", "Write the current screenshot as the new baseline"));
        diff.put("saveDiff", prop("string", "Optional path for a red/black diff PNG"));
        t.add(tool("fx_screenshot_diff", Profile.STANDARD, Kind.LOCAL, RECORDED,
                (a, base) -> ToolHandlers.screenshotDiff(a, base),
                "Compare a screenshot with a baseline PNG (pixel diff with tolerance). Use it for "
                + "visual regression; passing checks are recorded and replayed.", diff, "baseline"));

        Map<String, Object> wait = selectorProps("Target node");
        wait.put("timeoutMs", prop("integer", "Default 5000, at most 120000"));
        wait.put("text", prop("string", "Wait until text equals this"));
        wait.put("value", prop("string", "Wait until value equals this"));
        wait.put("count", prop("integer", "Wait until this many nodes match"));
        wait.put("visible", prop("boolean", "Require visibility"));
        wait.put("enabled", prop("boolean", "Require visible and not disabled"));
        wait.put("exists", prop("boolean", "Default true; false waits until the node disappears"));
        wait.put("focused", prop("boolean", "Require focus"));
        wait.put("selected", prop("boolean", "Require selected state"));
        wait.put("checked", prop("boolean", "Require checked state"));
        wait.put("selectedIndex", prop("integer", "Require this selected index"));
        wait.put("selectedIndices", prop("string", "Require these selected indices"));
        wait.put("rowCount", prop("integer", "Require this row count"));
        wait.put("progress", prop("number", "Require this progress value"));
        wait.put("tooltip", prop("string", "Require this tooltip text"));
        wait.put("accessibleText", prop("string", "Require this accessible text"));
        t.add(tool("fx_wait_for", Profile.CORE, Kind.READ, RECORDED,
                (a, base) -> ToolHandlers.waitFor(a, base),
                "Wait until a node matches the selector and the supplied state checks, polling every 200 ms. "
                + "Checks include text, value, count, visible, enabled, focused, selected, checked, "
                + "selectedIndex(es), rowCount, progress, tooltip and accessibleText; exists=false waits until the "
                + "node disappears. timeoutMs defaults to 5000 and is capped at 120000. Returns PASS with the "
                + "elapsed time or a timeout error with the last unmet conditions. Use this after an action that "
                + "changes the UI; for fixed settling use fx_idle, and for repeating a failed call use fx_retry.",
                wait, "selector"));
        t.add(tool("fx_wait_for_window", Profile.STANDARD, Kind.READ, NOT_RECORDED,
                (a, base) -> ToolHandlers.waitForWindow(a, base),
                "Wait until a window with a matching title exists.",
                props("title", "string", "Window title (contains, case-insensitive)", "timeoutMs", "integer", "Default 5000, at most 120000"),
                "title"));

        Map<String, Object> assertion = selectorProps("Target node");
        assertion.put("text", prop("string", "Expected text"));
        assertion.put("value", prop("string", "Expected value"));
        assertion.put("exists", prop("boolean", "Default true; false expects no match"));
        assertion.put("count", prop("integer", "Expected number of matching nodes"));
        assertion.put("visible", prop("boolean", "Expected visibility"));
        assertion.put("enabled", prop("boolean", "Expected enabled state"));
        assertion.put("checked", prop("boolean", "Expected selected state"));
        assertion.put("selected", prop("boolean", "Expected selected state (toggles/lists)"));
        assertion.put("selectedIndex", prop("integer", "Expected selected index"));
        assertion.put("selectedIndices", prop("string", "Expected selected indices, e.g. 0,2,3"));
        assertion.put("rowCount", prop("integer", "Expected row count"));
        assertion.put("focused", prop("boolean", "Expected focus"));
        assertion.put("progress", prop("number", "Expected progress"));
        assertion.put("tooltip", prop("string", "Expected tooltip text"));
        assertion.put("accessibleText", prop("string", "Expected accessible text"));
        assertion.put("property", prop("string", "JavaFX property name to read"));
        assertion.put("propertyValue", prop("string", "Expected property value"));
        t.add(tool("fx_assert", Profile.CORE, Kind.READ, NOT_RECORDED,
                (a, base) -> Recorder.assertNode(a),
                "Check a node's state: exists, text, value, count, visible, enabled, checked, selection, "
                + "rowCount, focus, progress, tooltip and accessible text. Passing assertions are recorded and replayed.",
                assertion, "selector"));

        t.add(tool("fx_batch", Profile.CORE, Kind.WRITE, NOT_RECORDED,
                (a, base) -> ToolHandlers.batch(a),
                "Run several tool calls in one request, in order, on the same endpoint. calls is a list of "
                + "{tool: string, args: object}; each entry is executed like a normal tool call, accepts the "
                + "batch's port when the entry has none, and is recorded during recording. All calls run even if "
                + "one fails; the summary lists ok/FAIL per step and the result is an error when at least one "
                + "failed. Nested fx_batch is rejected. Use fx_batch to keep a multi-step interaction compact; use "
                + "separate calls when you need to inspect an intermediate result first.",
                props("calls", "array", "List of {tool, args} objects"), "calls"));

        t.add(tool("fx_record_start", Profile.STANDARD, Kind.LOCAL, NOT_RECORDED,
                (a, base) -> Recorder.startRecording(a),
                "Start recording a replayable plan. Captures mutating tools and passing fx_assert "
                + "calls; the port argument is not recorded.",
                props("name", "string", "Plan name (default: recording)")));
        t.add(tool("fx_record_stop", Profile.STANDARD, Kind.LOCAL, NOT_RECORDED,
                (a, base) -> Recorder.stopRecording(a),
                "Stop recording and return the JSON plan, or write it to a file when 'file' is given.",
                props("file", "string", "Target JSON file (optional)", "name", "string", "Plan name override")));
        t.add(tool("fx_replay", Profile.STANDARD, Kind.WRITE, NOT_RECORDED,
                (a, base) -> Recorder.replay(a),
                "Replay a recorded plan against the running app. Stops at the first failing step by default "
                + "and reports passed/failed steps. Supports ${variables}, per-step retries, failure screenshots and JUnit XML. "
                + "Also available as CLI: --replay plan.json.",
                props("file", "string", "Plan JSON file", "stopOnError", "boolean", "Default true",
                        "delayMs", "integer", "Delay between steps in ms (default 300)",
                        "variables", "object", "Values for ${name} placeholders",
                        "retries", "integer", "Retries per step (default 0)",
                        "screenshotOnFailure", "boolean", "Save fxpilot/failure-step-N.png",
                        "junitReport", "string", "Optional JUnit XML report path",
                        "dryRun", "boolean", "Only check the plan and its variables; nothing is sent to the app",
                        "listSteps", "boolean", "Only list the steps (implies dryRun)")));

        t.add(tool("fx_exec", Profile.CORE, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.execGeneric(a, base),
                "Fallback for endpoint operations that have no dedicated fx_* tool. Prefer the dedicated tool "
                + "when one exists, because it validates arguments and reports errors more precisely. Use fx_exec for "
                + "extended operations such as tableCell, propertyGet or webQuery, or when the active tool profile "
                + "hides a tool that is still needed. op names the endpoint operation; args holds that operation's "
                + "parameters. The endpoint applies the same token, deny-list, read-only and dangerous policy as a "
                + "dedicated tool, and recording captures the call for replay. FXPILOT_EXEC=false hides fx_exec; "
                + "FXPILOT_DANGEROUS=false rejects dangerous operations such as webExecute or propertySet. "
                + "Example: op=tableCell, args={selector:\"orders\", row:\"Order=4711\", column:\"State\"}.",
                props("op", "string", "Operation name, e.g. tableCell, propertyGet, webQuery", "args", "object",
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
                "Scroll absolutely instead of by wheel steps. For ListView/TableView/TreeView/TreeTableView, index "
                + "(or its alias row) scrolls to a row. For ScrollPane, target brings a node inside it into view "
                + "(narrow the match with targetWithin/targetNth), while vvalue and hvalue set the 0..1 position "
                + "directly. For ScrollBar, value sets the bar position. Use fx_scroll for relative scrolling; use "
                + "fx_scroll_to when the row, target node or exact position is known. Scrolling changes only the "
                + "scroll position, can recycle virtualized cells and fire layout/scroll handlers, and does not "
                + "select. A node that cannot scroll this way fails with UNSUPPORTED_NODE.",
                props("selector", "string", "Scrollable control", "index", "integer", "Row/index",
                        "row", "integer", "Alias for index", "target", "string", "Target node inside a ScrollPane",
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
                "Move keyboard focus to a node (requestFocus) without clicking it, so no action or selection "
                + "fires. Use it before fx_press_key or fx_hotkey, which act on the focused node, or to trigger "
                + "focus-lost validation on the field that had focus. To click use fx_click; to enter text use "
                + "fx_set_text or fx_type, which focus the field themselves.",
                props("selector", "string", "Node that should receive keyboard focus"), "selector"));
        t.add(tool("fx_popup", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("popup", a, base),
                "Open or close the drop-down popup of a ComboBox, ChoiceBox, DatePicker, ColorPicker or MenuButton "
                + "without changing its value. Use it to inspect the offered items (then fx_get_view) or to close a "
                + "popup left open. To pick a value use fx_select (ComboBox/ChoiceBox) or fx_set_value "
                + "(DatePicker/ColorPicker) instead.",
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
                "Edit part of a TextField/TextArea in place: clear, append (value), selectAll, selectRange "
                + "(start..end), caret (move to start), replace (start..end with value; end defaults to the text "
                + "length), copy, cut or paste via the system clipboard. Fires KEY_RELEASED afterwards so "
                + "onKeyReleased handlers run. To replace the whole text use fx_set_text; to simulate typing use "
                + "fx_type. copy and cut are refused on PasswordField.",
                props("selector", "string", "TextField or TextArea", "action", "string",
                        "clear, append, selectAll, selectRange, caret, replace, copy, paste or cut",
                        "value", "string", "append/replace: text to insert",
                        "start", "integer", "selectRange/caret/replace: start offset (0-based)",
                        "end", "integer", "selectRange/replace: end offset, exclusive (default: text length)"),
                "selector", "action"));
        t.add(tool("fx_select_rows", Profile.ALL, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("selectRows", a, base),
                "Select several rows/items in a ListView, TableView, TreeView or TreeTableView.",
                props("selector", "string", "Target control", "indices", "string", "Comma/space separated indices",
                        "force", "boolean", "Switch a single-selection control to multiple selection (default false)"),
                "selector", "indices"));
        t.add(tool("fx_selection", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.selection(a, base),
                "Set the selection of a ListView, TableView, TreeView or TreeTableView by row index: rows replaces "
                + "the selection with the given indices, all selects every row, clear empties it. Use it for "
                + "multi-selection or to clear; to select one item by its text use fx_select, and to select a table "
                + "row by content use fx_table action=select. Several rows on a single-selection control fail unless "
                + "force=true, which switches the control to multiple selection and leaves it that way.",
                props("selector", "string", "ListView, TableView, TreeView or TreeTableView", "action", "string",
                        "rows, all or clear",
                        "indices", "string", "rows: 0-based visible row indices, comma or space separated, e.g. 0,2,5",
                        "force", "boolean", "rows: switch a single-selection control to multiple selection"),
                "selector", "action"));
        Map<String, Object> table = props("selector", "string", "Table control", "action", "string",
                "rows, diff, cell, click, lookup, edit, cellSet, sort, column, select, scroll",
                "column", "string", "Column text or index", "value", "string", "Value",
                "clicks", "integer", "click: 1 (default) to select, 2 to start the cell editor, up to 3",
                "button", "string", "click: PRIMARY (default), SECONDARY or MIDDLE",
                "buttonIndex", "integer", "lookup: index of the button in the cell editor (default 0)",
                "order", "string", "ASCENDING or DESCENDING",
                "where", "string", "rows: report the indices of rows matching Column=Value[;Column=Value] as 'matches'",
                "cells", "boolean", "rows: also return the cells of each row as a list",
                "from", "integer", "rows: first row index (default 0)",
                "to", "integer", "rows: last row index",
                "limit", "integer", "rows: maximum rows (default 1000, max 5000)",
                "snapshot", "string", "rows: keep the rows under this name for a later diff; diff: name to compare "
                        + "with (default 'default')",
                "key", "string", "diff: header of a column that identifies a row, so re-sorted rows count as unchanged");
        table.put("row", Map.of("type", List.of("integer", "string"), "description",
                "Row index, or the row's content as Column=Value[;Column=Value] (stays valid when the app re-sorts)"));
        t.add(tool("fx_table", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.table(a, base),
                "TableView/TreeTableView access, edits and cell interaction. Reads: rows (all, filtered by where, "
                + "paged with from/to/limit, optionally with cells, or kept as a named snapshot), diff "
                + "(added/removed/changed/unchanged rows since a snapshot, matched by key or index), cell and column. "
                + "Changes: edit, cellSet, sort, select and scroll. Mouse: click (1 selects, 2 starts the cell editor "
                + "and names it) and lookup (opens a cell editor with a lookup button and clicks it). Address rows by "
                + "content (row=Order=4711) so steps survive sorting and inserted rows; no match is ROW_NOT_FOUND, "
                + "several are NODE_AMBIGUOUS. Use fx_select for one ListView/TreeView item, fx_selection for "
                + "multi-selection, fx_click for buttons and fx_set_text for fields; use fx_table only for "
                + "table-specific work. Clicking or editing runs the application's own handlers.",
                table, "selector", "action"));
        t.add(tool("fx_tree", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("tree", a, base),
                "Expand or collapse a TreeView/TreeTableView: expandAll and collapseAll act on the whole tree "
                + "(a hidden root stays expanded); expand and collapse act on one item found by value (item text) "
                + "or index (visible row). Use expandAll before reading a tree with fx_get_tree or fx_get_view. "
                + "fx_set_expanded does the same for a single item; to select an item use fx_select.",
                props("selector", "string", "TreeView or TreeTableView", "action", "string",
                        "expandAll, collapseAll, expand or collapse",
                        "value", "string", "expand/collapse: item text or row text ('cell | cell')",
                        "index", "string", "expand/collapse: visible row index (0-based)"), "selector", "action"));
        t.add(tool("fx_tab", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("tab", a, base),
                "Act on one tab of a TabPane, found by index or, if index is absent or out of range, by exact tab "
                + "text. select shows the tab (same as fx_select on the TabPane). close behaves like the tab's close "
                + "button: it fires onCloseRequest, fails if the app vetoes or the tab is not closable, then removes "
                + "the tab and fires onClosed; it is refused when dangerous operations are off "
                + "(FXPILOT_DANGEROUS=false or fxpilot.dangerous=false). move reorders the tab to "
                + "position 'to' (default: last) without closing it. Tabs on the deny list are refused.",
                props("selector", "string", "TabPane", "action", "string", "select (default), close or move",
                        "tab", "string", "Exact tab text (used when index is not given)",
                        "index", "integer", "0-based tab position; takes precedence over tab",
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
                "Fire a MenuBar entry by its full path ('File > Export > PDF'), descending into nested submenus "
                + "without opening popups. Disabled items fail with NODE_DISABLED. fx_click_menu does the same and "
                + "also accepts menu + item separately or just opens a menu; for a node's right-click menu use "
                + "fx_context_menu. Check the fx_health notes for menu entries with real-world side effects.",
                props("selector", "string", "MenuBar (default: the first MenuBar in the app)",
                        "path", "string", "Menu texts separated by '>', e.g. File > Export > PDF"),
                "path"));
        t.add(tool("fx_context_menu", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.contextMenu(a, base),
                "Request a context menu on a node and optionally fire an item from it.",
                props("selector", "string", "Target node", "item", "string", "Menu item text (optional)"), "selector"));
        t.add(tool("fx_window", Profile.STANDARD, Kind.WRITE, RECORDED,
                (a, base) -> ToolHandlers.exec("window", a, base),
                "Window and dialog actions: focus, close, iconify, restore, maximize, unmaximize, move, resize, "
                + "accept and dismiss. window selects a window by index or title:<text>; without it, most actions use "
                + "the focused window, while accept and dismiss use the newest modal dialog. move uses x/y and "
                + "resize width/height; absent values keep the current geometry. close fires WINDOW_CLOSE_REQUEST "
                + "like the title bar's X, so the app can veto it: the result reports stillOpen and a hint, and "
                + "force=true hides the window without asking. accept and dismiss press the dialog's confirming or "
                + "cancelling button by ButtonData, default/cancel role or text. Use fx_focus for a control and "
                + "fx_tab for tabs. Returns status, window info and stillOpen for close/accept/dismiss.",
                props("window", "string", "Window index or title:<text>", "action", "string", "Window action",
                        "x", "number", "X", "y", "number", "Y", "width", "number", "Width", "height", "number", "Height",
                        "force", "boolean", "close: hide the window without asking its onCloseRequest handler"),
                "action"));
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
        t.add(tool("fx_idle", Profile.STANDARD, Kind.READ, NOT_RECORDED,
                (a, base) -> ToolHandlers.exec("idle", a, base),
                "Wait for the FX thread to process queued work (best effort).", props()));
        t.add(tool("fx_retry", Profile.STANDARD, Kind.WRITE, NOT_RECORDED,
                (a, base) -> ToolHandlers.retryTool(a),
                "Call a tool repeatedly until it succeeds or the attempt limit is reached. A tool that changes the UI "
                + "is retried only after errors that show nothing happened (NODE_NOT_FOUND, NODE_AMBIGUOUS, "
                + "NODE_DISABLED, ...), so a click that failed half-way cannot fire twice; force=true retries every error.",
                props("tool", "string", "Tool name", "args", "object", "Tool arguments",
                        "attempts", "integer", "Maximum attempts, default 3",
                        "delayMs", "integer", "Delay between attempts, default 300",
                        "force", "boolean", "Also retry errors after which the action may have happened (default false)"),
                "tool"));
        return t;
    }

    /** Props shared by every selector-based tool. */
    private static Map<String, Object> selectorProps(String selectorDescription) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("selector", prop("string", selectorDescription
                + " Also accepts id=<exact fx:id>[@<n>], accessible=<text>, label=<text>, tooltip=<text> (icon-only "
                + "buttons), ref=<path> and uid=<stable handle from fx_get_view or fx_find>."));
        m.put("within", prop("string", "Only search inside the first match of this selector"));
        m.put("nth", prop("string", "0-based match index or 'last' (default: first match)"));
        m.put("requireVisible", prop("boolean", "Fail when the node is hidden"));
        m.put("requireEnabled", prop("boolean", "Fail when the node is disabled"));
        m.put("settleMs", prop("integer", "Actions only: after the action, wait up to this long (max 10000) and report "
                + "dialogs the app opens later, e.g. a validation error shown with Platform.runLater"));
        return m;
    }

    private static Map<String, Object> commitProp() {
        return prop("string", "After the text: enter, tab or focus (move focus away, so focus-lost validation runs); "
                + "default none");
    }

    private static Map<String, Object> sensitiveProp() {
        return prop("boolean", "The text is a secret (PIN, key): a recording stores a ${variable} instead of the text");
    }

    private static Map<String, Object> prop(String type, String description) {
        return Map.of("type", type, "description", description);
    }

    static Map<String, Object> callTool(String name, Map<String, Object> a) throws Exception {
        if (name == null) {
            throw new RpcError(-32602, "tool name missing");
        }
        Entry e = ENTRIES.get(name);
        if (e == null) {
            throw new RpcError(-32602, "Unknown tool: " + name);
        }
        if (!enabled(e)) {
            return Results.toolError(name + " is not enabled: "
                    + (e.kind == Kind.DANGEROUS && !dangerousAllowed ? "FXPILOT_DANGEROUS=false"
                    : "fx_exec".equals(name) ? "FXPILOT_EXEC=false"
                    : "FXPILOT_TOOLS=" + profile.name().toLowerCase(Locale.ROOT)
                            + (execAllowed ? "; use fx_exec or FXPILOT_TOOLS=all" : "; use FXPILOT_TOOLS=all")));
        }
        String blocked = blockedByPolicy(name, a);
        if (blocked != null) {
            return Results.toolError(blocked);
        }
        Map<String, Object> result = invoke(name, a, EndpointClient.baseUrl(a.get("port")));
        Recorder.recordStep(name, a, result);
        return result;
    }

    /** Sub-actions of enabled tools that FXPILOT_DANGEROUS=false still rejects. */
    static String blockedByPolicy(String name, Map<String, Object> a) {
        if (dangerousAllowed) {
            return null;
        }
        Map<String, Object> nested = a.get("args") instanceof Map ? Results.asMap(a.get("args")) : Map.of();
        String op = Results.str(a.get("op"));
        String action = "fx_exec".equals(name) ? Results.str(nested.get("action")) : Results.str(a.get("action"));
        boolean closes = "close".equalsIgnoreCase(action)
                && ("fx_window".equals(name) || "fx_tab".equals(name)
                        || "fx_exec".equals(name) && ("window".equals(op) || "tab".equals(op)));
        boolean readsClipboard = "fx_clipboard".equals(name) && !"set".equalsIgnoreCase(action)
                || "fx_exec".equals(name) && "clipboardGet".equals(op);
        boolean blocked = "fx_exec".equals(name) && (DANGEROUS_OPS.contains(op) || WEB_SCRIPT_OPS.contains(op))
                || closes || readsClipboard;
        return blocked ? name + (op == null ? "" : " op=" + op) + (action == null ? "" : " action=" + action)
                + " is disabled (FXPILOT_DANGEROUS=false)" : null;
    }

    /**
     * Path for a file the MCP server writes (plans, baselines, diffs, reports). With FXPILOT_DANGEROUS=false
     * it must lie below the working directory, so a client cannot write anywhere on the disk.
     */
    static Path writablePath(String raw) {
        return confined(raw, "Writing");
    }

    /** Path for a file a tool reads (plans, screenshot baselines); same rule as {@link #writablePath}. */
    static Path readablePath(String raw) {
        return confined(raw, "Reading");
    }

    /**
     * Symbolic links are resolved for the part of the path that exists, so a link below the working
     * directory cannot point the write or read elsewhere. The resolved path is returned, so the file
     * operation uses the path that was checked, not one whose links could still change in between.
     */
    private static Path confined(String raw, String verb) {
        Path path = Path.of(raw);
        if (dangerousAllowed) {
            return path;
        }
        try {
            Path cwd = Path.of("").toAbsolutePath().toRealPath();
            Path real = realPath(path.toAbsolutePath().normalize());
            if (!real.startsWith(cwd)) {
                throw new ToolError(verb + " '" + raw + "' is not allowed: with FXPILOT_DANGEROUS=false files must lie below "
                        + cwd);
            }
            return real;
        } catch (IOException e) {
            throw new ToolError(verb + " '" + raw + "' is not allowed: " + e.getMessage());
        }
    }

    private static Path realPath(Path absolute) throws IOException {
        Path existing = absolute;
        Path rest = null;
        while (existing != null && !Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
            Path name = existing.getFileName();
            rest = rest == null ? name : name.resolve(rest);
            existing = existing.getParent();
        }
        if (existing == null) {
            return absolute;
        }
        Path real = existing.toRealPath();
        return rest == null ? real : real.resolve(rest).normalize();
    }

    /** FXPILOT_DANGEROUS check without the profile check, for replayed steps; null when allowed. */
    static String dangerousBlocked(String name, Map<String, Object> a) {
        Entry e = ENTRIES.get(name);
        if (e != null && e.kind == Kind.DANGEROUS && !dangerousAllowed) {
            return name + " is disabled (FXPILOT_DANGEROUS=false)";
        }
        if ("fx_exec".equals(name) && !execAllowed) {
            return "fx_exec is disabled (FXPILOT_EXEC=false)";
        }
        return blockedByPolicy(name, a);
    }

    /** Runs a tool without profile, policy and recording checks; callers check first. */
    static Map<String, Object> invoke(String name, Map<String, Object> a, String base) throws Exception {
        Entry e = ENTRIES.get(name);
        if (e == null) {
            throw new RpcError(-32602, "Unknown tool: " + name);
        }
        try {
            return e.handler.call(a, base);
        } catch (ToolError ex) {
            return Results.toolError(ex.getMessage());
        } catch (Json.ParseException ex) {
            return Results.toolError("Invalid JSON: " + ex.getMessage());
        } catch (ConnectException ex) {
            return Results.toolError("Cannot reach the app at " + base + ". Start it with the FxPilot endpoint enabled "
                    + "(-Dfxpilot.port=<port> or -javaagent:fxpilot.jar=port=<port>).");
        } catch (HttpFailure ex) {
            return Results.toolError(ex.getMessage());
        } catch (IOException ex) {
            return Results.toolError("I/O error talking to " + base + ": " + ex);
        }
    }

    private static Entry tool(String name, Profile profile, Kind kind, boolean recorded, Handler handler,
            String description, Map<String, Object> properties, String... required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        properties.put("port", Map.of("type", "integer", "description", "Port of the target app on 127.0.0.1 (default from FXPILOT_URL)"));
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
    private static Map<String, Object> props(String... spec) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 2 < spec.length; i += 3) {
            m.put(spec[i], Map.of("type", spec[i + 1], "description", spec[i + 2]));
        }
        return m;
    }
}
