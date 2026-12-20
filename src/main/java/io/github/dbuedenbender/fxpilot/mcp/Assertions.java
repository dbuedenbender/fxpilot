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

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Assertion and wait checks shared by {@code fx_assert} and {@code fx_wait_for}.
 */
final class Assertions {

    private Assertions() {
    }
    static Map<String, Object> assertNode(Map<String, Object> a) throws Exception {
        return assertNode(a, true);
    }

    /**
     * Replay calls the handlers directly, so its actions are not recorded; its asserts must not be either,
     * or a recording made around fx_replay would hold asserts without the steps they check.
     */
    static Map<String, Object> assertNode(Map<String, Object> a, boolean record) throws Exception {
        Object selector = a.get("selector");
        if (selector == null || String.valueOf(selector).isBlank()) {
            throw new RpcError(-32602, "selector is required");
        }
        Evaluation e;
        try {
            e = evaluate(a);
        } catch (java.io.IOException ex) {
            return Results.toolError("Cannot reach the app at " + EndpointClient.baseUrl(a.get("port")) + ": " + ex);
        }
        if (!e.problems.isEmpty()) {
            return Results.toolError("FAIL " + selector + ": " + String.join("; ", e.problems));
        }
        StringBuilder pass = new StringBuilder("PASS ").append(selector);
        if (e.count != null) {
            pass.append(" count=").append(e.count);
        }
        String expectedText = Results.str(a.get("text"));
        String expectedValue = Results.str(a.get("value"));
        if (expectedText != null) {
            pass.append(" text=\"").append(expectedText).append('"');
        }
        if (expectedValue != null) {
            pass.append(" value=\"").append(expectedValue).append('"');
        }
        Map<String, Object> result = Results.text(pass.toString());
        if (record) {
            Recorder.recordAssert(a);
        }
        return result;
    }

    static final class Evaluation {
        final List<String> problems;
        final Integer count;

        Evaluation(List<String> problems, Integer count) {
            this.problems = problems;
            this.count = count;
        }
    }

    /** Runs the selector/count/state checks shared by fx_assert and fx_wait_for. */
    static Evaluation evaluate(Map<String, Object> a) throws Exception {
        Object selector = a.get("selector");
        if (selector == null || String.valueOf(selector).isBlank()) {
            throw new RpcError(-32602, "selector is required");
        }
        String base = EndpointClient.baseUrl(a.get("port"));
        String expectedText = Results.str(a.get("text"));
        String expectedValue = Results.str(a.get("value"));
        boolean hasState = expectedText != null || expectedValue != null
                || a.get("visible") != null || a.get("enabled") != null || a.get("checked") != null
                || a.get("selected") != null || a.get("selectedIndex") != null || a.get("selectedIndices") != null
                || a.get("rowCount") != null || a.get("focused") != null || a.get("progress") != null
                || a.get("tooltip") != null || a.get("accessibleText") != null || a.get("property") != null;
        boolean expectExists = a.get("exists") == null || boolArg(a, "exists");
        List<String> problems = new ArrayList<>();
        Integer actualCount = null;

        Object countArg = a.get("count");
        if (countArg != null) {
            int want = intArg(a, "count");
            HttpResponse<String> c = EndpointClient.http().send(EndpointClient.request("/matches", ToolHandlers.withSelector(a), false, base),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (c.statusCode() != 200) {
                problems.add("HTTP " + c.statusCode() + ": " + c.body());
            } else {
                Object count = Results.asMap(Json.parse(c.body())).get("count");
                actualCount = count instanceof Number ? ((Number) count).intValue() : null;
                if (actualCount == null || actualCount != want) {
                    problems.add("count expected " + want + " but was " + actualCount);
                }
            }
        }

        boolean needNode = hasState || a.get("exists") != null || countArg == null;
        if (countArg != null && Integer.valueOf(0).equals(actualCount) && hasState) {
            problems.add("count is 0, so there is no node to check");
            needNode = false;
        }
        if (needNode) {
            HttpResponse<String> r = EndpointClient.http().send(EndpointClient.request("/node", ToolHandlers.withSelector(a), false, base),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (r.statusCode() == 404) {
                if (expectExists) {
                    problems.add("node does not exist");
                }
            } else if (r.statusCode() != 200) {
                problems.add("HTTP " + r.statusCode() + ": " + r.body());
            } else if (a.get("exists") != null && !expectExists) {
                problems.add("node exists but should not");
            } else if (hasState) {
                checkState(a, Results.asMap(Json.parse(r.body())), expectedText, expectedValue, problems);
            }
        }
        if (a.get("property") != null) {
            Map<String, Object> args = new LinkedHashMap<>(a);
            args.put("op", "propertyGet");
            args.put("name", String.valueOf(a.get("property")));
            HttpResponse<String> pr = EndpointClient.http().send(EndpointClient.request("/exec", args, false, base),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (pr.statusCode() != 200) {
                problems.add("property HTTP " + pr.statusCode() + ": " + pr.body());
            } else {
                Object actual = Results.asMap(Json.parse(pr.body())).get("value");
                String expected = Results.str(a.get("propertyValue"));
                if (expected != null && !sameValue(actual, expected)) {
                    problems.add("property " + a.get("property") + " expected \"" + expected
                            + "\" but was \"" + actual + "\"");
                }
            }
        }
        return new Evaluation(problems, actualCount);
    }

    private static void checkState(Map<String, Object> a, Map<String, Object> node,
            String expectedText, String expectedValue, List<String> problems) {
        if (expectedText != null) {
            String actual = node.get("text") == null ? "" : String.valueOf(node.get("text"));
            if (!actual.equals(expectedText)) {
                problems.add("text expected \"" + expectedText + "\" but was \"" + actual + "\"");
            }
        }
        if (expectedValue != null && !sameValue(node.get("value"), expectedValue)) {
            problems.add("value expected \"" + expectedValue + "\" but was \"" + node.get("value") + "\"");
        }
        if (a.get("visible") != null) {
            boolean want = boolArg(a, "visible");
            boolean actual = Boolean.TRUE.equals(node.get("visible"));
            if (want != actual) {
                problems.add("visible expected " + want + " but was " + actual);
            }
        }
        if (a.get("enabled") != null) {
            boolean want = boolArg(a, "enabled");
            boolean actual = !Boolean.TRUE.equals(node.get("disabled"));
            if (want != actual) {
                problems.add("enabled expected " + want + " but was " + actual);
            }
        }
        if (a.get("checked") != null) {
            boolean want = boolArg(a, "checked");
            boolean actual = Boolean.TRUE.equals(node.get("selected"));
            if (want != actual) {
                problems.add("checked expected " + want + " but was " + actual);
            }
        }
        if (a.get("selected") != null) {
            boolean want = boolArg(a, "selected");
            boolean actual = Boolean.TRUE.equals(node.get("selected"));
            if (want != actual) {
                problems.add("selected expected " + want + " but was " + actual);
            }
        }
        if (a.get("selectedIndex") != null) {
            int want = intArg(a, "selectedIndex");
            int actual = node.get("selectedIndex") instanceof Number
                    ? ((Number) node.get("selectedIndex")).intValue() : -1;
            if (want != actual) {
                problems.add("selectedIndex expected " + want + " but was " + actual);
            }
        }
        if (a.get("selectedIndices") != null) {
            String want = normalizeIndices(String.valueOf(a.get("selectedIndices")));
            String actual = normalizeIndices(String.valueOf(node.get("selectedIndices")));
            if (!want.equals(actual)) {
                problems.add("selectedIndices expected " + want + " but was " + actual);
            }
        }
        if (a.get("rowCount") != null) {
            int want = intArg(a, "rowCount");
            int actual = node.get("rowCount") instanceof Number ? ((Number) node.get("rowCount")).intValue() : -1;
            if (want != actual) {
                problems.add("rowCount expected " + want + " but was " + actual);
            }
        }
        if (a.get("focused") != null) {
            boolean want = boolArg(a, "focused");
            boolean actual = Boolean.TRUE.equals(node.get("focused"));
            if (want != actual) {
                problems.add("focused expected " + want + " but was " + actual);
            }
        }
        if (a.get("progress") != null) {
            double want = doubleArg(a, "progress");
            double actual = node.get("progress") instanceof Number
                    ? ((Number) node.get("progress")).doubleValue() : Double.NaN;
            if (!(Math.abs(want - actual) <= 1e-6)) {
                problems.add("progress expected " + want + " but was " + actual);
            }
        }
        if (a.get("tooltip") != null) {
            String want = String.valueOf(a.get("tooltip"));
            String actual = node.get("tooltip") == null ? "" : String.valueOf(node.get("tooltip"));
            if (!want.equals(actual)) {
                problems.add("tooltip expected \"" + want + "\" but was \"" + actual + "\"");
            }
        }
        if (a.get("accessibleText") != null) {
            String want = String.valueOf(a.get("accessibleText"));
            String actual = node.get("accessibleText") == null ? "" : String.valueOf(node.get("accessibleText"));
            if (!want.equals(actual)) {
                problems.add("accessibleText expected \"" + want + "\" but was \"" + actual + "\"");
            }
        }
    }

    private static boolean boolArg(Map<String, Object> a, String name) {
        Object value = a.get(name);
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        throw new RpcError(-32602, name + " must be true or false");
    }

    private static int intArg(Map<String, Object> a, String name) {
        try {
            return Integer.parseInt(String.valueOf(a.get(name)).trim());
        } catch (NumberFormatException e) {
            throw new RpcError(-32602, name + " must be an integer");
        }
    }

    private static double doubleArg(Map<String, Object> a, String name) {
        try {
            double v = Double.parseDouble(String.valueOf(a.get(name)).trim());
            if (!Double.isFinite(v)) {
                throw new NumberFormatException("not finite");
            }
            return v;
        } catch (NumberFormatException e) {
            throw new RpcError(-32602, name + " must be a finite number");
        }
    }

    private static String normalizeIndices(String raw) {
        if (raw == null) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        for (String part : raw.replace("[", "").replace("]", "").split("[,;\\s]+")) {
            if (!part.isBlank()) {
                parts.add(part.trim());
            }
        }
        return String.join(",", parts);
    }

    private static boolean sameValue(Object actual, String expected) {
        if (actual instanceof Number) {
            try {
                return Math.abs(((Number) actual).doubleValue() - Double.parseDouble(expected)) < 1e-9;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return actual != null && String.valueOf(actual).equals(expected);
    }
}
