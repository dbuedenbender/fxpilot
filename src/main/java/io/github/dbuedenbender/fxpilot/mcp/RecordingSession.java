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
 * Mutable state of the active agent or user-interaction recording. One instance belongs to a
 * {@link Recorder}; keeping the state here keeps the public facade small and makes the state machine
 * easier to test and review.
 */
final class RecordingSession {

    private enum Mode { AGENT, USER }

    private volatile Mode mode;
    private volatile List<Object> recording;
    private String recordingName;
    private String recordingStartedAt;
    private boolean paused;
    /** Variable name per PasswordField and typed text (node ref + NUL + text) that the recording replaced. */
    private Map<String, String> secrets;
    /** Replacement per uid= selector of the current recording, looked up before the action can remove the node. */
    private Map<String, String> stableSelectors;
    /** Steps of an agent recording that will probably not replay in another run of the application. */
    private List<Map<String, Object>> stepWarnings;
    /** Endpoint base URL of a user-interaction recording, used when later calls omit port. */
    private String recordingBase;
    /** A stopped user-interaction plan that could not be written yet (bad or forbidden path). */
    private Map<String, Object> pendingUserPlan;
    private List<Map<String, Object>> pendingUserSkipped;
    private List<Map<String, Object>> pendingUserWarnings;

    /** Arguments that carry the text an action puts into its target node. */
    private static final List<String> TEXT_ARGS = List.of("text", "value");

    /** Without the lock: the thread that reads the client's messages asks, and must not wait for a running call. */
    boolean isRecording() {
        return mode != null;
    }

    synchronized Map<String, Object> startRecording(Map<String, Object> a) {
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
        stableSelectors = new LinkedHashMap<>();
        stepWarnings = new ArrayList<>();
        recordingName = resolvedName;
        recordingStartedAt = Instant.now().toString();
        paused = false;
        return Results.text("Recording '" + recordingName + "' started. Mutating tools and passing fx_assert calls are "
                + "captured; fx_record_stop returns or writes the JSON plan.");
    }

    private Map<String, Object> startUserRecording(Map<String, Object> a, String name) {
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

    synchronized Map<String, Object> stopRecording(Map<String, Object> a) throws Exception {
        if (mode == null) {
            return Results.toolError("Not recording. Call fx_record_start first.");
        }
        if (mode == Mode.USER) {
            return stopUserRecording(a);
        }
        List<Object> steps = withoutSecretValues(recording);
        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("fxpilot", FxPilotMcpServer.VERSION);
        plan.put("planVersion", Recorder.PLAN_VERSION);
        plan.put("name", recordingName);
        plan.put("createdAt", recordingStartedAt);
        List<String> secretNames = new ArrayList<>(new LinkedHashSet<>(secrets.values()));
        if (!secretNames.isEmpty()) {
            plan.put("secrets", secretNames);
        }
        plan.put("steps", steps);
        if (!stepWarnings.isEmpty()) {
            plan.put("warnings", stepWarnings);
        }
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
        String warnings = warningsHint(stepWarnings);
        clearRecording();
        return Results.text("Recording '" + plan.get("name") + "' stopped: " + steps.size()
                + " step(s) written to " + path.toAbsolutePath() + secretsHint(secretNames) + warnings);
    }

    private List<Object> withoutSecretValues(List<Object> steps) {
        Map<String, String> variables = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : secrets.entrySet()) {
            variables.putIfAbsent(e.getKey().substring(e.getKey().indexOf('\0') + 1), e.getValue());
        }
        SecretScrubber scrubber = new SecretScrubber(variables);
        List<Object> out = new ArrayList<>();
        for (Object step : steps) {
            Map<String, Object> copy = new LinkedHashMap<>(Results.asMap(step));
            copy.put("args", scrubber.scrub(Results.asMap(copy.get("args"))));
            out.add(copy);
        }
        return out;
    }

    private Map<String, Object> stopUserRecording(Map<String, Object> a) throws Exception {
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
            } catch (HttpFailure e) {
                if ("CONFLICT".equals(e.code)) {
                    String lost = recordingName;
                    clearRecording();
                    return Results.toolError(e.getMessage() + "\nThe application no longer has the recording '" + lost
                            + "', probably because it was restarted; its steps are lost. Start again with "
                            + "fx_record_start.");
                }
                return endpointFailure(e, base);
            } catch (IOException e) {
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
        plan.put("planVersion", Recorder.PLAN_VERSION);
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

    synchronized Map<String, Object> pauseRecording(Map<String, Object> a) {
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

    synchronized Map<String, Object> resumeRecording(Map<String, Object> a) {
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

    synchronized Map<String, Object> discardRecording(Map<String, Object> a) {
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
            } catch (Exception e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                clearRecording();
                if (e instanceof HttpFailure && "CONFLICT".equals(((HttpFailure) e).code)) {
                    return Results.text("Recording discarded. The application had already dropped it, probably because "
                            + "it was restarted.");
                }
                return Results.text("Recording discarded here, but the application did not confirm it and may still be "
                        + "recording: " + Results.textOf(endpointFailure(e, base)));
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

    private String endpointBase(Map<String, Object> a) {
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

    private void clearRecording() {
        mode = null;
        recording = null;
        secrets = null; // its keys hold the typed passwords
        stableSelectors = null;
        stepWarnings = null;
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
                + "} instead. Pass the values on replay (fx_replay variables, --var-env " + names.get(0)
                + "=ENVIRONMENT_VARIABLE or --var-file " + names.get(0) + "=path).";
    }

    /** Looks up stable selectors for the uid= and label= selectors of a call that is about to run and may be recorded. */
    void beforeCall(Map<String, Object> args, String base) throws InterruptedException {
        Map<String, String> target;
        synchronized (this) {
            if (mode != Mode.AGENT || paused) {
                return;
            }
            target = stableSelectors;
        }
        // the lookups are HTTP calls that can take seconds, so they run without the lock
        Map<String, String> found = new LinkedHashMap<>();
        for (String uid : StableSelectors.uids(args)) {
            String stable = StableSelectors.resolve(uid, base);
            if (stable != null) {
                found.put(uid, stable);
            }
        }
        for (Map<String, Object> label : StableSelectors.labels(args)) {
            found.put(StableSelectors.key(label), StableSelectors.resolveLabel(label, base));
        }
        synchronized (this) {
            target.putAll(found);
        }
    }

    /** Repeats the lookup of label= selectors whose field appeared only during the call, as after fx_wait_for. */
    void afterCall(Map<String, Object> args, String base) throws InterruptedException {
        List<Map<String, Object>> open = new ArrayList<>();
        Map<String, String> target;
        synchronized (this) {
            if (mode != Mode.AGENT || paused) {
                return;
            }
            target = stableSelectors;
            for (Map<String, Object> label : StableSelectors.labels(args)) {
                if (target.get(StableSelectors.key(label)) == null) {
                    open.add(label);
                }
            }
        }
        Map<String, String> found = new LinkedHashMap<>();
        for (Map<String, Object> label : open) {
            found.put(StableSelectors.key(label), StableSelectors.resolveLabel(label, base));
        }
        synchronized (this) {
            target.putAll(found);
        }
    }

    /** Adds the step with stable selectors, or with a warning where the plan depends on this run or on positions. */
    private void addStep(String tool, Map<String, Object> args) {
        for (String uid : StableSelectors.uids(args)) {
            String stable = stableSelectors.get(uid);
            if (stable == null) {
                warn(tool, uid, "no stable selector was found for " + uid + ", which is only valid in this run of the "
                        + "application; replace it before replaying the plan");
            } else if (stable.startsWith("ref=")) {
                warn(tool, stable, uid + " was replaced by a positional ref=, which breaks when the layout changes; "
                        + "give the node an fx:id");
            }
        }
        for (Map<String, Object> label : StableSelectors.labels(args)) {
            Object selector = label.get("selector");
            String stable = stableSelectors.get(StableSelectors.key(label));
            if (stable != null && stable.isEmpty()) {
                warn(tool, String.valueOf(selector), "the field of " + selector + " was inferred from its place next to the label, and no "
                        + "stable selector was found; use setLabelFor() or give the field an fx:id");
            } else if (stable != null && stable.startsWith("ref=")) {
                warn(tool, stable, selector + " was replaced by a positional ref=, because its field was only inferred "
                        + "from its place next to the label; use setLabelFor() or give the field an fx:id");
            }
        }
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("tool", tool);
        step.put("args", StableSelectors.replace(args, stableSelectors));
        recording.add(step);
    }

    private void warn(String tool, String target, String reason) {
        Map<String, Object> warning = new LinkedHashMap<>();
        warning.put("action", tool);
        warning.put("reason", "step " + (recording.size() + 1) + ": " + reason);
        warning.put("target", target);
        stepWarnings.add(warning);
    }

    synchronized void recordStep(String tool, Map<String, Object> args, Map<String, Object> result) {
        if (mode != Mode.AGENT || recording == null || paused
                || Boolean.TRUE.equals(result.get("isError")) || !ToolCatalog.isRecorded(tool)
                // the id of a pending action is only known to this run of the application
                || "fx_exec".equals(tool) && "actionStatus".equals(args.get("op"))) {
            return;
        }
        Map<String, Object> recorded = copyArgs(args);
        if ("fx_screenshot_diff".equals(tool)) {
            recorded.remove("update"); // a replay must compare with the baseline, not replace it
        }
        Map<?, ?> body = resultBody(result);
        Map<?, ?> passwordField = passwordFieldOf(body);
        String text = firstText(recorded);
        if (passwordField != null) {
            redact(recorded, "${" + secretName(passwordField, text) + "}");
        } else if (sensitiveFlag(recorded) && text != null) {
            // a PIN or API key in an ordinary TextField: the caller marks it, the endpoint cannot know
            redact(recorded, "${" + secretName(null, text) + "}");
        } else if (text != null && !text.isEmpty() && isPending(body) && !isOrdinaryField(body)
                && mayTargetPasswordField(tool, recorded)) {
            // A pending action may not yet have reached the endpoint task (or its target node info is missing).
            // Conservatively redact text/value instead of ever writing a possible password into a plan.
            redact(recorded, "${" + secretName(null, text) + "}");
        }
        addStep(tool, recorded);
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

    /** A pending answer names its target with redacted=false when it is known not to be a PasswordField. */
    private static boolean isOrdinaryField(Map<?, ?> body) {
        Object node = body == null ? null : body.get("node");
        return node instanceof Map && Boolean.FALSE.equals(((Map<?, ?>) node).get("redacted"));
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
    private String secretName(Map<?, ?> node, String text) {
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

    synchronized void recordAssert(Map<String, Object> args) {
        if (mode != Mode.AGENT || recording == null || paused) {
            return;
        }
        addStep("fx_assert", copyArgs(args));
    }

    /** Recorded plans must be portable, so the target port is not part of the plan. */
    private static Map<String, Object> copyArgs(Map<String, Object> args) {
        Map<String, Object> copy = new LinkedHashMap<>(args);
        copy.remove("port");
        return copy;
    }
}
