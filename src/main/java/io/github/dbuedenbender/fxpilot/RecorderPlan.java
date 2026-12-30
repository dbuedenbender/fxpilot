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

import javafx.scene.Node;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The data of one recording: its state, the recorded steps and the report of what could not be recorded. */
final class RecorderPlan {

    enum State { RECORDING, PAUSED, FINISHED }

    final String name;
    private final String startedAt = Instant.now().toString();
    private State state = State.RECORDING;
    private final List<Map<String, Object>> steps = new ArrayList<>();
    private final List<Map<String, Object>> skipped = new ArrayList<>();
    private final List<Map<String, Object>> warnings = new ArrayList<>();
    private final Set<String> secrets = new LinkedHashSet<>();

    RecorderPlan(String name) {
        this.name = name == null || name.isBlank() ? "recording" : name;
    }

    State state() {
        return state;
    }

    void state(State newState) {
        state = newState;
    }

    boolean isRecording() {
        return state == State.RECORDING;
    }

    int size() {
        return steps.size();
    }

    void addStep(String tool, Map<String, Object> args) {
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("tool", tool);
        step.put("args", args);
        steps.add(step);
    }

    /** The arguments of the last step if it used this tool, else null. */
    @SuppressWarnings("unchecked")
    Map<String, Object> lastArgs(String tool) {
        Map<String, Object> last = steps.isEmpty() ? null : steps.get(steps.size() - 1);
        return last == null || !tool.equals(last.get("tool")) ? null : (Map<String, Object>) last.get("args");
    }

    /** Reserves a variable name that this plan does not use yet. */
    String addSecret(String base) {
        String variable = base;
        for (int n = 2; secrets.contains(variable); n++) {
            variable = base + n;
        }
        secrets.add(variable);
        return variable;
    }

    boolean denied(String action, String selector, Node node) {
        try {
            DenyList.checkDenied(selector, node);
            return false;
        } catch (FxPilotException e) {
            skip(action, Codes.NODE_DENIED + ": " + e.getMessage(), selector);
            return true;
        }
    }

    void skip(String action, String reason, String target) {
        skipped.add(reportEntry(action, reason, target));
    }

    void warn(String action, String reason, String target) {
        Map<String, Object> entry = reportEntry(action, reason, target);
        if (!warnings.contains(entry)) {
            warnings.add(entry);
        }
    }

    private static Map<String, Object> reportEntry(String action, String reason, String target) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("action", action);
        entry.put("reason", reason);
        if (target != null && !target.isEmpty()) {
            entry.put("target", target);
        }
        return entry;
    }

    Map<String, Object> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", state == State.PAUSED ? "paused" : "recording");
        m.put("recording", true);
        m.put("paused", state == State.PAUSED);
        m.put("name", name);
        m.put("startedAt", startedAt);
        m.put("steps", steps.size());
        putReport(m);
        return m;
    }

    /** The answer of a stopped recording with the finished plan. */
    Map<String, Object> result() {
        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("fxpilot", FxPilotServer.version());
        plan.put("planVersion", 1);
        plan.put("name", name);
        plan.put("createdAt", startedAt);
        if (!secrets.isEmpty()) {
            plan.put("secrets", new ArrayList<>(secrets));
        }
        plan.put("source", "user");
        if (!skipped.isEmpty()) {
            plan.put("skipped", copyEntries(skipped));
        }
        if (!warnings.isEmpty()) {
            plan.put("warnings", copyEntries(warnings));
        }
        plan.put("steps", new ArrayList<>(steps));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "stopped");
        result.put("name", name);
        result.put("steps", steps.size());
        putReport(result);
        result.put("plan", plan);
        return result;
    }

    private void putReport(Map<String, Object> m) {
        if (!secrets.isEmpty()) {
            m.put("secrets", new ArrayList<>(secrets));
        }
        if (!skipped.isEmpty()) {
            m.put("skipped", copyEntries(skipped));
        }
        if (!warnings.isEmpty()) {
            m.put("warnings", copyEntries(warnings));
        }
    }

    private static List<Map<String, Object>> copyEntries(List<Map<String, Object>> entries) {
        List<Map<String, Object>> copy = new ArrayList<>();
        for (Map<String, Object> item : entries) {
            copy.add(new LinkedHashMap<>(item));
        }
        return copy;
    }
}
