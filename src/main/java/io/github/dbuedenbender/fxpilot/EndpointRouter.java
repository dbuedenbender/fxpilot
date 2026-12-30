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

import io.github.dbuedenbender.fxpilot.internal.EndpointProof;
import io.github.dbuedenbender.fxpilot.internal.Json;
import com.sun.net.httpserver.HttpExchange;
import javafx.scene.Node;
import javafx.stage.Window;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * HTTP request routing, parameter parsing and JSON response handling for {@link FxPilotServer}.
 * Authentication, host/origin checks, lifecycle, audit and health live in the server.
 */
final class EndpointRouter {

    private static final int MAX_BODY_BYTES = 1 << 20;

    private final FxPilotServer server;
    /** Answer of /record/stop that no client has received yet; read and written on the FX thread or after it. */
    private volatile Map<String, Object> undeliveredPlan;

    EndpointRouter(FxPilotServer server) {
        this.server = server;
    }
    void handle(HttpExchange ex) throws IOException {
        server.requests.incrementAndGet();
        String path = ex.getRequestURI().getPath();
        boolean authorized = false;
        try {
            if (!server.fromLoopbackClient(ex)) {
                return;
            }
            if (EndpointProof.PATH.equals(path) && "GET".equalsIgnoreCase(ex.getRequestMethod())) {
                Map<String, String> challenge = new HashMap<>();
                parse(ex.getRequestURI().getRawQuery(), challenge);
                sendJson(ex, 200, server.proof(challenge.get("nonce")));
                return;
            }
            if (!server.authorized(ex)) {
                return;
            }
            authorized = true;
            String method = ex.getRequestMethod();
            if (!"GET".equalsIgnoreCase(method) && !"POST".equalsIgnoreCase(method)) {
                throw new FxPilotException(405, Codes.METHOD_NOT_ALLOWED, "only GET and POST are supported");
            }
            Map<String, String> p = params(ex);
            RequestWatchdog.requestRead();
            if (isPost(ex)) {
                server.audit.request(method.toUpperCase(Locale.ROOT), path, p);
            }
            switch (path) {
                case "/":
                case "/health":
                    sendJson(ex, 200, FxThread.query(server::health));
                    break;
                case "/operations":
                    sendJson(ex, 200, FxPilotServer.operations());
                    break;
                case "/windows":
                    sendJson(ex, 200, FxThread.query(NodeInfo::listWindows));
                    break;
                case "/tree":
                    boolean full = Params.bool(p, "full");
                    int maxDepth = Params.clamped(p, "maxDepth", 50, 1, 200);
                    int treeLimit = Params.clamped(p, "limit", NodeInfo.DEFAULT_TREE_LIMIT, 1, 20_000);
                    sendJson(ex, 200, FxThread.query(() -> {
                        Node root = p.containsKey("selector")
                                ? Selectors.find(p.get("selector"), p.get("within"), p.get("nth"))
                                : Selectors.window(p.get("window")).getScene().getRoot();
                        return NodeInfo.treeLimited(root, full, maxDepth, treeLimit);
                    }));
                    break;
                case "/node":
                    sendJson(ex, 200, FxThread.query(() -> NodeInfo.info(Selectors.find(p.get("selector"), p.get("within"), p.get("nth")))));
                    break;
                case "/matches":
                    int limit = Params.clamped(p, "limit", 20, 1, 200);
                    sendJson(ex, 200, FxThread.query(() -> Selectors.matches(p.get("selector"), p.get("within"), limit)));
                    break;
                case "/view":
                    int viewDepth = Params.clamped(p, "maxDepth", 50, 1, 200);
                    int viewLimit = Params.clamped(p, "limit", 200, 1, 500);
                    sendJson(ex, 200, FxThread.query(() ->
                            NodeInfo.view(Selectors.window(p.get("window")), viewDepth, viewLimit)));
                    break;
                case "/exec":
                    Operations.Operation op = Operations.get(required(p, "op"));
                    if (op.kind != Operations.Kind.READ) {
                        requirePost(ex);
                    }
                    if (op.kind == Operations.Kind.DANGEROUS) {
                        Policy.requireDangerous("operation '" + op.name + "'");
                    }
                    sendJson(ex, 200, op.kind == Operations.Kind.READ ? op.handler.apply(p)
                            : Settle.apply(p, () -> op.handler.apply(p)));
                    break;
                case "/click":
                    requirePost(ex);
                    sendJson(ex, 200, Settle.apply(p, () -> InputOps.click(p)));
                    break;
                case "/hover":
                    requirePost(ex);
                    sendJson(ex, 200, settled(p, Actions::hover));
                    break;
                case "/setText":
                    requirePost(ex);
                    String text = required(p, "text");
                    Actions.Commit commit = Actions.Commit.parse(p.get("commit"));
                    boolean typedText = Params.bool(p, "typed");
                    sendJson(ex, 200, settled(p, n -> Actions.setText(n, text, commit, typedText)));
                    break;
                case "/type":
                    requirePost(ex);
                    String typed = required(p, "text");
                    Actions.Commit typeCommit = Actions.Commit.parse(p.get("commit"));
                    sendJson(ex, 200, settled(p, n -> Actions.type(n, typed, typeCommit)));
                    break;
                case "/key":
                    requirePost(ex);
                    sendJson(ex, 200, Settle.apply(p, () -> InputOps.pressKey(p)));
                    break;
                case "/select":
                    requirePost(ex);
                    sendJson(ex, 200, settled(p, n -> Actions.select(n, p.get("value"), p.get("index"))));
                    break;
                case "/value":
                    requirePost(ex);
                    String value = required(p, "value");
                    sendJson(ex, 200, settled(p, n -> Actions.setValue(n, value)));
                    break;
                case "/expand":
                    requirePost(ex);
                    boolean expanded = Params.bool(p, "expanded", true);
                    boolean expandVisible = Params.bool(p, "requireVisible");
                    boolean expandEnabled = Params.bool(p, "requireEnabled");
                    sendJson(ex, 200, Settle.apply(p, () -> FxThread.interact(() -> {
                        Node expandNode = Selectors.find(p.get("selector"), p.get("within"), p.get("nth"));
                        if (expandVisible && !Selectors.isBranchVisible(expandNode)) {
                            throw new FxPilotException(409, Codes.NODE_HIDDEN,
                                    "Node '" + p.get("selector") + "' is hidden");
                        }
                        if (expandEnabled && expandNode.isDisabled()) {
                            throw new FxPilotException(409, Codes.NODE_DISABLED,
                                    "Node '" + p.get("selector") + "' is disabled");
                        }
                        return Actions.setExpanded(expandNode, p.get("value"), p.get("index"), expanded);
                    })));
                    break;
                case "/check":
                    requirePost(ex);
                    boolean checked = Params.boolValue("checked", required(p, "checked"));
                    sendJson(ex, 200, settled(p, n -> Actions.setChecked(n, checked)));
                    break;
                case "/scroll":
                    requirePost(ex);
                    double amount = Params.doubleVal(p, "amount", 1);
                    sendJson(ex, 200, settled(p, n -> Actions.scroll(n, amount)));
                    break;
                case "/menu":
                    requirePost(ex);
                    String menu = required(p, "menu");
                    sendJson(ex, 200, Settle.apply(p, () ->
                            FxThread.actionMenu(p.get("selector"), p.get("within"), p.get("nth"), menu, p.get("item"))));
                    break;
                case "/robotClick":
                    requirePost(ex);
                    double x = Params.finite("x", required(p, "x"));
                    double y = Params.finite("y", required(p, "y"));
                    FxThread.query(() -> {
                        Window target = Selectors.window(p.get("window"));
                        DenyList.checkPoint(target, x, y);
                        Actions.robotClick(target, x, y);
                        return null;
                    });
                    sendJson(ex, 200, Map.of("status", "done"));
                    break;
                case "/robotDrag":
                    requirePost(ex);
                    double fromX = Params.finite("x1", required(p, "x1"));
                    double fromY = Params.finite("y1", required(p, "y1"));
                    double toX = Params.finite("x2", required(p, "x2"));
                    double toY = Params.finite("y2", required(p, "y2"));
                    FxThread.query(() -> {
                        Window target = Selectors.window(p.get("window"));
                        DenyList.checkPoint(target, fromX, fromY);
                        DenyList.checkPoint(target, toX, toY);
                        Actions.robotDrag(target, fromX, fromY, toX, toY);
                        return null;
                    });
                    sendJson(ex, 200, Map.of("status", "done"));
                    break;
                case "/record/start":
                    requirePostOnly(ex);
                    sendJson(ex, 200, FxThread.query(() -> startRecording(p.get("name"))));
                    break;
                case "/record/status":
                    sendJson(ex, 200, FxThread.query(server.recorder::status));
                    break;
                case "/record/pause":
                    requirePostOnly(ex);
                    sendJson(ex, 200, FxThread.query(server.recorder::pause));
                    break;
                case "/record/resume":
                    requirePostOnly(ex);
                    sendJson(ex, 200, FxThread.query(server.recorder::resume));
                    break;
                case "/record/discard":
                    requirePostOnly(ex);
                    sendJson(ex, 200, FxThread.query(this::discardRecording));
                    break;
                case "/record/stop":
                    requirePostOnly(ex);
                    sendJson(ex, 200, FxThread.query(this::stopRecording));
                    undeliveredPlan = null;
                    break;
                case "/screenshot":
                    Window w = FxThread.query(() -> Selectors.window(p.get("window")));
                    Node node = p.containsKey("selector") ? FxThread.query(() -> Selectors.find(p.get("selector"), p.get("within"), p.get("nth"))) : null;
                    double shotX = Params.doubleVal(p, "x", 0);
                    double shotY = Params.doubleVal(p, "y", 0);
                    double shotWidth = Params.doubleVal(p, "width", -1);
                    double shotHeight = Params.doubleVal(p, "height", -1);
                    byte[] png = Screenshots.screenshot(w, node, shotX, shotY, shotWidth, shotHeight);
                    RequestWatchdog.responseStarts();
                    ex.getResponseHeaders().set("Content-Type", "image/png");
                    ex.sendResponseHeaders(200, png.length);
                    try (OutputStream os = ex.getResponseBody()) {
                        os.write(png);
                    }
                    break;
                default:
                    throw new FxPilotException(404, Codes.UNKNOWN_ENDPOINT, "unknown endpoint " + path);
            }
        } catch (FxPilotException e) {
            failed(authorized, path, e.code);
            sendError(ex, e.status, e.code, e.getMessage(), e.details);
        } catch (NumberFormatException e) {
            failed(authorized, path, Codes.INVALID_NUMBER);
            sendError(ex, 400, Codes.INVALID_NUMBER, "invalid number: " + e.getMessage(), null);
        } catch (Exception | LinkageError | StackOverflowError e) {
            // an Error would otherwise close the connection without any response
            failed(authorized, path, Codes.INTERNAL_ERROR);
            sendError(ex, 500, Codes.INTERNAL_ERROR, e.toString(), null);
        } finally {
            ex.close();
        }
    }

    private void failed(boolean authorized, String path, String code) {
        if (authorized) {
            server.failed(path, code);
        } else {
            server.rejected(path, code);
        }
    }

    private Map<String, Object> startRecording(String name) {
        Map<String, Object> status = server.recorder.start(name);
        undeliveredPlan = null;
        return status;
    }

    /**
     * Stopping clears the recorder, so a plan whose answer comes too late or cannot be sent would be gone. It is
     * kept until an answer went out, and the next stop returns it again.
     */
    private Map<String, Object> stopRecording() {
        Map<String, Object> kept = undeliveredPlan;
        if (kept != null) {
            return kept;
        }
        Map<String, Object> plan = server.recorder.stop();
        undeliveredPlan = plan;
        return plan;
    }

    private Map<String, Object> discardRecording() {
        Map<String, Object> kept = undeliveredPlan;
        if (kept == null) {
            return server.recorder.discard();
        }
        undeliveredPlan = null;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "discarded");
        result.put("discardedSteps", kept.get("steps"));
        result.put("recording", false);
        return result;
    }

    static boolean isPost(HttpExchange ex) {
        return "POST".equalsIgnoreCase(ex.getRequestMethod());
    }

    private void requirePost(HttpExchange ex) {
        requirePostOnly(ex);
        if (server.readOnly) {
            throw new FxPilotException(403, Codes.READ_ONLY, "Endpoint is read-only (fxpilot.readonly=true)");
        }
    }

    /** Recording is observational and stays available in read-only mode, but still requires POST. */
    private static void requirePostOnly(HttpExchange ex) {
        if (!isPost(ex)) {
            throw new FxPilotException(405, Codes.METHOD_NOT_ALLOWED, "use POST");
        }
    }

    /** Sends an error response unless the headers were already sent (e.g. a screenshot failed while streaming). */
    private static void sendError(HttpExchange ex, int status, String code, String message, Map<String, Object> details) {
        try {
            sendJson(ex, status, error(code, message, details));
        } catch (IOException | RuntimeException ignored) {
            // response already started, nothing left to report
        }
    }

    private static Map<String, Object> action(Map<String, String> p, Consumer<Node> action) {
        return FxThread.action(p.get("selector"), p.get("within"), p.get("nth"),
                Params.bool(p, "requireVisible"), Params.bool(p, "requireEnabled"), action);
    }

    /** {@link #action} with {@code settleMs}. */
    private static Map<String, Object> settled(Map<String, String> p, Consumer<Node> consumer) {
        Supplier<Map<String, Object>> run = () -> action(p, consumer);
        return Settle.apply(p, run);
    }

    private static String required(Map<String, String> p, String name) {
        String v = p.get(name);
        if (v == null) {
            throw new FxPilotException(400, Codes.BAD_REQUEST, "parameter '" + name + "' is required");
        }
        return v;
    }

    static Map<String, Object> error(String code, String message, Map<String, Object> details) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("error", message);
        m.put("code", code);
        if (details != null && !details.isEmpty()) {
            m.put("details", details);
        }
        return m;
    }

    /** Query string plus application/x-www-form-urlencoded body. */
    private static Map<String, String> params(HttpExchange ex) throws IOException {
        Map<String, String> p = new HashMap<>();
        parse(ex.getRequestURI().getRawQuery(), p);
        if (isPost(ex)) {
            byte[] body = ex.getRequestBody().readNBytes(MAX_BODY_BYTES + 1);
            if (body.length > MAX_BODY_BYTES) {
                throw new FxPilotException(413, Codes.BODY_TOO_LARGE, "request body larger than " + MAX_BODY_BYTES + " bytes");
            }
            parse(new String(body, StandardCharsets.UTF_8), p);
        }
        return p;
    }

    static void parse(String raw, Map<String, String> into) {
        if (raw == null || raw.isEmpty()) {
            return;
        }
        for (String pair : raw.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String k = eq < 0 ? pair : pair.substring(0, eq);
            String v = eq < 0 ? "" : pair.substring(eq + 1);
            try {
                into.put(URLDecoder.decode(k, StandardCharsets.UTF_8), URLDecoder.decode(v, StandardCharsets.UTF_8));
            } catch (IllegalArgumentException e) {
                throw new FxPilotException(400, Codes.BAD_REQUEST, "malformed form encoding: " + e.getMessage());
            }
        }
    }

    static void sendJson(HttpExchange ex, int status, Object body) throws IOException {
        byte[] bytes = Json.write(body instanceof List || body instanceof Map ? body : String.valueOf(body))
                .getBytes(StandardCharsets.UTF_8);
        RequestWatchdog.responseStarts();
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
