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

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * What became of actions that were answered with {@code pending}. The caller has its answer by then, so a handler
 * that fails later would only show up on the application's stderr.
 *
 * <p>Entries are texts and numbers only: no nodes, no request parameters and no exception messages. An application
 * often puts the input into its message ("PIN 4711 is wrong"), and this list outlives the request, so a failure is
 * described by its code, the exception types and the place in the code. Answers come from this class alone, without
 * the FX thread, because that thread is usually busy while someone asks.
 */
final class PendingActions {

    static final int MAX_ENTRIES = 100;
    /** Failures listed by {@code /health}. */
    static final int MAX_FAILURES = 5;
    private static final int MAX_CAUSES = 5;

    static final PendingActions INSTANCE = new PendingActions();

    private static final class Entry {
        private final long startedAt = System.nanoTime();
        private long finishedAt;
        private String status = "running";
        private String code;
        private String message;
    }

    /** Part of every id, so that an id from an earlier run of the application is unknown instead of someone else's. */
    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private long count;

    /** Registers an action that is still running and returns its id. */
    synchronized String started() {
        if (entries.size() >= MAX_ENTRIES) {
            forgetOne();
        }
        String id = run + "-" + ++count;
        entries.put(id, new Entry());
        return id;
    }

    /** The oldest finished action, or the oldest one if all are running. */
    private void forgetOne() {
        String oldest = null;
        for (Map.Entry<String, Entry> e : entries.entrySet()) {
            if (e.getValue().finishedAt != 0) {
                oldest = e.getKey();
                break;
            }
            oldest = oldest == null ? e.getKey() : oldest;
        }
        entries.remove(oldest);
    }

    /** Stores the outcome; {@code error} is null for an action that succeeded. */
    void finished(String id, Throwable error) {
        String code = error == null ? null : FxThread.failure(error).code;
        String message = error == null ? null : describe(error);
        synchronized (this) {
            Entry entry = entries.get(id);
            if (entry == null) {
                return;
            }
            entry.finishedAt = System.nanoTime();
            entry.status = error == null ? "done" : "failed";
            entry.code = code;
            entry.message = message;
        }
    }

    /** {@code running}, {@code done} or {@code failed} with code and message. */
    synchronized Map<String, Object> status(String id) {
        Entry entry = entries.get(id.trim());
        if (entry == null) {
            throw new FxPilotException(404, Codes.ITEM_NOT_FOUND, "No pending action '" + id + "'. The endpoint keeps the "
                    + "last " + MAX_ENTRIES + " pending actions of this run of the application.");
        }
        return info(id.trim(), entry);
    }

    /** The latest failures, oldest first. */
    synchronized List<Map<String, Object>> failures() {
        List<Map<String, Object>> failed = new ArrayList<>();
        for (Map.Entry<String, Entry> e : entries.entrySet()) {
            if ("failed".equals(e.getValue().status)) {
                failed.add(info(e.getKey(), e.getValue()));
            }
        }
        return new ArrayList<>(failed.subList(Math.max(0, failed.size() - MAX_FAILURES), failed.size()));
    }

    private static Map<String, Object> info(String id, Entry entry) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("actionId", id);
        m.put("status", entry.status);
        long end = entry.finishedAt == 0 ? System.nanoTime() : entry.finishedAt;
        m.put("durationMs", (end - entry.startedAt) / 1_000_000);
        if (entry.code != null) {
            m.put("code", entry.code);
            m.put("message", entry.message);
        }
        return m;
    }

    private static String describe(Throwable error) {
        StringBuilder text = new StringBuilder("The action failed after it was answered with pending: ");
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable t = error; t != null && seen.size() < MAX_CAUSES && seen.add(t); t = t.getCause()) {
            text.append(seen.size() == 1 ? "" : ", caused by ").append(t.getClass().getName());
            StackTraceElement place = place(t);
            if (place != null) {
                text.append(" at ").append(place);
            }
        }
        return text.append(". The exception's own text is left out, because it can contain input; it is on the "
                + "application's stderr.").toString();
    }

    /** The first stack frame outside the JDK and JavaFX. */
    private static StackTraceElement place(Throwable t) {
        for (StackTraceElement frame : t.getStackTrace()) {
            String type = frame.getClassName();
            if (!type.startsWith("java.") && !type.startsWith("javafx.") && !type.startsWith("com.sun.")
                    && !type.startsWith("jdk.") && !type.startsWith("sun.")) {
                return frame;
            }
        }
        return null;
    }
}
