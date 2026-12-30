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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Optional JSONL audit trail of write requests and failed requests, configured with {@code fxpilot.auditFile} /
 * {@code FXPILOT_AUDIT_FILE} (disabled when blank). Only metadata is logged: time, path, operation, selector,
 * window, action and the stable error code. Never the token, the request body, typed text or error messages,
 * which can quote typed text. The file is rotated to {@code <name>.1} at 8 MiB.
 *
 * <p>Requests rejected before authentication are counted, not logged one by one: any local process can send them,
 * and a flood would otherwise rotate the records of accepted requests away.
 */
final class AuditLog {

    static final long MAX_BYTES = 8L * 1024 * 1024;
    static final int MAX_PATH = 200;
    static final long MIN_REJECTED_INTERVAL_MS = TimeUnit.MINUTES.toMillis(1);
    static final long MAX_REJECTED_INTERVAL_MS = TimeUnit.HOURS.toMillis(1);

    /** Rejected requests with one error code since the last line about them. */
    private static final class Rejected {
        private long count;
        private String path;
        private boolean written;
        private long writtenAt;
        private long intervalMs = MIN_REJECTED_INTERVAL_MS;
    }

    private final Path file;
    private final LongSupplier clockMs;
    private final Map<String, Rejected> rejected = new LinkedHashMap<>();
    private boolean failureLogged;

    AuditLog(String raw) {
        this(raw, () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
    }

    AuditLog(String raw, LongSupplier clockMs) {
        this.file = raw == null || raw.isBlank() ? null : Path.of(raw.trim()).toAbsolutePath();
        this.clockMs = clockMs;
    }

    boolean enabled() {
        return file != null;
    }

    Path file() {
        return file;
    }

    /** One accepted write request; called after authentication and parameter parsing. */
    void request(String method, String path, Map<String, String> p) {
        if (file == null) {
            return;
        }
        Map<String, Object> entry = base("request");
        entry.put("method", method);
        entry.put("path", shortened(path));
        putIfPresent(entry, "op", p.get("op"));
        putIfPresent(entry, "selector", p.get("selector"));
        putIfPresent(entry, "window", p.get("window"));
        putIfPresent(entry, "action", p.get("action"));
        append(entry);
        writeRejected(false);
    }

    /** One failed request; the message is left out because it can contain typed text. */
    void error(String path, String code) {
        if (file == null) {
            return;
        }
        Map<String, Object> entry = base("error");
        entry.put("path", shortened(path));
        putIfPresent(entry, "code", code);
        append(entry);
    }

    /**
     * One request rejected before authentication. The first one of a code is written at once, later ones as a
     * {@code count} at intervals that double from a minute to an hour while the rejections go on.
     */
    synchronized void rejected(String path, String code) {
        if (file == null) {
            return;
        }
        Rejected r = rejected.computeIfAbsent(code, c -> new Rejected());
        r.count++;
        r.path = path;
        writeRejected(false);
    }

    /** Writes the counts that are still waiting for their interval. */
    void close() {
        writeRejected(true);
    }

    private synchronized void writeRejected(boolean all) {
        long now = clockMs.getAsLong();
        for (Map.Entry<String, Rejected> e : rejected.entrySet()) {
            Rejected r = e.getValue();
            long since = now - r.writtenAt;
            if (r.count == 0 || r.written && !all && since < r.intervalMs) {
                continue;
            }
            if (r.written) {
                r.intervalMs = since > 2 * MAX_REJECTED_INTERVAL_MS ? MIN_REJECTED_INTERVAL_MS
                        : Math.min(MAX_REJECTED_INTERVAL_MS, 2 * r.intervalMs);
            }
            Map<String, Object> entry = base("error");
            entry.put("path", shortened(r.path));
            entry.put("code", e.getKey());
            entry.put("rejected", true);
            entry.put("count", r.count);
            append(entry);
            r.written = true;
            r.writtenAt = now;
            r.count = 0;
        }
    }

    private static String shortened(String path) {
        return path == null || path.length() <= MAX_PATH ? path : path.substring(0, MAX_PATH) + "...";
    }

    private static Map<String, Object> base(String event) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("time", OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        entry.put("timeMs", System.currentTimeMillis());
        entry.put("event", event);
        return entry;
    }

    private static void putIfPresent(Map<String, Object> entry, String key, String value) {
        if (value != null && !value.isBlank()) {
            entry.put(key, value);
        }
    }

    private synchronized void append(Map<String, Object> entry) {
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            if (Files.exists(file) && Files.size(file) > MAX_BYTES) {
                Files.move(file, file.resolveSibling(file.getFileName() + ".1"), StandardCopyOption.REPLACE_EXISTING);
            }
            Files.write(file, (Json.write(entry) + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | RuntimeException e) {
            if (!failureLogged) {
                failureLogged = true;
                System.err.println("[fxpilot] audit log failed for " + file + ": " + e);
            }
        }
    }
}
