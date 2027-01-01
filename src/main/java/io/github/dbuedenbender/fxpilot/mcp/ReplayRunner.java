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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Replays recorded tool plans: validates plan files and variables, executes steps, and produces summaries,
 * failure screenshots and JUnit XML reports.
 */
final class ReplayRunner {

    private ReplayRunner() {
    }
    private static String readPlan(Path path) throws Exception {
        String text = Files.readString(path, StandardCharsets.UTF_8);
        // Windows editors (and PowerShell) may write a UTF-8 BOM, which is not part of the JSON.
        return !text.isEmpty() && text.charAt(0) == '\uFEFF' ? text.substring(1) : text;
    }
    /** Replays in progress; a plan that replays a plan would recurse without end. */
    private static int replayDepth;

    /** Set while a plan runs, also for steps nested in fx_batch or fx_retry; the handlers run on this thread. */
    private static final ThreadLocal<Boolean> BASELINE_UPDATES = new ThreadLocal<>();

    /** Whether the running replay may write screenshot baselines; null outside a replay. */
    static Boolean baselineUpdates() {
        return BASELINE_UPDATES.get();
    }

    static boolean replaying() {
        return BASELINE_UPDATES.get() != null;
    }

    static Map<String, Object> replay(Map<String, Object> a) throws Exception {
        return replay(a, false);
    }

    static Map<String, Object> replay(Map<String, Object> a, boolean cliMode) throws Exception {
        return replay(a, cliMode, Set.of());
    }

    /**
     * {@code cliMode} lets the CLI read a plan outside the working directory, like any user-named file.
     *
     * @param secretNames variables whose values no message or report may show, in addition to the plan's secrets
     */
    static Map<String, Object> replay(Map<String, Object> a, boolean cliMode, Set<String> secretNames) throws Exception {
        if (replayDepth > 0) {
            return Results.toolError("fx_replay cannot run inside a replayed plan");
        }
        replayDepth++;
        try {
            BASELINE_UPDATES.set(boolArg(a, "updateBaselines", false));
            Map<String, Object> result = replayPlan(a, cliMode, secretNames);
            Object structured = result.get("structuredContent");
            Object planError = structured instanceof Map ? ((Map<?, ?>) structured).get("error") : null;
            if (planError != null) {
                writePlanFailure(a, String.valueOf(planError));
            }
            return result;
        } catch (RpcError | Json.ParseException e) {
            writePlanFailure(a, e.getMessage());
            throw e;
        } finally {
            BASELINE_UPDATES.remove();
            replayDepth--;
        }
    }

    /** A plan that cannot run still gets its JUnit report, or CI would show no test instead of a failed one. */
    private static void writePlanFailure(Map<String, Object> a, String message) {
        try {
            JUnitReport report = new JUnitReport();
            report.failed("plan", 0, message);
            writeReport(a, report);
        } catch (IOException | RuntimeException e) {
            System.err.println("[fxpilot] cannot write the JUnit report: " + e.getMessage());
        }
    }

    private static void writeReport(Map<String, Object> a, JUnitReport report) throws IOException {
        String junitReport = Results.str(a.get("junitReport"));
        if (junitReport != null && !junitReport.isBlank()) {
            report.write(ToolCatalog.writablePath(junitReport));
        }
    }

    private static Map<String, Object> replayPlan(Map<String, Object> a, boolean cliMode, Set<String> secretNames)
            throws Exception {
        Object file = a.get("file");
        if (file == null || String.valueOf(file).isBlank()) {
            throw new RpcError(-32602, "file is required (path to a recorded plan)");
        }
        // the CLI user picks the plan; an MCP client is held to the working directory like for writes
        Path path = cliMode ? Path.of(String.valueOf(file)) : ToolCatalog.readablePath(String.valueOf(file));
        if (!Files.isReadable(path)) {
            return planError("Cannot read plan file " + path.toAbsolutePath());
        }
        Map<String, Object> plan = Results.asMap(Json.parse(readPlan(path)));
        Object rawVersion = plan.get("planVersion");
        if (rawVersion != null && (!(rawVersion instanceof Number)
                || ((Number) rawVersion).doubleValue() != Recorder.PLAN_VERSION)) {
            return planError("Plan " + path.getFileName() + " has unsupported planVersion " + rawVersion
                    + " (this version of FxPilot replays planVersion " + Recorder.PLAN_VERSION + ")");
        }
        Object rawSteps = plan.get("steps");
        if (!(rawSteps instanceof List)) {
            return planError("Plan " + path.getFileName() + " has no steps array");
        }
        List<?> steps = (List<?>) rawSteps;
        if (steps.isEmpty()) {
            return planError("Plan " + path.getFileName() + " has no steps, so a replay would check nothing");
        }
        validateSteps(steps);
        boolean stopOnError = boolArg(a, "stopOnError", true);
        boolean screenshotOnFailure = boolArg(a, "screenshotOnFailure", false);
        int retries = a.get("retries") instanceof Number ? ((Number) a.get("retries")).intValue() : 0;
        retries = Math.max(0, Math.min(10, retries));
        Map<String, Object> variables = a.get("variables") instanceof Map
                ? new LinkedHashMap<>(Results.asMap(a.get("variables"))) : new LinkedHashMap<>();
        // without this a replay would type the literal placeholder into the password field
        List<String> missing = new ArrayList<>();
        Map<String, String> secrets = new LinkedHashMap<>();
        for (String name : secretNames) {
            if (variables.get(name) != null) {
                secrets.put(name, String.valueOf(variables.get(name)));
            }
        }
        if (plan.get("secrets") instanceof List) {
            for (Object secret : (List<?>) plan.get("secrets")) {
                String name = String.valueOf(secret);
                if (!variables.containsKey(name) || variables.get(name) == null) {
                    missing.add(name);
                } else {
                    secrets.put(name, String.valueOf(variables.get(name)));
                }
            }
        }
        if (!missing.isEmpty()) {
            return planError("Plan " + path.getFileName() + " needs the password variable(s) "
                    + String.join(", ", missing) + ". Pass them with fx_replay variables={\"" + missing.get(0)
                    + "\": \"...\"}, --var-env " + missing.get(0) + "=ENVIRONMENT_VARIABLE or --var-file "
                    + missing.get(0) + "=path");
        }
        SecretMask mask = new SecretMask(secrets);
        // a ${name} without a value would be typed literally into the app; fail before the first step instead
        Set<String> unknown = new LinkedHashSet<>();
        for (Object rawStep : steps) {
            collectUnknownPlaceholders(rawStep instanceof Map ? ((Map<?, ?>) rawStep).get("args") : null,
                    variables.keySet(), unknown);
        }
        if (!unknown.isEmpty()) {
            String first = unknown.iterator().next();
            return planError("Plan " + path.getFileName() + " uses variable(s) without a value: "
                    + String.join(", ", unknown) + ". Pass them with fx_replay variables={\"" + first
                    + "\": \"...\"} or --var " + first + "=...");
        }
        boolean listSteps = boolArg(a, "listSteps", false);
        boolean dryRun = boolArg(a, "dryRun", false);
        if (dryRun) {
            List<String> notRunnable = notRunnable(steps, variables);
            if (!notRunnable.isEmpty()) {
                return planError("Plan " + path.getFileName() + " cannot run:\n  "
                        + mask.mask(String.join("\n  ", notRunnable)));
            }
        }
        if (listSteps || dryRun) {
            return checkOnly(path, steps, listSteps, dryRun);
        }
        long delayMs = a.get("delayMs") instanceof Number ? ((Number) a.get("delayMs")).longValue() : 300;
        delayMs = Math.max(0, Math.min(10_000, delayMs));
        long started = System.currentTimeMillis();
        StringBuilder failures = new StringBuilder();
        JUnitReport report = new JUnitReport();
        List<Map<String, Object>> failureDetails = new ArrayList<>();
        int passed = 0;
        int failed = 0;
        for (int i = 0; i < steps.size(); i++) {
            Map<String, Object> step = Results.asMap(steps.get(i));
            String tool = Results.str(step.get("tool"));
            String testcase = "step " + (i + 1) + " " + tool;
            long stepStarted = System.nanoTime();
            Map<String, Object> args = step.get("args") instanceof Map
                    ? new LinkedHashMap<>(Results.asMap(step.get("args")))
                    : new LinkedHashMap<>();
            args = resolveArgs(args, variables);
            if (a.get("port") != null) {
                args.put("port", a.get("port"));
            }
            Map<String, Object> result = null;
            for (int attempt = 0; attempt <= retries; attempt++) {
                try {
                    String blocked = blocked(tool, args);
                    result = blocked != null ? Results.toolError(blocked)
                            : "fx_assert".equals(tool) ? Assertions.assertNode(args, false)
                            : ToolCatalog.invoke(tool == null ? "" : tool, args, EndpointClient.baseUrl(args.get("port")));
                } catch (InterruptedException e) {
                    throw e; // the client cancelled the replay
                } catch (Exception e) {
                    result = Results.toolError(tool + " failed: " + e);
                }
                if (!Boolean.TRUE.equals(result.get("isError"))) {
                    break;
                }
                if (attempt < retries) {
                    ToolCatalog.Entry entry = ToolCatalog.entry(tool);
                    if (entry == null || !ToolHandlers.mayRepeat(entry, args, Results.textOf(result))) {
                        // like fx_retry: a click that failed half-way must not fire twice
                        result = Results.toolError(Results.textOf(result) + " (not retried: the action may have happened)");
                        break;
                    }
                    Thread.sleep(200);
                }
            }
            long stepNanos = System.nanoTime() - stepStarted;
            boolean failedStep = result == null || Boolean.TRUE.equals(result.get("isError"));
            if (failedStep) {
                failed++;
                String detail = result == null ? "no result" : mask.mask(Results.textOf(result));
                failures.append("  step ").append(i + 1).append(' ').append(tool).append(": ").append(detail).append('\n');
                Map<String, Object> failure = new LinkedHashMap<>();
                failure.put("step", i + 1);
                failure.put("tool", tool);
                failure.put("message", detail);
                failureDetails.add(failure);
                report.failed(testcase, stepNanos, detail);
                if (screenshotOnFailure) {
                    saveFailureScreenshot(args, "fxpilot/failure-step-" + (i + 1) + ".png", EndpointClient.baseUrl(args.get("port")));
                }
                if (stopOnError) {
                    for (int k = i + 1; k < steps.size(); k++) {
                        report.skipped("step " + (k + 1) + " " + Results.asMap(steps.get(k)).get("tool"));
                    }
                    break;
                }
            } else {
                passed++;
                report.passed(testcase, stepNanos);
            }
            if (i < steps.size() - 1 && delayMs > 0) {
                Thread.sleep(delayMs);
            }
        }
        long duration = System.currentTimeMillis() - started;
        writeReport(a, report);
        String summary = "Replay " + path.getFileName() + ": " + (passed + failed) + "/" + steps.size()
                + " step(s), passed=" + passed + ", failed=" + failed + ", durationMs=" + duration
                + ", status=" + (failed == 0 ? "PASS" : "FAIL");
        Map<String, Object> structured = new LinkedHashMap<>();
        structured.put("status", failed == 0 ? "PASS" : "FAIL");
        structured.put("passed", passed);
        structured.put("failed", failed);
        structured.put("steps", steps.size());
        structured.put("durationMs", duration);
        structured.put("failures", failureDetails);
        return failed == 0 ? Results.text(summary, structured)
                : Results.toolError(summary + "\n" + failures, structured);
    }

    private static final java.util.regex.Pattern PLACEHOLDER = java.util.regex.Pattern.compile("\\$\\{([^}]+)\\}");

    private static boolean boolArg(Map<String, Object> a, String name, boolean def) {
        Object value = a.get(name);
        if (value == null) {
            return def;
        }
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        throw new RpcError(-32602, name + " must be true or false");
    }

    /** Rejects malformed steps before any code runs, including in dryRun/listSteps. */
    private static void validateSteps(List<?> steps) {
        for (int i = 0; i < steps.size(); i++) {
            Object raw = steps.get(i);
            if (!(raw instanceof Map)) {
                throw new RpcError(-32602, "Invalid params: step " + (i + 1) + " must be an object");
            }
            Map<?, ?> step = (Map<?, ?>) raw;
            if (!(step.get("tool") instanceof String) || ((String) step.get("tool")).isBlank()) {
                throw new RpcError(-32602, "Invalid params: step " + (i + 1) + " has no tool name");
            }
            Object args = step.get("args");
            if (args != null && !(args instanceof Map)) {
                throw new RpcError(-32602, "Invalid params: step " + (i + 1) + " args must be an object");
            }
        }
    }

    /** Why a step may not run (FXPILOT_DANGEROUS, FXPILOT_EXEC, tool profile), or null. */
    private static String blocked(String tool, Map<String, Object> args) {
        String blocked = ToolCatalog.dangerousBlocked(tool, args);
        ToolCatalog.Entry entry = ToolCatalog.entry(tool);
        return blocked == null && entry != null && !ToolCatalog.enabled(entry)
                ? ToolPolicy.disabledReason(tool, entry) : blocked;
    }

    /** The steps that would fail in this session whatever the app does: unknown and disabled tools. */
    private static List<String> notRunnable(List<?> steps, Map<String, Object> variables) {
        List<String> problems = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            Map<String, Object> step = Results.asMap(steps.get(i));
            Map<String, Object> args = step.get("args") == null ? Map.of() : Results.asMap(step.get("args"));
            checkTool("step " + (i + 1), Results.str(step.get("tool")), resolveArgs(args, variables), problems);
        }
        return problems;
    }

    private static void checkTool(String where, String tool, Map<String, Object> args, List<String> problems) {
        if (tool == null || ToolCatalog.entry(tool) == null) {
            problems.add(where + ": unknown tool " + tool);
            return;
        }
        String blocked = "fx_replay".equals(tool) ? "fx_replay cannot run inside a replayed plan" : blocked(tool, args);
        if (blocked != null) {
            problems.add(where + ": " + blocked);
        } else if ("fx_retry".equals(tool)) {
            checkTool(where + " (fx_retry)", Results.str(args.get("tool")), nestedArgs(args), problems);
        } else if ("fx_batch".equals(tool) && args.get("calls") instanceof List) {
            List<?> calls = (List<?>) args.get("calls");
            for (int i = 0; i < calls.size(); i++) {
                if (calls.get(i) instanceof Map) {
                    Map<String, Object> call = Results.asMap(calls.get(i));
                    checkTool(where + " (fx_batch call " + (i + 1) + ")", Results.str(call.get("tool")), nestedArgs(call),
                            problems);
                }
            }
        }
    }

    private static Map<String, Object> nestedArgs(Map<String, Object> call) {
        return call.get("args") instanceof Map ? Results.asMap(call.get("args")) : Map.of();
    }

    /** dryRun/listSteps: the plan was read and its variables resolve; nothing is sent to the app. */
    private static Map<String, Object> checkOnly(Path path, List<?> steps, boolean listSteps, boolean dryRun) {
        Map<String, Object> structured = new LinkedHashMap<>();
        structured.put("status", "PASS");
        structured.put("steps", steps.size());
        structured.put("dryRun", dryRun || listSteps);
        if (listSteps) {
            StringBuilder list = new StringBuilder();
            for (int i = 0; i < steps.size(); i++) {
                Object step = steps.get(i);
                Object tool = step instanceof Map ? ((Map<?, ?>) step).get("tool") : null;
                Object args = step instanceof Map ? ((Map<?, ?>) step).get("args") : null;
                list.append(i + 1).append(' ').append(tool);
                if (args instanceof Map && ((Map<?, ?>) args).get("selector") != null) {
                    list.append(' ').append(((Map<?, ?>) args).get("selector"));
                }
                list.append('\n');
            }
            return Results.text(list.toString(), structured);
        }
        return Results.text("Dry run " + path.getFileName() + ": " + steps.size()
                + " step(s), variables OK, tools OK, status=PASS", structured);
    }

    private static Map<String, Object> planError(String message) {
        Map<String, Object> structured = new LinkedHashMap<>();
        structured.put("status", "FAIL");
        structured.put("passed", 0);
        structured.put("failed", 0);
        structured.put("error", message);
        return Results.toolError(message, structured);
    }

    private static void collectUnknownPlaceholders(Object value, Set<String> variables, Set<String> unknown) {
        if (value instanceof String) {
            java.util.regex.Matcher m = PLACEHOLDER.matcher((String) value);
            while (m.find()) {
                if (!variables.contains(m.group(1))) {
                    unknown.add(m.group(1));
                }
            }
        } else if (value instanceof Map) {
            for (Object nested : ((Map<?, ?>) value).values()) {
                collectUnknownPlaceholders(nested, variables, unknown);
            }
        } else if (value instanceof List) {
            for (Object nested : (List<?>) value) {
                collectUnknownPlaceholders(nested, variables, unknown);
            }
        }
    }

    private static Map<String, Object> resolveArgs(Map<String, Object> args, Map<String, Object> variables) {
        Map<String, Object> resolved = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : args.entrySet()) {
            resolved.put(entry.getKey(), resolveValue(entry.getValue(), variables));
        }
        return resolved;
    }

    private static Object resolveValue(Object value, Map<String, Object> variables) {
        if (value instanceof String) {
            // one pass: a value that itself contains ${other} is data and is typed as it is
            return PLACEHOLDER.matcher((String) value).replaceAll(m -> java.util.regex.Matcher.quoteReplacement(
                    variables.containsKey(m.group(1)) ? String.valueOf(variables.get(m.group(1))) : m.group()));
        }
        if (value instanceof Map) {
            return resolveArgs(Results.asMap(value), variables);
        }
        if (value instanceof List) {
            List<Object> list = new ArrayList<>();
            for (Object item : (List<?>) value) {
                list.add(resolveValue(item, variables));
            }
            return list;
        }
        return value;
    }

    private static void saveFailureScreenshot(Map<String, Object> args, String file, String base) {
        try {
            byte[] png;
            try {
                png = ScreenshotTools.capture(ToolHandlers.withSelector(args, "window"), base);
            } catch (InterruptedException e) {
                throw e;
            } catch (Exception selectorFailed) {
                // The failed step's selector often no longer exists; fall back to a screenshot of the window.
                png = ScreenshotTools.capture(ToolHandlers.pick(args, "window"), base);
            }
            Path path = ToolCatalog.writablePath(file);
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent());
            }
            Files.write(path, png);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // the next sleep ends the cancelled replay
        } catch (Exception ignored) {
            // A failed screenshot must not hide the original replay failure.
        }
    }
}
