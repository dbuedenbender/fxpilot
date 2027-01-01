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

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * MCP server (stdio, JSON-RPC 2.0) that exposes the FxPilot endpoint of a running JavaFX
 * application as tools. No dependencies; run with {@code java -jar fxpilot.jar} (JDK 11+).
 *
 * <p>Environment: FXPILOT_URL (default http://127.0.0.1:8765), FXPILOT_TOKEN (optional; without it the
 * token file of an endpoint started with {@code token=auto} is used), FXPILOT_TOOLS
 * ({@code core|standard|all}; unset lists core and keeps standard tools callable) and FXPILOT_DANGEROUS ({@code false} hides fx_web, fx_property
 * and fx_image). A safety switch that is neither true nor false ends the server with exit code 2. Every tool also accepts an optional "port" argument to address another app on 127.0.0.1.
 */
public final class FxPilotMcpServer {

    /** Protocol versions this server implements, newest first. */
    static final List<String> SUPPORTED_PROTOCOLS = List.of("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05");
    /** The only one of them with JSON-RPC batches, which a server must accept there. */
    private static final String BATCH_PROTOCOL = "2025-03-26";
    static final String VERSION = serverVersion();

    private FxPilotMcpServer() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            System.exit(ReplayCli.main(args));
        }
        String invalid = ToolPolicy.invalidSetting();
        if (invalid != null) {
            System.err.println("[fxpilot] " + invalid);
            System.exit(2);
        }
        PrintStream out = new PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true, "UTF-8");
        System.setOut(System.err);
        serve(new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)), out);
    }

    /**
     * Reads JSON-RPC lines from {@code in} until EOF and writes replies to {@code out}. Requests run on a pool
     * of four worker threads. Read-only calls may overlap (e.g. an {@code fx_find} while an {@code fx_wait_for}
     * waits); every other call runs alone. The {@link Gate} admits requests strictly in the order they were
     * read, so two actions never swap places. A reply is written as soon as it is ready; clients match it by id.
     * The reader stays free to answer {@code ping} itself, whatever the workers wait for, and to take a
     * {@code notifications/cancelled}, which interrupts the request it names (or drops it if it has not started).
     * A cancelled request gets no reply, as the MCP specification asks.
     */
    static void serve(BufferedReader in, PrintStream out) throws Exception {
        ExecutorService worker = Executors.newFixedThreadPool(WORKERS, r -> {
            Thread t = new Thread(r, "fxpilot-mcp-worker");
            t.setDaemon(true);
            return t;
        });
        Dispatcher dispatcher = new Dispatcher(worker);
        Consumer<Object> writer = reply -> {
            String json = Json.write(reply);
            synchronized (out) {
                out.println(json);
            }
        };
        boolean batches = false;
        try {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                Object parsed;
                try {
                    parsed = Json.parse(line);
                } catch (Json.ParseException e) {
                    parsed = e;
                }
                if (batches && parsed instanceof List && !((List<?>) parsed).isEmpty()) {
                    List<?> messages = (List<?>) parsed;
                    BatchReply batch = new BatchReply(messages.size(), writer);
                    for (int i = 0; i < messages.size(); i++) {
                        int index = i;
                        dispatcher.accept(messages.get(i), new Reply(response -> batch.complete(index, response)));
                    }
                    continue;
                }
                if (parsed instanceof Map && "initialize".equals(((Map<?, ?>) parsed).get("method"))) {
                    Object params = ((Map<?, ?>) parsed).get("params");
                    batches = BATCH_PROTOCOL.equals(negotiate(
                            params instanceof Map ? ((Map<?, ?>) params).get("protocolVersion") : null));
                }
                dispatcher.accept(parsed, new Reply(response -> {
                    if (response != null) {
                        writer.accept(response);
                    }
                }));
            }
        } finally {
            // EOF: let the requests already read finish and answer
            worker.shutdown();
            worker.awaitTermination(Long.MAX_VALUE, TimeUnit.DAYS);
        }
    }

    /** Worker threads; read-only calls beyond this number wait for a free thread. */
    static final int WORKERS = 4;

    /** Runs messages on the workers; only the reader thread calls {@link #accept}. */
    private static final class Dispatcher {
        private final ExecutorService worker;
        private final Gate gate = new Gate();
        private final Map<String, Pending> running = new ConcurrentHashMap<>();

        Dispatcher(ExecutorService worker) {
            this.worker = worker;
        }

        void accept(Object message, Reply reply) {
            String cancelled = cancelledRequest(message);
            if (cancelled != null) {
                Pending pending = running.remove(cancelled);
                if (pending != null) {
                    pending.reply.send(null);
                    pending.task.cancel(true);
                    // Only a task that never entered the gate needs its ticket released here; an entered
                    // task may still be running (interrupts are cooperative) and releases in its finally.
                    gate.cancelWaiting(pending.ticket);
                }
                reply.send(null);
                return;
            }
            if (message instanceof Map && "ping".equals(((Map<?, ?>) message).get("method"))) {
                reply.send(handle(message));
                return;
            }
            String key = requestKey(message);
            // the ticket is drawn here, on the reader thread, which fixes the order of admission
            Gate.Ticket ticket = gate.ticket(readOnlyRequest(message));
            AtomicReference<Pending> self = new AtomicReference<>();
            FutureTask<Void> task = new FutureTask<>(() -> {
                Map<String, Object> response = null;
                try {
                    gate.enter(ticket);
                    response = handle(message);
                } finally {
                    if (key != null) {
                        running.remove(key, self.get());
                    }
                    // before the release, so that the replies of two actions keep the order of the actions
                    reply.send(response);
                    gate.release(ticket);
                }
                return null;
            });
            Pending pending = new Pending(task, ticket, reply);
            self.set(pending);
            if (key != null) {
                running.put(key, pending);
            }
            worker.execute(task);
        }
    }

    private static final class Pending {
        final FutureTask<Void> task;
        final Gate.Ticket ticket;
        final Reply reply;

        Pending(FutureTask<Void> task, Gate.Ticket ticket, Reply reply) {
            this.task = task;
            this.ticket = ticket;
            this.reply = reply;
        }
    }

    /** Takes the first answer to a message, null for "no reply" (notification, cancelled), and ignores later ones. */
    private static final class Reply {
        private final AtomicBoolean sent = new AtomicBoolean();
        private final Consumer<Map<String, Object>> target;

        Reply(Consumer<Map<String, Object>> target) {
            this.target = target;
        }

        void send(Map<String, Object> response) {
            if (sent.compareAndSet(false, true)) {
                target.accept(response);
            }
        }
    }

    /** Collects the replies of a JSON-RPC batch and writes them as one array when the last one is there. */
    private static final class BatchReply {
        private final Object[] responses;
        private final Consumer<Object> writer;
        private int open;

        BatchReply(int size, Consumer<Object> writer) {
            this.responses = new Object[size];
            this.writer = writer;
            this.open = size;
        }

        synchronized void complete(int index, Map<String, Object> response) {
            responses[index] = response;
            if (--open > 0) {
                return;
            }
            List<Object> replies = new ArrayList<>();
            for (Object r : responses) {
                if (r != null) {
                    replies.add(r);
                }
            }
            if (!replies.isEmpty()) {
                writer.accept(replies);
            }
        }
    }

    /**
     * A read/write gate with first-come-first-served admission. A ticket may enter once every earlier ticket has
     * entered (or was released) and nothing it conflicts with is inside: a read waits for an active write, a
     * write waits for everything. So consecutive reads share the gate, and a read that arrives after a write
     * never overtakes it. Unlike a ReentrantReadWriteLock the ticket is not bound to a thread, which lets the
     * reader thread fix the order and lets it release a ticket whose task was cancelled before it ran.
     * The executor runs tasks in submission order, so the earliest waiting ticket always has a thread.
     */
    static final class Gate {

        static final class Ticket {
            final long number;
            final boolean read;
            boolean entered;
            boolean released;

            Ticket(long number, boolean read) {
                this.number = number;
                this.read = read;
            }
        }

        private long issued;
        private final Deque<Ticket> waiting = new ArrayDeque<>();
        private int readers;
        private boolean writer;

        synchronized Ticket ticket(boolean read) {
            Ticket t = new Ticket(issued++, read);
            waiting.addLast(t);
            return t;
        }

        synchronized void enter(Ticket t) throws InterruptedException {
            while (!t.released && !(waiting.peekFirst() == t && (t.read ? !writer : !writer && readers == 0))) {
                wait();
            }
            if (t.released) {
                throw new InterruptedException("cancelled");
            }
            waiting.removeFirst();
            t.entered = true;
            if (t.read) {
                readers++;
            } else {
                writer = true;
            }
            notifyAll();
        }

        /** Leaves the gate, or gives up a place in the queue; a second call does nothing. */
        synchronized void release(Ticket t) {
            if (t.released) {
                return;
            }
            t.released = true;
            if (!t.entered) {
                waiting.remove(t);
            } else if (t.read) {
                readers--;
            } else {
                writer = false;
            }
            notifyAll();
        }

        /**
         * Cancels a ticket that is still waiting. An entered ticket is left alone: its task may still be
         * running after Thread.interrupt() and must release the gate only when it has actually finished.
         */
        synchronized void cancelWaiting(Ticket t) {
            if (t.entered || t.released) {
                return;
            }
            t.released = true;
            waiting.remove(t);
            notifyAll();
        }

        synchronized boolean idle() {
            return waiting.isEmpty() && readers == 0 && !writer;
        }
    }

    /**
     * Calls that only read may overlap. Everything that can change the app, the recording or a file runs
     * alone, and so does every call while a recording is active: read tools such as fx_assert and fx_wait_for
     * append to the recording.
     */
    static boolean readOnlyRequest(Object parsed) {
        if (!(parsed instanceof Map)) {
            return false;
        }
        Map<?, ?> msg = (Map<?, ?>) parsed;
        Object method = msg.get("method");
        if (!(method instanceof String)) {
            return true; // a response to a request of ours, or an invalid message that only gets an error
        }
        String name = (String) method;
        if ("ping".equals(name) || "tools/list".equals(name)) {
            return true;
        }
        if (!"tools/call".equals(name)) {
            return false; // initialize and unknown methods keep their place in line
        }
        Object params = msg.get("params");
        Object tool = params instanceof Map ? ((Map<?, ?>) params).get("name") : null;
        if (!(tool instanceof String)) {
            return false;
        }
        ToolCatalog.Entry entry = ToolCatalog.entry((String) tool);
        return entry != null && entry.kind == ToolCatalog.Kind.READ && !Recorder.isRecording();
    }

    /** {@code requestId} of a {@code notifications/cancelled}, as a {@link #requestKey} key; otherwise null. */
    static String cancelledRequest(Object parsed) {
        if (!(parsed instanceof Map) || !"notifications/cancelled".equals(((Map<?, ?>) parsed).get("method"))) {
            return null;
        }
        Object params = ((Map<?, ?>) parsed).get("params");
        Object id = params instanceof Map ? ((Map<?, ?>) params).get("requestId") : null;
        return id == null ? null : Json.write(id);
    }

    /** JSON text of the request id, so that 1 and "1" stay different; null for notifications and errors. */
    private static String requestKey(Object parsed) {
        if (!(parsed instanceof Map) || ((Map<?, ?>) parsed).get("method") == null
                || ((Map<?, ?>) parsed).get("id") == null) {
            return null;
        }
        return Json.write(((Map<?, ?>) parsed).get("id"));
    }

    /** Computes the answer for one message; null for notifications and responses. */
    private static Map<String, Object> handle(Object parsed) {
        Object id = null;
        Map<String, Object> response;
        try {
            if (parsed instanceof Json.ParseException) {
                throw (Json.ParseException) parsed;
            }
            if (!(parsed instanceof Map)) {
                throw new RpcError(-32600, "Invalid Request: expected a JSON object");
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> msg = (Map<String, Object>) parsed;
            id = msg.get("id");
            Object methodValue = msg.get("method");
            if (methodValue == null) {
                if (msg.containsKey("id") && !msg.containsKey("result") && !msg.containsKey("error")) {
                    throw new RpcError(-32600, "Invalid Request: method is missing");
                }
                return null; // a response to a request of ours
            }
            if (!(methodValue instanceof String)) {
                throw new RpcError(-32600, "Invalid Request: method must be a string");
            }
            String method = (String) methodValue;
            if (!msg.containsKey("id")) {
                return null; // notification
            }
            Map<String, Object> params = msg.get("params") == null ? Map.of() : Results.asMap(msg.get("params"));
            response = result(id, dispatch(method, params));
        } catch (RpcError e) {
            response = error(id, e.code, e.getMessage());
        } catch (Json.ParseException e) {
            response = error(id, -32700, "Parse error: " + e.getMessage());
        } catch (InterruptedException e) {
            response = error(id, -32603, "interrupted");
        } catch (Exception | StackOverflowError e) {
            // a StackOverflowError (e.g. from a pathological plan) must not end the server
            response = error(id, -32603, e.toString());
        }
        return response;
    }

    static Object dispatch(String method, Map<String, Object> params) throws Exception {
        switch (method) {
            case "initialize": {
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("protocolVersion", negotiate(params.get("protocolVersion")));
                r.put("capabilities", Map.of("tools", Map.of()));
                r.put("serverInfo", Map.of("name", "fxpilot", "version", VERSION));
                r.put("instructions", instructions());
                return r;
            }
            case "ping":
                return Map.of();
            case "tools/list":
                return Map.of("tools", ToolCatalog.list());
            case "tools/call":
                if (!(params.get("name") instanceof String)) {
                    throw new RpcError(-32602, "Invalid params: name must be a string");
                }
                return ToolCatalog.callTool((String) params.get("name"),
                        params.get("arguments") == null ? Map.of() : Results.asMap(params.get("arguments")));
            default:
                throw new RpcError(-32601, "Method not found: " + method);
        }
    }

    /** The client instructions sent in the MCP initialize result. */
    static String instructions() {
        return McpInstructions.instructions();
    }
    /**
     * The client's version if this server implements it, otherwise the newest one it does; the client
     * then decides whether it can continue (MCP lifecycle, version negotiation).
     */
    static String negotiate(Object requested) {
        String v = requested == null ? null : String.valueOf(requested);
        return v != null && SUPPORTED_PROTOCOLS.contains(v) ? v : SUPPORTED_PROTOCOLS.get(0);
    }

    private static Map<String, Object> result(Object id, Object result) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jsonrpc", "2.0");
        m.put("id", id);
        m.put("result", result);
        return m;
    }

    private static Map<String, Object> error(Object id, int code, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jsonrpc", "2.0");
        m.put("id", id);
        m.put("error", Map.of("code", code, "message", message == null ? "error" : message));
        return m;
    }

    /** Implementation-Version from the jar manifest, "dev" when running without one. */
    private static String serverVersion() {
        Package pkg = FxPilotMcpServer.class.getPackage();
        String v = pkg == null ? null : pkg.getImplementationVersion();
        return v == null || v.isBlank() ? "dev" : v;
    }
}
