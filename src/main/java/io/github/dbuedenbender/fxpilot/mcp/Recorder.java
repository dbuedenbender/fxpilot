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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Record &amp; replay of tool calls, plus the assertions shared by {@code fx_assert} and {@code fx_wait_for}.
 * Replay execution lives in {@link ReplayRunner}; the CLI entry point in {@link ReplayCli}.
 */
final class Recorder {
    private static volatile List<Object> recording;
    private static String recordingName;
    private static String recordingStartedAt;
    /** Variable name per PasswordField and typed text (node ref + NUL + text) that the recording replaced. */
    private static Map<String, String> secrets;

    /** Arguments that carry the text an action puts into its target node. */
    private static final List<String> TEXT_ARGS = List.of("text", "value");

    private Recorder() {
    }

    static boolean isRecording() {
        return recording != null;
    }

    static synchronized Map<String, Object> startRecording(Map<String, Object> a) {
        if (recording != null) {
            return Results.toolError("Already recording '" + recordingName + "'. Call fx_record_stop first.");
        }
        Object name = a.get("name");
        recording = new ArrayList<>();
        secrets = new LinkedHashMap<>();
        recordingName = name == null || String.valueOf(name).isBlank() ? "recording" : String.valueOf(name);
        recordingStartedAt = Instant.now().toString();
        return Results.text("Recording '" + recordingName + "' started. Mutating tools and passing fx_assert calls are "
                + "captured; fx_record_stop returns or writes the JSON plan.");
    }

    static synchronized Map<String, Object> stopRecording(Map<String, Object> a) throws Exception {
        if (recording == null) {
            return Results.toolError("Not recording. Call fx_record_start first.");
        }
        List<Object> steps = recording;
        recording = null;
        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("fxpilot", FxPilotMcpServer.VERSION);
        plan.put("planVersion", PLAN_VERSION);
        plan.put("name", recordingName);
        plan.put("createdAt", recordingStartedAt);
        List<String> secretNames = new ArrayList<>(new LinkedHashSet<>(secrets.values()));
        secrets = null; // its keys hold the typed passwords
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
            return Results.text(json);
        }
        Path path = ToolCatalog.writablePath(String.valueOf(file));
        if (path.getParent() != null) {
            Files.createDirectories(path.getParent());
        }
        Files.writeString(path, json, StandardCharsets.UTF_8);
        return Results.text("Recording '" + plan.get("name") + "' stopped: " + steps.size()
                + " step(s) written to " + path.toAbsolutePath() + secretsHint(secretNames));
    }

    private static String secretsHint(List<String> names) {
        if (names.isEmpty()) {
            return "";
        }
        return ". Text typed into password fields is not stored; the plan uses ${" + String.join("}, ${", names)
                + "} instead. Pass the values on replay (fx_replay variables or --var " + names.get(0) + "=...).";
    }

    static synchronized void recordStep(String tool, Map<String, Object> args, Map<String, Object> result) {
        if (recording == null || Boolean.TRUE.equals(result.get("isError")) || !ToolCatalog.isRecorded(tool)) {
            return;
        }
        Map<String, Object> recorded = copyArgs(args);
        Map<?, ?> passwordField = passwordFieldOf(result);
        if (passwordField != null) {
            redact(recorded, "${" + secretName(passwordField, firstText(recorded)) + "}");
        } else if (Boolean.TRUE.equals(recorded.get("sensitive")) && firstText(recorded) != null) {
            // a PIN or API key in an ordinary TextField: the caller marks it, the endpoint cannot know
            redact(recorded, "${" + secretName(null, firstText(recorded)) + "}");
        }
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("tool", tool);
        step.put("args", recorded);
        recording.add(step);
    }

    /**
     * The target node from an action result when it is a PasswordField; the endpoint marks those as
     * {@code redacted} and never returns their text.
     */
    private static Map<?, ?> passwordFieldOf(Map<String, Object> result) {
        Object body;
        try {
            body = Json.parse(Results.textOf(result));
        } catch (RuntimeException e) {
            return null; // not every tool answers with JSON
        }
        Object node = body instanceof Map ? ((Map<?, ?>) body).get("node") : null;
        return node instanceof Map && Boolean.TRUE.equals(((Map<?, ?>) node).get("redacted")) ? (Map<?, ?>) node : null;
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
        if (recording == null) {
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