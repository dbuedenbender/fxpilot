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

import io.github.dbuedenbender.fxpilot.internal.Json;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import javafx.scene.Node;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Local HTTP endpoint that lets an FxPilot client (the FxPilot MCP server) inspect and drive
 * a JavaFX UI.
 *
 * <p>Usage as library: call {@link #startIfEnabled()} after {@code stage.show()} and {@link #stop()} in
 * {@code Application.stop()}. Usage without code changes: {@code -javaagent:fxpilot.jar=port=8765}.
 *
 * <p>Disabled unless the system property {@code fxpilot.port} (or env {@code FXPILOT_PORT}) is set.
 * Binds to the loopback interface only and only answers requests whose {@code Host} header names the
 * loopback address and that carry no {@code Origin} header, so a web page cannot reach it through DNS
 * rebinding. A token is required by default: leaving {@code fxpilot.token} / {@code FXPILOT_TOKEN} unset
 * behaves like {@code auto}, generates one and writes it to a per-user token file (see {@link TokenFile});
 * every request must send it in the {@code X-FxPilot-Token} header. {@code token=none} turns the check off.
 * {@link #setNotes(String)} or {@code -Dfxpilot.notes=...} publish
 * application-specific hints (e.g. dangerous buttons) via /health. {@code fxpilot.auditFile} writes a JSONL
 * audit trail of write requests (see {@link AuditLog}).
 */
public final class FxPilotServer {

    /** Version of the HTTP API: additive changes keep it, breaking changes raise it. */
    static final String API_VERSION = "1";

    /** Token value that turns authentication off; without a token the endpoint uses {@code auto}. */
    static final String NO_TOKEN = "none";

    private static FxPilotServer instance;
    private static volatile String notes;

    private static final int MAX_BODY_BYTES = 1 << 20;

    private final HttpServer server;
    private static final int MAX_HTTP_THREADS = 8;

    private final ExecutorService executor;
    private Thread tokenCleanup;
    private final String token;
    private final boolean tokenFile;
    private final boolean readOnly;
    private final AuditLog audit;
    private final long startedAt = System.currentTimeMillis();
    private final AtomicLong requests = new AtomicLong();
    private volatile String lastErrorCode;

    private FxPilotServer(int port, String token) throws IOException {
        String mode = token == null || token.trim().isEmpty() ? TokenFile.AUTO : token.trim();
        this.tokenFile = TokenFile.AUTO.equalsIgnoreCase(mode);
        this.token = tokenFile ? TokenFile.generate() : NO_TOKEN.equalsIgnoreCase(mode) ? null : mode;
        String ro = config("fxpilot.readonly", "FXPILOT_READONLY");
        this.readOnly = ro != null && Boolean.parseBoolean(ro.trim());
        this.audit = new AuditLog(config("fxpilot.auditFile", "FXPILOT_AUDIT_FILE"));
        this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        // bounded: UI work is serialized on the FX thread anyway, and a client must not create threads without limit
        ThreadPoolExecutor pool = new ThreadPoolExecutor(MAX_HTTP_THREADS, MAX_HTTP_THREADS, 30, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(64), r -> {
                    Thread t = new Thread(r, "fxpilot-http");
                    t.setDaemon(true);
                    return t;
                }, new ThreadPoolExecutor.CallerRunsPolicy());
        pool.allowCoreThreadTimeOut(true);
        this.executor = pool;
        server.setExecutor(executor);
        server.createContext("/", this::handle);
    }

    /**
     * HttpServer creates its "HTTP-Dispatcher" thread in start() without setting the daemon flag, so the
     * thread inherits it from the caller. Starting from a daemon thread keeps the endpoint from holding the
     * JVM open after the application has ended without calling {@link #stop()} (typical in agent mode).
     */
    private void startAsDaemon() {
        Thread starter = new Thread(server::start, "fxpilot-start");
        starter.setDaemon(true);
        starter.start();
        try {
            starter.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Starts the endpoint if {@code fxpilot.port} / {@code FXPILOT_PORT} is configured. */
    public static synchronized void startIfEnabled() {
        String port = config("fxpilot.port", "FXPILOT_PORT");
        if (port == null || port.isBlank() || !JavaFxCheck.supported()) {
            return;
        }
        try {
            start(Integer.parseInt(port.trim()), config("fxpilot.token", "FXPILOT_TOKEN"));
        } catch (NumberFormatException e) {
            System.err.println("[fxpilot] invalid port '" + port + "'");
        }
    }

    /**
     * Starts the endpoint on 127.0.0.1:{@code port}. Does nothing if it is already running. A {@code token}
     * of {@code auto}, {@code null} or blank generates a random token and writes it to the per-user token
     * file for this port; {@code none} turns authentication off.
     */
    public static synchronized void start(int port, String token) {
        if (instance != null) {
            return;
        }
        if (port < 0 || port > 65535) {
            System.err.println("[fxpilot] invalid port '" + port + "' (must be 0..65535)");
            return;
        }
        if (!JavaFxCheck.supported()) {
            return;
        }
        try {
            instance = new FxPilotServer(port, token);
            DenyList.setDenyPatterns(parsePatterns(config("fxpilot.deny", "FXPILOT_DENY")));
            String dangerous = config("fxpilot.dangerous", "FXPILOT_DANGEROUS");
            Policy.setDangerousAllowed(dangerous == null || dangerous.isBlank() || Boolean.parseBoolean(dangerous.trim()));
            instance.startAsDaemon();
            int bound = instance.server.getAddress().getPort();
            if (instance.tokenFile) {
                System.err.println("[fxpilot] token written to " + TokenFile.write(bound, instance.token));
                // agent mode never calls stop(), so the token file goes away when the JVM ends; only this
                // server's own file, so a late hook of an older JVM cannot remove the token of a newer one
                String own = instance.token;
                Thread cleanup = new Thread(() -> TokenFile.deleteIfOwned(bound, own), "fxpilot-token-cleanup");
                Runtime.getRuntime().addShutdownHook(cleanup);
                instance.tokenCleanup = cleanup;
            }
            instance.warnIfOpen();
            System.err.println("[fxpilot] listening on http://127.0.0.1:" + bound);
        } catch (IOException | IllegalArgumentException e) {
            if (instance != null) {
                instance.server.stop(0);
                instance.executor.shutdownNow();
            }
            instance = null;
            System.err.println("[fxpilot] could not start on port " + port + ": " + e);
        }
    }

    /** With {@code token=none} and outside read-only mode any local process of any user can drive the UI. */
    private void warnIfOpen() {
        if (token == null && !readOnly) {
            System.err.println("[fxpilot] WARNING: token=none; any local process can drive the UI. "
                    + "Leave the token unset (auto) or set token=<secret>, or use fxpilot.readonly=true.");
        }
    }

    public static synchronized boolean isRunning() {
        return instance != null;
    }

    /** Bound port, or -1 if the endpoint is not running. Used by tests. */
    static synchronized int port() {
        FxPilotServer s = instance;
        return s == null ? -1 : s.server.getAddress().getPort();
    }

    /** Application-specific hints for the FxPilot client, returned by /health. */
    public static void setNotes(String text) {
        notes = text;
    }

    public static synchronized void stop() {
        if (instance != null) {
            if (instance.tokenFile) {
                TokenFile.deleteIfOwned(instance.server.getAddress().getPort(), instance.token);
            }
            if (instance.tokenCleanup != null) {
                try {
                    Runtime.getRuntime().removeShutdownHook(instance.tokenCleanup);
                } catch (IllegalStateException e) {
                    // the JVM is already shutting down; the hook deletes the file anyway
                }
            }
            instance.server.stop(0);
            instance.executor.shutdownNow();
            instance = null;
        }
    }

    private static String config(String property, String env) {
        String v = System.getProperty(property);
        return v != null ? v : System.getenv(env);
    }

    private static List<String> parsePatterns(String raw) {
        List<String> list = new ArrayList<>();
        if (raw != null) {
            for (String part : raw.split(",")) {
                String p = part.trim();
                if (!p.isEmpty()) {
                    list.add(p);
                }
            }
        }
        return list;
    }

    // ---------------------------------------------------------------- HTTP

    private void handle(HttpExchange ex) throws IOException {
        requests.incrementAndGet();
        String path = ex.getRequestURI().getPath();
        try {
            if (!fromLoopbackClient(ex) || !authorized(ex)) {
                return;
            }
            String method = ex.getRequestMethod();
            if (!"GET".equalsIgnoreCase(method) && !"POST".equalsIgnoreCase(method)) {
                sendJson(ex, 405, error(Codes.METHOD_NOT_ALLOWED, "only GET and POST are supported", null));
                return;
            }
            if (readOnly && isPost(ex)) {
                failed(path, Codes.READ_ONLY);
                sendJson(ex, 403, error(Codes.READ_ONLY, "Endpoint is read-only (fxpilot.readonly=true)", null));
                return;
            }
            Map<String, String> p = params(ex);
            if (isPost(ex)) {
                audit.request(method.toUpperCase(Locale.ROOT), path, p);
            }
            switch (path) {
                case "/":
                case "/health":
                    sendJson(ex, 200, FxThread.query(this::health));
                    break;
                case "/operations":
                    sendJson(ex, 200, operations());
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
                    sendJson(ex, 200, Settle.apply(p, () -> FxThread.interact(() -> Actions.setExpanded(
                            Selectors.find(p.get("selector"), p.get("within"), p.get("nth")), p.get("value"), p.get("index"), expanded))));
                    break;
                case "/check":
                    requirePost(ex);
                    boolean checked = Params.boolValue("checked", required(p, "checked"));
                    sendJson(ex, 200, settled(p, n -> Actions.setChecked(n, checked)));
                    break;
                case "/scroll":
                    requirePost(ex);
                    double amount = Params.doubleVal(p, "amount", 1);
                    sendJson(ex, 200, action(p, n -> Actions.scroll(n, amount)));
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
                case "/screenshot":
                    Window w = FxThread.query(() -> Selectors.window(p.get("window")));
                    Node node = p.containsKey("selector") ? FxThread.query(() -> Selectors.find(p.get("selector"), p.get("within"), p.get("nth"))) : null;
                    double shotX = Params.doubleVal(p, "x", 0);
                    double shotY = Params.doubleVal(p, "y", 0);
                    double shotWidth = Params.doubleVal(p, "width", -1);
                    double shotHeight = Params.doubleVal(p, "height", -1);
                    byte[] png = Screenshots.screenshot(w, node, shotX, shotY, shotWidth, shotHeight);
                    ex.getResponseHeaders().set("Content-Type", "image/png");
                    ex.sendResponseHeaders(200, png.length);
                    try (OutputStream os = ex.getResponseBody()) {
                        os.write(png);
                    }
                    break;
                default:
                    sendJson(ex, 404, error(Codes.UNKNOWN_ENDPOINT, "unknown endpoint " + path, null));
            }
        } catch (FxPilotException e) {
            failed(path, e.code);
            sendError(ex, e.status, e.code, e.getMessage(), e.details);
        } catch (NumberFormatException e) {
            failed(path, Codes.INVALID_NUMBER);
            sendError(ex, 400, Codes.INVALID_NUMBER, "invalid number: " + e.getMessage(), null);
        } catch (Exception | LinkageError | StackOverflowError e) {
            // an Error would otherwise close the connection without any response
            failed(path, Codes.INTERNAL_ERROR);
            sendError(ex, 500, Codes.INTERNAL_ERROR, e.toString(), null);
        } finally {
            ex.close();
        }
    }

    private void failed(String path, String code) {
        lastErrorCode = code;
        audit.error(path, code);
    }

    private Map<String, Object> health() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "ok");
        m.put("version", version());
        m.put("apiVersion", API_VERSION);
        m.put("java", System.getProperty("java.version"));
        m.put("javafx", System.getProperty("javafx.runtime.version", System.getProperty("javafx.version")));
        m.put("uptimeMs", System.currentTimeMillis() - startedAt);
        m.put("requests", requests.get());
        m.put("readonly", readOnly);
        m.put("dangerous", Policy.dangerousAllowed());
        m.put("token", token != null && !token.isEmpty());
        m.put("audit", audit.enabled());
        m.put("actionTimeoutMs", FxThread.actionTimeoutMs());
        String lastError = lastErrorCode;
        if (lastError != null) {
            m.put("lastError", lastError);
        }
        List<String> titles = new ArrayList<>();
        for (Window win : Selectors.windows()) {
            if (win instanceof Stage && ((Stage) win).getTitle() != null) {
                titles.add(((Stage) win).getTitle());
            }
        }
        m.put("windows", Selectors.windows().size());
        m.put("titles", titles);
        List<Map<String, Object>> dialogs = Dialogs.modalDialogs(Set.of());
        if (!dialogs.isEmpty()) {
            m.put("dialogs", dialogs);
        }
        String n = notes != null ? notes : System.getProperty("fxpilot.notes");
        if (n != null && !n.isBlank()) {
            m.put("notes", n);
        }
        return m;
    }

    /** The operations behind /exec by kind, so clients do not have to hardcode which ones need POST. */
    static Map<String, Object> operations() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("read", Operations.names(Operations.Kind.READ));
        m.put("write", Operations.names(Operations.Kind.WRITE));
        m.put("dangerous", Operations.names(Operations.Kind.DANGEROUS));
        return m;
    }

    /** Implementation-Version from the jar manifest, else the module version, else "dev". */
    static String version() {
        Package pkg = FxPilotServer.class.getPackage();
        String v = pkg == null ? null : pkg.getImplementationVersion();
        if (v == null || v.isBlank()) {
            v = FxPilotServer.class.getModule().getDescriptor() == null ? null
                    : FxPilotServer.class.getModule().getDescriptor().rawVersion().orElse(null);
        }
        return v == null || v.isBlank() ? "dev" : v;
    }

    /**
     * DNS rebinding guard: a page on evil.example that resolves to 127.0.0.1 is same-origin with this
     * endpoint, so binding to loopback alone does not keep browsers out. Browsers send the page's host in
     * {@code Host} and an {@code Origin} on POST and cross-origin requests; FxPilot clients send
     * {@code Host: 127.0.0.1:<port>} and no {@code Origin}.
     */
    private boolean fromLoopbackClient(HttpExchange ex) throws IOException {
        int port = server.getAddress().getPort();
        String host = ex.getRequestHeaders().getFirst("Host");
        if (!isLoopbackHost(host, port)) {
            sendJson(ex, 403, error(Codes.HOST_REJECTED, "Host header '" + host + "' does not name this endpoint; "
                    + "use http://127.0.0.1:" + port, null));
            return false;
        }
        if (ex.getRequestHeaders().containsKey("Origin")) {
            sendJson(ex, 403, error(Codes.ORIGIN_REJECTED, "requests from web pages (Origin header) are not accepted", null));
            return false;
        }
        return true;
    }

    static boolean isLoopbackHost(String host, int port) {
        if (host == null) {
            return false;
        }
        String h = host.trim().toLowerCase(Locale.ROOT);
        for (String name : new String[]{"127.0.0.1", "localhost", "[::1]"}) {
            if (h.equals(name + ":" + port) || (port == 80 && h.equals(name))) {
                return true;
            }
        }
        return false;
    }

    private boolean authorized(HttpExchange ex) throws IOException {
        if (token != null && !token.isEmpty()) {
            String given = ex.getRequestHeaders().getFirst("X-FxPilot-Token");
            if (given == null || !MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8),
                    token.getBytes(StandardCharsets.UTF_8))) {
                sendJson(ex, 401, error(Codes.UNAUTHORIZED, "missing or wrong X-FxPilot-Token", null));
                return false;
            }
            return true;
        }
        if (isPost(ex) && ex.getRequestHeaders().getFirst("X-FxPilot-Client") == null) {
            sendJson(ex, 403, error(Codes.FORBIDDEN, "POST requires the header X-FxPilot-Client. It stops browser pages from "
                    + "triggering actions on the local endpoint; the FxPilot MCP server sends it automatically.", null));
            return false;
        }
        return true;
    }

    private static boolean isPost(HttpExchange ex) {
        return "POST".equalsIgnoreCase(ex.getRequestMethod());
    }

    private static void requirePost(HttpExchange ex) {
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

    private static Map<String, Object> error(String code, String message, Map<String, Object> details) {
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

    private static void sendJson(HttpExchange ex, int status, Object body) throws IOException {
        byte[] bytes = Json.write(body instanceof List || body instanceof Map ? body : String.valueOf(body))
                .getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
