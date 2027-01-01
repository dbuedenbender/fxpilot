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
import com.sun.net.httpserver.HttpServer;
import javafx.scene.Node;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.io.IOException;
import java.io.OutputStream;
import java.net.BindException;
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
 * {@code GET /proof} needs no token: with it a client checks that the endpoint knows the token before sending it.
 * {@link #setNotes(String)} or {@code -Dfxpilot.notes=...} publish
 * application-specific hints (e.g. dangerous buttons) via /health. {@code fxpilot.auditFile} writes a JSONL
 * audit trail of write requests (see {@link AuditLog}).
 */
public final class FxPilotServer {

    /** Version of the HTTP API: additive changes keep it, breaking changes raise it. */
    static final String API_VERSION = "1";

    /** Token value that turns authentication off; without a token the endpoint uses {@code auto}. */
    static final String NO_TOKEN = "none";

    private static final long BIND_RETRY_INTERVAL_MS = 200;

    private static FxPilotServer instance;
    /** Retries a failed bind in agent mode; null when no retry is pending. */
    private static Thread bindRetry;
    private static volatile String notes;

    private final HttpServer server;
    private static final int MAX_HTTP_THREADS = 8;

    private final ExecutorService executor;
    private final RequestWatchdog watchdog = new RequestWatchdog();
    private Thread tokenCleanup;
    private final String token;
    private final boolean tokenFile;
    final boolean readOnly;
    final AuditLog audit;
    final HumanRecorder recorder = new HumanRecorder();
    private final long startedAt = System.currentTimeMillis();
    final AtomicLong requests = new AtomicLong();
    private volatile String lastErrorCode;

    private FxPilotServer(int port, String token, boolean readOnly) throws IOException {
        String mode = token == null || token.trim().isEmpty() ? TokenFile.AUTO : token.trim();
        this.tokenFile = TokenFile.AUTO.equalsIgnoreCase(mode);
        this.token = tokenFile ? TokenFile.generate() : NO_TOKEN.equalsIgnoreCase(mode) ? null : mode;
        this.readOnly = readOnly;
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
        server.setExecutor(task -> executor.execute(watchdog.watch(task)));
        server.createContext("/", new EndpointRouter(this)::handle);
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
        try {
            tryStart(port, token);
        } catch (BindException e) {
            couldNotStart(port, e);
        }
    }

    /**
     * Like {@link #start(int, String)}, but keeps trying in the background for {@code retryMillis} while the
     * port cannot be bound. An app that restarts itself starts the new JVM before the old one has released the
     * port. A later call replaces a pending retry, so the most recent port and token win.
     */
    static synchronized void startRetrying(int port, String token, long retryMillis) {
        try {
            tryStart(port, token);
        } catch (BindException e) {
            cancelBindRetry();
            System.err.println("[fxpilot] could not bind port " + port + ", retrying for " + retryMillis + " ms: " + e);
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(retryMillis);
            bindRetry = new Thread(() -> retryBind(port, token, deadline), "fxpilot-bind-retry");
            bindRetry.setDaemon(true);
            bindRetry.start();
        }
    }

    private static void retryBind(int port, String token, long deadline) {
        while (true) {
            try {
                Thread.sleep(BIND_RETRY_INTERVAL_MS);
            } catch (InterruptedException e) {
                return;
            }
            synchronized (FxPilotServer.class) {
                if (bindRetry != Thread.currentThread()) {
                    return; // cancelled by stop() or replaced by a later start
                }
                try {
                    tryStart(port, token);
                    bindRetry = null;
                    return;
                } catch (BindException e) {
                    if (System.nanoTime() - deadline >= 0) {
                        bindRetry = null;
                        couldNotStart(port, e);
                        return;
                    }
                }
            }
        }
    }

    private static void cancelBindRetry() {
        if (bindRetry != null) {
            bindRetry.interrupt();
            bindRetry = null;
        }
    }

    private static void couldNotStart(int port, Exception e) {
        System.err.println("[fxpilot] could not start on port " + port + ": " + e);
    }

    /** Reports every failure itself except a failed bind, which the caller may want to retry. */
    private static void tryStart(int port, String token) throws BindException {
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
            // before the constructor binds the port: a lock that cannot take effect must keep the endpoint from
            // starting, and an invalid setting must not be retried like a busy port
            EndpointSwitches switches = EndpointSwitches.read();
            DenyList.setDenyPatterns(parsePatterns(config("fxpilot.deny", "FXPILOT_DENY")));
            instance = new FxPilotServer(port, token, switches.readOnly);
            Policy.setDangerousAllowed(switches.dangerous);
            // HttpServer.create has bound the port already; the token file is written before start(), so no
            // request is answered while a client can still find no (or the previous run's) token file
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
            instance.startAsDaemon();
            instance.warnIfOpen();
            System.err.println("[fxpilot] " + switches);
            System.err.println("[fxpilot] listening on http://127.0.0.1:" + bound);
        } catch (BindException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            if (instance != null) {
                if (instance.tokenFile) {
                    TokenFile.deleteIfOwned(instance.server.getAddress().getPort(), instance.token);
                }
                if (instance.tokenCleanup != null) {
                    try {
                        Runtime.getRuntime().removeShutdownHook(instance.tokenCleanup);
                    } catch (IllegalStateException | SecurityException ignored) {
                        // JVM is already shutting down or forbids removing hooks; the hook will delete the token file
                    }
                }
                instance.server.stop(0);
                instance.executor.shutdownNow();
                instance.watchdog.shutdown();
            }
            instance = null;
            couldNotStart(port, e);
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
        cancelBindRetry();
        if (instance != null) {
            instance.recorder.shutdown();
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
            instance.watchdog.shutdown();
            instance.audit.close();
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

    void failed(String path, String code) {
        lastErrorCode = code;
        audit.error(path, code);
    }

    /** A request that failed before it was authenticated; anyone on the machine can send those. */
    void rejected(String path, String code) {
        lastErrorCode = code;
        audit.rejected(path, code);
    }

    /**
     * Answers a client's challenge without authentication, so the client can check that this process knows the
     * token before it sends the token or any input. See {@link EndpointProof}.
     */
    Map<String, Object> proof(String nonce) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("apiVersion", API_VERSION);
        if (token == null || token.isEmpty()) {
            m.put("auth", "none");
            return m;
        }
        if (!EndpointProof.validNonce(nonce)) {
            throw new FxPilotException(400, Codes.BAD_REQUEST, "nonce must be 22 to 128 base64url characters");
        }
        m.put("auth", "token");
        m.put("proof", EndpointProof.compute(token, server.getAddress().getPort(), nonce));
        return m;
    }

    Map<String, Object> health() {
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
        m.put("strictSelectors", FxThread.strictSelectors());
        m.put("denyPatterns", DenyList.size());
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
        List<Map<String, Object>> failures = PendingActions.INSTANCE.failures();
        if (!failures.isEmpty()) {
            m.put("failedActions", failures);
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
    boolean fromLoopbackClient(HttpExchange ex) {
        int port = server.getAddress().getPort();
        String host = ex.getRequestHeaders().getFirst("Host");
        if (!isLoopbackHost(host, port)) {
            throw new FxPilotException(403, Codes.HOST_REJECTED, "Host header '" + host + "' does not name this endpoint; "
                    + "use http://127.0.0.1:" + port);
        }
        if (ex.getRequestHeaders().containsKey("Origin")) {
            throw new FxPilotException(403, Codes.ORIGIN_REJECTED, "requests from web pages (Origin header) are not accepted");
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


    static void parse(String raw, Map<String, String> into) {
        EndpointRouter.parse(raw, into);
    }

    boolean authorized(HttpExchange ex) {
        if (token != null && !token.isEmpty()) {
            String given = ex.getRequestHeaders().getFirst("X-FxPilot-Token");
            if (given == null || !MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8),
                    token.getBytes(StandardCharsets.UTF_8))) {
                throw new FxPilotException(401, Codes.UNAUTHORIZED, "missing or wrong X-FxPilot-Token");
            }
            return true;
        }
        if (EndpointRouter.isPost(ex) && ex.getRequestHeaders().getFirst("X-FxPilot-Client") == null) {
            throw new FxPilotException(403, Codes.FORBIDDEN, "POST requires the header X-FxPilot-Client. It stops browser pages from "
                    + "triggering actions on the local endpoint; the FxPilot MCP server sends it automatically.");
        }
        return true;
    }
}