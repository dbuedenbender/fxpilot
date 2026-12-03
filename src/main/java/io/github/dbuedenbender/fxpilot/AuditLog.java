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

/**
 * Optional JSONL audit trail of write requests and failed requests, configured with {@code fxpilot.auditFile} /
 * {@code FXPILOT_AUDIT_FILE} (disabled when blank). Only metadata is logged: time, path, operation, selector,
 * window, action and the stable error code. Never the token, the request body, typed text or error messages,
 * which can quote typed text. The file is rotated to {@code <name>.1} at 8 MiB.
 */
final class AuditLog {

    static final long MAX_BYTES = 8L * 1024 * 1024;

    private final Path file;
    private boolean failureLogged;

    AuditLog(String raw) {
        this.file = raw == null || raw.isBlank() ? null : Path.of(raw.trim()).toAbsolutePath();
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
        entry.put("path", path);
        putIfPresent(entry, "op", p.get("op"));
        putIfPresent(entry, "selector", p.get("selector"));
        putIfPresent(entry, "window", p.get("window"));
        putIfPresent(entry, "action", p.get("action"));
        append(entry);
    }

    /** One failed request; the message is left out because it can contain typed text. */
    void error(String path, String code) {
        if (file == null) {
            return;
        }
        Map<String, Object> entry = base("error");
        entry.put("path", path);
        putIfPresent(entry, "code", code);
        append(entry);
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
