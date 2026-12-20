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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Record &amp; replay of tool calls, plus the assertions shared by {@code fx_assert} and {@code fx_wait_for}.
 * Replay execution lives in {@link ReplayRunner}; the CLI entry point in {@link ReplayCli}.
 */
final class Recorder {
    private enum Mode { AGENT, USER }

    private static volatile Mode mode;
    private static volatile List<Object> recording;
    private static String recordingName;
    private static String recordingStartedAt;
    private static boolean paused;
    /** Variable name per PasswordField and typed text (node ref + NUL + text) that the recording replaced. */
    private static Map<String, String> secrets;
    /** Endpoint base URL of a user-interaction recording, used when later calls omit port. */
    private static String recordingBase;
    /** A stopped user-interaction plan that could not be written yet (bad or forbidden path). */
    private static Map<String, Object> pendingUserPlan;
    private static List<Map<String, Object>> pendingUserSkipped;
    private static List<Map<String, Object>> pendingUserWarnings;

    /** Arguments that carry the text an action puts into its target node. */
    private static final List<String> TEXT_ARGS = List.of("text", "value");

    private Recorder() {
    }

    static synchronized boolean isRecording() {
        return mode != null;
    }

    static synchronized Map<String, Object> startRecording(Map<String, Object> a) {
        if (mode != null) {
            return Results.toolError("Already recording '" + recordingName + "'. Call fx_record_stop first.");
        }
        Object rawSource = a.get("source");
        String source = rawSource == null || String.valueOf(rawSource).isBlank()
                ? "agent" : String.valueOf(rawSource).trim().toLowerCase(Locale.ROOT);
        if (!"agent".equals(source) && !"user".equals(source)) {
            throw new RpcError(-32602, "Invalid params: source must be 'agent' or 'user', not '" + rawSource + "'");
        }
        Object name = a.get("name");
        String resolvedName = name == null || String.valueOf(name).isBlank() ? "recording" : String.valueOf(name);
        if ("user".equals(source)) {
            return startUserRecording(a, resolvedName);
        }
        mode = Mode.AGENT;
        recording = new ArrayList<>();
        secrets = new LinkedHashMap<>();
        recordingName = resolvedName;
        recordingStartedAt = Instant.now().toString();
        paused = false;
        return Results.text("Recording '" + recordingName + "' started. Mutating tools and passing fx_assert calls are "
                + "captured; fx_record_stop returns or writes the JSON plan.");
    }

    private static Map<String, Object> startUserRecording(Map<String, Object> a, String name) {
        String base = EndpointClient.baseUrl(a.get("port"));
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("name", name);
        String body;
        try {
            body = EndpointClient.post("/record/start", args, base);
        } catch (RpcError e) {
            throw e;
        } catch (Exception e) {
            return endpointFailure(e, base);
        }
        mode = Mode.USER;
        recording = null;
        secrets = null;
        recordingName = name;
        recordingBase = base;
        paused = false;
        pendingUserPlan = null;
        pendingUserSkipped = null;
        pendingUserWarnings = null;
        Map<?, ?> status = null;
        try {
            Object parsed = Json.parse(body);
            if (parsed instanceof Map) {
                status = (Map<?, ?>) parsed;
            }
        } catch (RuntimeException ignored) {
            // keep the local name/start time if the endpoint answer was not the expected envelope
        }
        Object startedAt = status == null ? null : status.get("startedAt");
        recordingStartedAt = startedAt == null ? Instant.now().toString() : String.valueOf(startedAt);
        return Results.text("Recording '" + recordingName + "' started in user-interaction mode. Perform the actions "
                + "in the app; use fx_record_pause, fx_record_resume, fx_record_discard and fx_record_stop.");
    }

    static synchronized Map<String, Object> stopRecording(Map<String, Object> a) throws Exception {
        if (mode == null) {
            return Results.toolError("Not recording. Call fx_record_start first.");
        }
        if (mode == Mode.USER) {
            return stopUserRecording(a);
        }
        List<Object> steps = recording;
        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("fxpilot", FxPilotMcpServer.VERSION);
        plan.put("planVersion", PLAN_VERSION);
        plan.put("name", recordingName);
        plan.put("createdAt", recordingStartedAt);
        List<String> secretNames = new ArrayList<>(new LinkedHashSet<>(secrets.values()));
        if (!secretNames.isEmpty()) {
            plan.put("secrets", secretNames);
        }
        plan.put("steps", steps);
        Object override = a.get("name");
        if (override != null && !String.valueOf(override).isBlank()) {
            plan.put("name", String.valueOf(override));
        }
        String json = Json.write(plan);
        Object file = a.get("file");
        if (file == null || String.valueOf(file).isBlank()) {
            clearRecording();
            return Results.text(json);
        }
        // Keep the recording until the file has been written: a bad path or I/O error must not lose it.
        Path path = ToolCatalog.writablePath(String.valueOf(file));
        if (path.getParent() != null) {
            Files.createDirectories(path.getParent());
        }
        Files.writeString(path, json, StandardCharsets.UTF_8);
        clearRecording();
        return Results.text("Recording '" + plan.get("name") + "' stopped: " + steps.size()
                + " step(s) written to " + path.toAbsolutePath() + secretsHint(secretNames));
    }

    private static Map<String, Object> stopUserRecording(Map<String, Object> a) throws Exception {
        List<Map<String, Object>> skipped;
        List<Map<String, Object>> warnings;
        Map<String, Object> plan;
        if (pendingUserPlan != null) {
            plan = pendingUserPlan;
            skipped = pendingUserSkipped == null ? new ArrayList<>() : pendingUserSkipped;
            warnings = pendingUserWarnings == null ? new ArrayList<>() : pendingUserWarnings;
        } else {
            String base = endpointBase(a);
            String body;
            try {
                body = EndpointClient.post("/record/stop", new LinkedHashMap<>(), base);
            } catch (RpcError e) {
                throw e;
            } catch (HttpFailure | IOException e) {
                return endpointFailure(e, base);
            }
            Object parsed;
            try {
                parsed = Json.parse(body);
            } catch (RuntimeException e) {
                return Results.toolError("Unexpected /record/stop response: " + body);
            }
            if (!(parsed instanceof Map)) {
                return Results.toolError("Unexpected /record/stop response: " + body);
            }
            Map<String, Object> envelope = Results.asMap(parsed);
            if (!(envelope.get("plan") instanceof Map)) {
                return Results.toolError("Unexpected /record/stop response: " + body);
            }
            plan = new LinkedHashMap<>(Results.asMap(envelope.get("plan")));
            pendingUserPlan = plan;
            pendingUserSkipped = mapList(envelope.get("skipped"));
            pendingUserWarnings = mapList(envelope.get("warnings"));
            skipped = pendingUserSkipped;
            warnings = pendingUserWarnings;
        }
        Object override = a.get("name");
        if (override != null && !String.valueOf(override).isBlank()) {
            plan.put("name", String.valueOf(override));
        }
        if (!(plan.get("fxpilot") instanceof String) || String.valueOf(plan.get("fxpilot")).isBlank()) {
            plan.put("fxpilot", FxPilotMcpServer.VERSION);
        }
        plan.put("planVersion", PLAN_VERSION);
        List<String> secretNames = new ArrayList<>();
        if (plan.get("secrets") instanceof List) {
            for (Object secret : (List<?>) plan.get("secrets")) {
                secretNames.add(String.valueOf(secret));
            }
        }
        List<?> steps = plan.get("steps") instanceof List ? (List<?>) plan.get("steps") : List.of();
        String json = Json.write(plan);
        Object file = a.get("file");
        if (file == null || String.valueOf(file).isBlank()) {
            clearRecording();
            return Results.text(json);
        }
        // The endpoint stopped its recording; keep the returned plan until the file has been written so a
        // forbidden or bad path can be retried with an allowed one.
        Path path = ToolCatalog.writablePath(String.valueOf(file));
        if (path.getParent() != null) {
            Files.createDirectories(path.getParent());
        }
        Files.writeString(path, json, StandardCharsets.UTF_8);
        String planName = String.valueOf(plan.get("name"));
        clearRecording();
        return Results.text("Recording '" + planName + "' stopped: " + steps.size()
                + " step(s) written to " + path.toAbsolutePath() + secretsHint(secretNames)
                + skippedHint(skipped) + warningsHint(warnings));
    }

    static synchronized Map<String, Object> pauseRecording(Map<String, Object> a) {
        if (mode == null) {
            return Results.toolError("Not recording. Call fx_record_start first.");
        }
        if (mode == Mode.USER) {
            if (pendingUserPlan != null) {
                return Results.toolError("Recording has already stopped; call fx_record_stop to write the pending plan "
                        + "or fx_record_discard to drop it.");
            }
            String base = endpointBase(a);
            try {
                EndpointClient.post("/record/pause", new LinkedHashMap<>(), base);
            } catch (RpcError e) {
                throw e;
            } catch (Exception e) {
                return endpointFailure(e, base);
            }
            return Results.text("Recording paused.");
        }
        if (paused) {
            return Results.toolError("Recording is already paused.");
        }
        paused = true;
        return Results.text("Recording paused. Actions are ignored until fx_record_resume.");
    }

    static synchronized Map<String, Object> resumeRecording(Map<String, Object> a) {
        if (mode == null) {
            return Results.toolError("Not recording. Call fx_record_start first.");
        }
        if (mode == Mode.USER) {
            if (pendingUserPlan != null) {
                return Results.toolError("Recording has already stopped; call fx_record_stop to write the pending plan "
                        + "or fx_record_discard to drop it.");
            }
            String base = endpointBase(a);
            try {
                EndpointClient.post("/record/resume", new LinkedHashMap<>(), base);
            } catch (RpcError e) {
                throw e;
            } catch (Exception e) {
                return endpointFailure(e, base);
            }
            return Results.text("Recording resumed.");
        }
        if (!paused) {
            return Results.toolError("Recording is not paused.");
        }
        paused = false;
        return Results.text("Recording resumed.");
    }

    static synchronized Map<String, Object> discardRecording(Map<String, Object> a) {
        if (mode == null) {
            return Results.toolError("Not recording. Call fx_record_start first.");
        }
        if (mode == Mode.USER) {
            int count;
            if (pendingUserPlan != null) {
                List<?> steps = pendingUserPlan.get("steps") instanceof List
                        ? (List<?>) pendingUserPlan.get("steps") : List.of();
                count = steps.size();
                clearRecording();
                return Results.text("Recording discarded: " + count + " captured step(s) dropped.");
            }
            String base = endpointBase(a);
            String body;
            try {
                body = EndpointClient.post("/record/discard", new LinkedHashMap<>(), base);
            } catch (RpcError e) {
                throw e;
            } catch (Exception e) {
                return endpointFailure(e, base);
            }
            count = 0;
            try {
                Object parsed = Json.parse(body);
                if (parsed instanceof Map && ((Map<?, ?>) parsed).get("discardedSteps") instanceof Number) {
                    count = ((Number) ((Map<?, ?>) parsed).get("discardedSteps")).intValue();
                }
            } catch (RuntimeException ignored) {
                // the endpoint accepted the discard; use the reported count when available
            }
            clearRecording();
            return Results.text("Recording discarded: " + count + " captured step(s) dropped.");
        }
        int count = recording == null ? 0 : recording.size();
        clearRecording();
        return Results.text("Recording discarded: " + count + " captured step(s) dropped.");
    }

    private static String endpointBase(Map<String, Object> a) {
        if (a.get("port") != null) {
            return EndpointClient.baseUrl(a.get("port"));
        }
        return recordingBase != null ? recordingBase : EndpointClient.baseUrl(null);
    }

    private static Map<String, Object> endpointFailure(Exception e, String base) {
        if (e instanceof HttpFailure) {
            return Results.toolError(e.getMessage());
        }
        if (e instanceof ConnectException) {
            return Results.toolError("Cannot reach the app at " + base + ". Start it with the FxPilot endpoint enabled "
                    + "(-Dfxpilot.port=<port> or -javaagent:fxpilot.jar=port=<port>).");
        }
        return Results.toolError("I/O error talking to " + base + ": " + e);
    }

    private static List<Map<String, Object>> mapList(Object raw) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (raw instanceof List) {
            for (Object item : (List<?>) raw) {
                if (item instanceof Map) {
                    out.add(new LinkedHashMap<>(Results.asMap(item)));
                }
            }
        }
        return out;
    }

    private static String skippedHint(List<Map<String, Object>> skipped) {
        return reportHint("Skipped", skipped, "unmappable action(s)", "skipped");
    }

    private static String warningsHint(List<Map<String, Object>> warnings) {
        return reportHint("Warnings", warnings, "best-effort action(s)", "warnings");
    }

    private static String reportHint(String label, List<Map<String, Object>> entries, String what, String field) {
        if (entries.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(". ").append(label).append(' ').append(entries.size())
                .append(' ').append(what).append(": ");
        int shown = Math.min(3, entries.size());
        for (int i = 0; i < shown; i++) {
            if (i > 0) {
                sb.append("; ");
            }
            Map<String, Object> entry = entries.get(i);
            sb.append(entry.get("action")).append(": ").append(entry.get("reason"));
        }
        if (entries.size() > shown) {
            sb.append("; ...");
        }
        return sb.append(". The plan contains a '").append(field).append("' array with details.").toString();
    }

    private static void clearRecording() {
        mode = null;
        recording = null;
        secrets = null; // its keys hold the typed passwords
        paused = false;
        recordingName = null;
        recordingStartedAt = null;
        recordingBase = null;
        pendingUserPlan = null;
        pendingUserSkipped = null;
        pendingUserWarnings = null;
    }

    private static String secretsHint(List<String> names) {
        if (names.isEmpty()) {
            return "";
        }
        return ". Text typed into password fields is not stored; the plan uses ${" + String.join("}, ${", names)
                + "} instead. Pass the values on replay (fx_replay variables or --var " + names.get(0) + "=...).";
    }

    static synchronized void recordStep(String tool, Map<String, Object> args, Map<String, Object> result) {
        if (mode != Mode.AGENT || recording == null || paused
                || Boolean.TRUE.equals(result.get("isError")) || !ToolCatalog.isRecorded(tool)) {
            return;
        }
        Map<String, Object> recorded = copyArgs(args);
        Map<?, ?> body = resultBody(result);
        Map<?, ?> passwordField = passwordFieldOf(body);
        String text = firstText(recorded);
        if (passwordField != null) {
            redact(recorded, "${" + secretName(passwordField, text) + "}");
        } else if (sensitiveFlag(recorded) && text != null) {
            // a PIN or API key in an ordinary TextField: the caller marks it, the endpoint cannot know
            redact(recorded, "${" + secretName(null, text) + "}");
        } else if (text != null && !text.isEmpty() && isPending(body) && mayTargetPasswordField(tool, recorded)) {
            // A pending action may not yet have reached the endpoint task (or its target node info is missing).
            // Conservatively redact text/value instead of ever writing a possible password into a plan.
            redact(recorded, "${" + secretName(null, text) + "}");
        }
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("tool", tool);
        step.put("args", recorded);
        recording.add(step);
    }

    private static Map<?, ?> resultBody(Map<String, Object> result) {
        try {
            Object body = Json.parse(Results.textOf(result));
            return body instanceof Map ? (Map<?, ?>) body : null;
        } catch (RuntimeException e) {
            return null; // not every tool answers with JSON
        }
    }

    /**
     * The target node from an action result when it is a PasswordField; the endpoint marks those as
     * {@code redacted} and never returns their text.
     */
    private static Map<?, ?> passwordFieldOf(Map<?, ?> body) {
        Object node = body == null ? null : body.get("node");
        return node instanceof Map && Boolean.TRUE.equals(((Map<?, ?>) node).get("redacted")) ? (Map<?, ?>) node : null;
    }

    private static boolean isPending(Map<?, ?> body) {
        return body != null && "pending".equals(body.get("status"));
    }

    private static boolean sensitiveFlag(Map<String, Object> args) {
        Object value = args.get("sensitive");
        return Boolean.TRUE.equals(value)
                || value instanceof String && "true".equalsIgnoreCase(((String) value).trim());
    }

    /** Tools that can write text into a PasswordField and therefore must be redacted when the answer is pending. */
    private static boolean mayTargetPasswordField(String tool, Map<String, Object> args) {
        if ("fx_set_text".equals(tool) || "fx_type".equals(tool) || "fx_text".equals(tool)
                || "fx_property".equals(tool)) {
            return true;
        }
        if ("fx_exec".equals(tool)) {
            Object op = args.get("op");
            return "textAction".equals(op) || "propertySet".equals(op);
        }
        return false;
    }

    /** fx_exec carries the operation arguments in a nested {@code args} object. */
    @SuppressWarnings("unchecked")
    private static void redact(Map<String, Object> args, String placeholder) {
        for (String key : TEXT_ARGS) {
            if (args.get(key) != null) {
                args.put(key, placeholder);
            }
        }
        if (args.get("args") instanceof Map) {
            Map<String, Object> nested = new LinkedHashMap<>((Map<String, Object>) args.get("args"));
            redact(nested, placeholder);
            args.put("args", nested);
        }
    }

    private static String firstText(Map<String, Object> args) {
        for (String key : TEXT_ARGS) {
            if (args.get(key) != null) {
                return String.valueOf(args.get(key));
            }
        }
        return args.get("args") instanceof Map ? firstText(Results.asMap(args.get("args"))) : null;
    }

    /**
     * One variable per field and text: the field's fx:id where that is a usable name, otherwise password;
     * a second, different text gets password2 and so on, so a replay types what was typed.
     */
    private static String secretName(Map<?, ?> node, String text) {
        String key = (node == null ? "sensitive" : node.get("ref")) + "\u0000" + text;
        String known = secrets.get(key);
        if (known != null) {
            return known;
        }
        Object id = node == null ? null : node.get("id");
        String base = id != null && String.valueOf(id).matches("[A-Za-z0-9_.-]+") ? String.valueOf(id) : "password";
        String name = base;
        for (int n = 2; secrets.containsValue(name); n++) {
            name = base + n;
        }
        secrets.put(key, name);
        return name;
    }

    static synchronized void recordAssert(Map<String, Object> args) {
        if (mode != Mode.AGENT || recording == null || paused) {
            return;
        }
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("tool", "fx_assert");
        step.put("args", copyArgs(args));
        recording.add(step);
    }

    /** Recorded plans must be portable, so the target port is not part of the plan. */
    private static Map<String, Object> copyArgs(Map<String, Object> args) {
        Map<String, Object> copy = new LinkedHashMap<>(args);
        copy.remove("port");
        return copy;
    }
    /** Current plan format, written by fx_record_stop; plans without the field are version 1 (FxPilot 1.0/1.1). */
    static final int PLAN_VERSION = 1;

    static Map<String, Object> assertNode(Map<String, Object> a) throws Exception {
        return Assertions.assertNode(a);
    }

    static Assertions.Evaluation evaluate(Map<String, Object> a) throws Exception {
        return Assertions.evaluate(a);
    }

    static Map<String, Object> replay(Map<String, Object> a) throws Exception {
        return ReplayRunner.replay(a);
    }

    static Map<String, Object> replay(Map<String, Object> a, boolean cliMode) throws Exception {
        return ReplayRunner.replay(a, cliMode);
    }

    static int replayMain(String[] args) throws Exception {
        return ReplayCli.replayMain(args);
    }
}
