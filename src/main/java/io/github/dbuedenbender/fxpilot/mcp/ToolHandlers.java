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

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import javax.imageio.ImageIO;

/**
 * Tool implementations that need more than a single endpoint call.
 */
final class ToolHandlers {

    /** Endpoint operations that only read and therefore use GET (also allowed in read-only mode). */
    static final Set<String> EXEC_READ_OPS = Set.of(
            "actionStatus", "canvasPixel", "chart", "clipboardGet", "idle", "mediaStatus", "propertyGet", "tableCell",
            "tableRows", "tooltip", "webHtml", "webQuery");

    private ToolHandlers() {
    }

    static Map<String, Object> retryTool(Map<String, Object> a) throws Exception {
        String tool = Results.str(a.get("tool"));
        if (tool == null || tool.isBlank() || "fx_retry".equals(tool)) {
            throw new RpcError(-32602, "tool must name a non-retry tool");
        }
        Map<String, Object> args = a.get("args") instanceof Map
                ? new LinkedHashMap<>(Results.asMap(a.get("args"))) : new LinkedHashMap<>();
        if (a.get("port") != null && args.get("port") == null) {
            args.put("port", a.get("port"));
        }
        int attempts = a.get("attempts") instanceof Number ? ((Number) a.get("attempts")).intValue() : 3;
        attempts = Math.max(1, Math.min(20, attempts));
        long delay = a.get("delayMs") instanceof Number ? ((Number) a.get("delayMs")).longValue() : 300;
        delay = Math.max(0, Math.min(10_000, delay));
        ToolCatalog.Entry entry = ToolCatalog.entry(tool);
        boolean force = Boolean.TRUE.equals(a.get("force"));
        Map<String, Object> result = null;
        for (int i = 0; i < attempts; i++) {
            result = ToolCatalog.callTool(tool, args);
            if (!Boolean.TRUE.equals(result.get("isError"))) {
                return result;
            }
            if (!force && entry != null && !mayRepeat(entry, args, Results.textOf(result))) {
                // a click that failed half-way (timeout, pending dialog, app exception) must not fire twice
                return Results.toolError(Results.textOf(result) + "\nfx_retry stopped after attempt " + (i + 1)
                        + ": " + tool + " changes the UI, so only errors that show the action did not start "
                        + "(NODE_NOT_FOUND, NODE_AMBIGUOUS, NODE_DISABLED, ...) are retried. Check the UI, or pass "
                        + "force=true to retry every error.");
            }
            if (i < attempts - 1) {
                Thread.sleep(Math.max(0, delay));
            }
        }
        return result;
    }

    /**
     * Error codes the endpoint reports before it touches the UI: the target was not found, not unique or not
     * ready. Retrying an action after one of them cannot repeat it. fx_retry and the retries of a replay share
     * this list; a new endpoint code with that guarantee only has to be added here.
     */
    static final Set<String> NOTHING_HAPPENED = Set.of("NODE_NOT_FOUND", "NODE_AMBIGUOUS", "STALE_UID",
            "WINDOW_NOT_FOUND", "ITEM_NOT_FOUND", "ROW_NOT_FOUND", "TAB_NOT_FOUND", "MENU_NOT_FOUND",
            "TREE_ITEM_NOT_FOUND", "NODE_DISABLED", "NODE_HIDDEN", "NODE_OFFSCREEN", "TOOLKIT_NOT_RUNNING",
            "ACTION_NOT_STARTED", EndpointClient.UNVERIFIED);

    /**
     * Whether a failed call may run again: it only reads the app or writes FxPilot's own files, or its error
     * shows that it did not start.
     */
    static boolean mayRepeat(ToolCatalog.Entry entry, Map<String, Object> args, String errorText) {
        return entry.kind == ToolCatalog.Kind.READ || entry.kind == ToolCatalog.Kind.LOCAL
                || "fx_exec".equals(entry.name) && EXEC_READ_OPS.contains(Results.str(args.get("op")))
                || nothingHappened(errorText);
    }

    static boolean nothingHappened(String errorText) {
        if (errorText.startsWith("Cannot reach the app")) {
            return true;
        }
        int colon = errorText.indexOf(':');
        return colon > 0 && NOTHING_HAPPENED.contains(errorText.substring(0, colon));
    }

    static Map<String, Object> exec(String op, Map<String, Object> a, String base) throws Exception {
        Map<String, Object> args = new LinkedHashMap<>(a);
        args.put("op", op);
        return execRaw(args, base);
    }

    static Map<String, Object> execGeneric(Map<String, Object> a, String base) throws Exception {
        String op = Results.str(a.get("op"));
        if (op == null || op.isBlank()) {
            throw new RpcError(-32602, "op is required");
        }
        Map<String, Object> args = a.get("args") instanceof Map
                ? new LinkedHashMap<>(Results.asMap(a.get("args"))) : new LinkedHashMap<>();
        args.put("op", op);
        if (a.get("port") != null) {
            args.put("port", a.get("port"));
        }
        return execRaw(args, base);
    }

    private static Map<String, Object> execRaw(Map<String, Object> args, String base) throws Exception {
        String op = Results.str(args.get("op"));
        return Results.text(EXEC_READ_OPS.contains(op) ? EndpointClient.get("/exec", args, base) : EndpointClient.post("/exec", args, base));
    }

    static Map<String, Object> clipboard(Map<String, Object> a, String base) throws Exception {
        String action = Results.str(a.get("action"));
        if (action == null) {
            throw new RpcError(-32602, "action is required");
        }
        if (!"set".equalsIgnoreCase(action) && !"get".equalsIgnoreCase(action)) {
            throw new RpcError(-32602, "Unknown clipboard action: " + action);
        }
        return exec("set".equalsIgnoreCase(action) ? "clipboardSet" : "clipboardGet", a, base);
    }

    static Map<String, Object> selection(Map<String, Object> a, String base) throws Exception {
        String action = Results.str(a.get("action"));
        if (action == null) {
            throw new RpcError(-32602, "action is required");
        }
        switch (action) {
            case "rows": return exec("selectRows", a, base);
            case "all": return exec("selectAll", a, base);
            case "clear": return exec("clearSelection", a, base);
            default: throw new RpcError(-32602, "Unknown selection action: " + action);
        }
    }

    static Map<String, Object> table(Map<String, Object> a, String base) throws Exception {
        String action = Results.str(a.get("action"));
        if (action == null) {
            throw new RpcError(-32602, "action is required");
        }
        switch (action) {
            case "cell": return exec("tableCell", a, base);
            case "rows":
                return a.get("snapshot") == null ? exec("tableRows", a, base) : TableSnapshots.snapshot(a, base);
            case "diff": return TableSnapshots.diff(a, base);
            case "click": return exec("tableClick", a, base);
            case "lookup": return exec("tableLookup", a, base);
            case "edit": return exec("tableEdit", a, base);
            case "cellSet": return exec("tableCellSet", a, base);
            case "sort": return exec("tableSort", a, base);
            case "column": return exec("tableColumn", a, base);
            case "select": return exec("tableSelect", a, base);
            case "scroll": return exec("tableScroll", a, base);
            default: throw new RpcError(-32602, "Unknown table action: " + action);
        }
    }

    static Map<String, Object> property(Map<String, Object> a, String base) throws Exception {
        String action = Results.str(a.get("action"));
        if (action == null) {
            throw new RpcError(-32602, "action is required");
        }
        if (!"set".equalsIgnoreCase(action) && !"get".equalsIgnoreCase(action)) {
            throw new RpcError(-32602, "Unknown property action: " + action);
        }
        return exec("set".equalsIgnoreCase(action) ? "propertySet" : "propertyGet", a, base);
    }

    static Map<String, Object> web(Map<String, Object> a, String base) throws Exception {
        String action = Results.str(a.get("action"));
        if (action == null) {
            throw new RpcError(-32602, "action is required");
        }
        switch (action) {
            case "execute": return exec("webExecute", a, base);
            case "query": return exec("webQuery", a, base);
            case "click": return exec("webClick", a, base);
            case "html": return exec("webHtml", a, base);
            default: throw new RpcError(-32602, "Unknown web action: " + action);
        }
    }

    static Map<String, Object> media(Map<String, Object> a, String base) throws Exception {
        String action = Results.str(a.get("action"));
        if (action == null) {
            throw new RpcError(-32602, "action is required");
        }
        String key = action.toLowerCase(java.util.Locale.ROOT);
        if (!key.equals("status") && !key.equals("play") && !key.equals("pause") && !key.equals("stop")
                && !key.equals("seek") && !key.equals("volume") && !key.equals("mute") && !key.equals("rate")) {
            throw new RpcError(-32602, "Unknown media action: " + action);
        }
        return exec("status".equals(key) ? "mediaStatus" : "media", a, base);
    }

    static Map<String, Object> canvas(Map<String, Object> a, String base) throws Exception {
        String action = Results.str(a.get("action"));
        if (action == null) {
            throw new RpcError(-32602, "action is required");
        }
        if (!"click".equalsIgnoreCase(action) && !"pixel".equalsIgnoreCase(action)) {
            throw new RpcError(-32602, "Unknown canvas action: " + action);
        }
        return exec("click".equalsIgnoreCase(action) ? "canvasClick" : "canvasPixel", a, base);
    }

    static Map<String, Object> clickMenu(Map<String, Object> a, String base) throws Exception {
        Map<String, Object> args = new LinkedHashMap<>(a);
        if (a.get("path") == null) {
            String menu = Results.str(a.get("menu"));
            if (menu == null || menu.isBlank()) {
                throw new RpcError(-32602, "menu or path is required");
            }
            String path = menu;
            String item = Results.str(a.get("item"));
            if (item != null && !item.isBlank()) {
                path += " > " + item;
            }
            args.put("path", path);
            args.remove("menu");
            args.remove("item");
        }
        return exec("menu", args, base);
    }

    static Map<String, Object> contextMenu(Map<String, Object> a, String base) throws Exception {
        Map<String, Object> first = exec("contextMenu", a, base);
        if (Boolean.TRUE.equals(first.get("isError")) || a.get("item") == null) {
            return first;
        }
        Map<String, Object> args = new LinkedHashMap<>(a);
        args.remove("selector");
        args.remove("within");
        args.remove("nth");
        long end = System.currentTimeMillis() + 2000;
        while (true) {
            try {
                return exec("contextMenuItem", args, base);
            } catch (HttpFailure failure) {
                long remaining = end - System.currentTimeMillis();
                if (!"MENU_NOT_FOUND".equals(failure.code) || remaining <= 0) {
                    throw failure;
                }
                Thread.sleep(Math.min(50, remaining));
            }
        }
    }

    /** Requests are handled one at a time, so a wait must not block the server (and ping) for long. */
    static final long MAX_TIMEOUT_MS = 120_000;

    static long timeoutMs(Map<String, Object> a) {
        long timeout = a.get("timeoutMs") instanceof Number ? ((Number) a.get("timeoutMs")).longValue() : 5000;
        return Math.max(0, Math.min(MAX_TIMEOUT_MS, timeout));
    }

    static Map<String, Object> waitForWindow(Map<String, Object> a, String base) throws Exception {
        String title = Results.str(a.get("title"));
        if (title == null || title.isBlank()) {
            throw new RpcError(-32602, "title is required");
        }
        long timeout = timeoutMs(a);
        long end = System.currentTimeMillis() + Math.max(0, timeout);
        String last = "";
        while (true) {
            Object parsed = null;
            try {
                last = EndpointClient.get("/windows", a, base);
                parsed = Json.parse(last);
            } catch (java.io.IOException e) {
                // the app is still starting: keep waiting until the timeout
                last = "app not reachable at " + base + " (" + e.getMessage() + ")";
            } catch (HttpFailure e) {
                if (!notReadyYet(e)) {
                    throw e;
                }
                last = e.getMessage();
            }
            if (parsed instanceof List) {
                for (Object item : (List<?>) parsed) {
                    Map<String, Object> window = Results.asMap(item);
                    String windowTitle = Results.str(window.get("title"));
                    if (windowTitle != null && windowTitle.toLowerCase(java.util.Locale.ROOT)
                            .contains(title.toLowerCase(java.util.Locale.ROOT))) {
                        return Results.text(Json.write(window));
                    }
                }
            }
            if (System.currentTimeMillis() >= end) {
                return Results.toolError("Timeout after " + timeout + " ms waiting for window '" + title + "'. Last: " + last);
            }
            Thread.sleep(200);
        }
    }

    /**
     * selector/within/nth/settleMs/requireVisible/requireEnabled plus the named extra arguments, skipping
     * absent ones. Reads ignore settleMs; actions use it to report dialogs that open after they answered.
     */
    static Map<String, Object> withSelector(Map<String, Object> a, String... extra) {
        Map<String, Object> m = pick(a, "selector", "within", "nth", "settleMs", "requireVisible", "requireEnabled");
        for (String k : extra) {
            if (a.get(k) != null) {
                m.put(k, a.get(k));
            }
        }
        return m;
    }

    static Map<String, Object> batch(Map<String, Object> a) throws Exception {
        Object raw = a.get("calls");
        if (!(raw instanceof List)) {
            throw new RpcError(-32602, "calls must be an array of {tool, args} objects");
        }
        List<?> calls = (List<?>) raw;
        StringBuilder log = new StringBuilder();
        int failed = 0;
        for (int i = 0; i < calls.size(); i++) {
            Map<String, Object> call = Results.asMap(calls.get(i));
            String tool = Results.str(call.get("tool"));
            Map<String, Object> args = call.get("args") instanceof Map
                    ? new LinkedHashMap<>(Results.asMap(call.get("args")))
                    : new LinkedHashMap<>();
            if (a.get("port") != null && args.get("port") == null) {
                args.put("port", a.get("port"));
            }
            Map<String, Object> result;
            try {
                result = "fx_batch".equals(tool)
                        ? Results.toolError("nested fx_batch is not supported")
                        : ToolCatalog.callTool(tool, args);
            } catch (InterruptedException e) {
                throw e; // the client cancelled the batch
            } catch (Exception e) {
                result = Results.toolError(tool + " failed: " + e);
            }
            boolean ok = !Boolean.TRUE.equals(result.get("isError"));
            if (!ok) {
                failed++;
            }
            log.append(i + 1).append(' ').append(tool).append(": ").append(ok ? "ok" : "FAIL").append('\n');
            if (!ok) {
                log.append("  ").append(Results.textOf(result)).append('\n');
            }
        }
        String summary = "Batch: " + calls.size() + " call(s), failed=" + failed + "\n" + log;
        return failed == 0 ? Results.text(summary) : Results.toolError(summary);
    }

    static Map<String, Object> screenshot(Map<String, Object> a, String base) throws Exception {
        return ScreenshotTools.screenshot(a, base);
    }

    static Map<String, Object> screenshotDiff(Map<String, Object> a, String base) throws Exception {
        return ScreenshotTools.screenshotDiff(a, base);
    }
    static Map<String, Object> waitFor(Map<String, Object> a, String base) throws Exception {
        Assertions.checkArguments("fx_wait_for", a);
        long timeout = timeoutMs(a);
        long started = System.currentTimeMillis();
        long end = started + Math.max(0, timeout);
        List<String> problems = List.of("no attempt yet");
        while (true) {
            try {
                problems = Assertions.evaluate(a, true).problems;
            } catch (java.io.IOException e) {
                problems = List.of("app not reachable at " + base + " (" + e.getMessage() + ")");
            } catch (HttpFailure e) {
                if (!notReadyYet(e)) {
                    throw e;
                }
                problems = List.of(e.getMessage());
            }
            if (problems.isEmpty()) {
                return Results.text("PASS " + a.get("selector") + " after " + (System.currentTimeMillis() - started) + " ms");
            }
            if (System.currentTimeMillis() >= end) {
                break;
            }
            Thread.sleep(200);
        }
        return Results.toolError("Timeout after " + timeout + " ms: " + String.join("; ", problems));
    }

    /**
     * True when the app is still starting: the JavaFX toolkit is not running yet, or a single endpoint request timed
     * out because the FX thread was busy (e.g. while the app loads its context on the FX thread). An app that restarts
     * deletes its token file while the old endpoint still answers, so a failed identity check can be temporary too.
     * A wait treats all of that as "not yet" and polls again until its own timeout.
     */
    static boolean notReadyYet(HttpFailure e) {
        return "FX_THREAD_TIMEOUT".equals(e.code) || "TOOLKIT_NOT_RUNNING".equals(e.code)
                || EndpointClient.UNVERIFIED.equals(e.code);
    }

    static Map<String, Object> pick(Map<String, Object> a, String... keys) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (String k : keys) {
            if (a.get(k) != null) {
                m.put(k, a.get(k));
            }
        }
        return m;
    }
}
