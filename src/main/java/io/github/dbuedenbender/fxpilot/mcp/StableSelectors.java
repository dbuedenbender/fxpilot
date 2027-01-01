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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Replaces {@code uid=} selectors in recorded steps. A uid is only valid in the JVM that issued it, so a plan
 * with one fails in the next run of the application. The same goes for a {@code label=} selector whose field was only
 * inferred from the layout: the next version of the form may put another field next to the label.
 */
final class StableSelectors {

    /** Selector arguments, and the arguments that only narrow the search of that selector. */
    private static final Map<String, List<String>> SELECTOR_ARGS = Map.of(
            "selector", List.of("within", "nth"),
            "target", List.of("targetWithin", "targetNth"),
            "within", List.of(),
            "targetWithin", List.of());

    private StableSelectors() {
    }

    static boolean isUid(Object selector) {
        return selector instanceof String && ((String) selector).trim().startsWith("uid=");
    }

    /** The uid selectors of a call; fx_exec keeps its selectors in a nested {@code args} object. */
    static List<String> uids(Map<String, Object> args) {
        List<String> found = new ArrayList<>();
        for (String name : SELECTOR_ARGS.keySet()) {
            if (isUid(args.get(name))) {
                found.add((String) args.get(name));
            }
        }
        if (args.get("args") instanceof Map) {
            found.addAll(uids(Results.asMap(args.get("args"))));
        }
        return found;
    }

    static boolean isLabel(Object selector) {
        return selector instanceof String
                && (((String) selector).trim().startsWith("label=") || ((String) selector).trim().startsWith("label*="));
    }

    /** The label= selectors of a call, each as the parameters of a /node request. */
    static List<Map<String, Object>> labels(Map<String, Object> args) {
        List<Map<String, Object>> found = new ArrayList<>();
        for (String name : SELECTOR_ARGS.keySet()) {
            if (isLabel(args.get(name))) {
                found.add(lookup(args, name));
            }
        }
        if (args.get("args") instanceof Map) {
            found.addAll(labels(Results.asMap(args.get("args"))));
        }
        return found;
    }

    private static Map<String, Object> lookup(Map<String, Object> args, String name) {
        Map<String, Object> lookup = new LinkedHashMap<>();
        lookup.put("selector", args.get(name));
        for (String narrowing : SELECTOR_ARGS.get(name)) {
            if (args.get(narrowing) != null) {
                lookup.put(narrowing.toLowerCase(Locale.ROOT).endsWith("nth") ? "nth" : "within",
                        String.valueOf(args.get(narrowing)));
            }
        }
        return lookup;
    }

    /** The key under which the replacement of a label= selector is kept: it depends on within and nth. */
    static String key(Map<String, Object> lookup) {
        return Json.write(lookup);
    }

    /**
     * What a recording should store for a label= selector: the selector itself when a label is linked with
     * setLabelFor(), another selector when the field was inferred, "" when there is none, and null when the node
     * does not exist (yet).
     */
    static String resolveLabel(Map<String, Object> lookup, String base) throws InterruptedException {
        Map<String, Object> node;
        try {
            node = Results.asMap(Json.parse(EndpointClient.get("/node", lookup, base)));
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            return null;
        }
        if (!Boolean.TRUE.equals(node.get("labelInferred"))) {
            return Results.str(lookup.get("selector"));
        }
        String stable = resolve("uid=" + node.get("uid"), base);
        return stable == null ? "" : stable;
    }

    /**
     * A copy of the arguments with the known replacements. A uid names exactly one node and its replacement is
     * unique (or indexed) in the whole application, so within and nth of the same selector are dropped.
     */
    static Map<String, Object> replace(Map<String, Object> args, Map<String, String> stable) {
        Map<String, Object> out = new LinkedHashMap<>(args);
        List<String> superfluous = new ArrayList<>();
        for (Map.Entry<String, List<String>> e : SELECTOR_ARGS.entrySet()) {
            Object value = args.get(e.getKey());
            String replacement = isUid(value) ? stable.get(value)
                    : isLabel(value) ? stable.get(key(lookup(args, e.getKey()))) : null;
            if (replacement != null && !replacement.isEmpty() && !replacement.equals(value)) {
                out.put(e.getKey(), replacement);
                superfluous.addAll(e.getValue());
            }
        }
        superfluous.forEach(out::remove);
        if (args.get("args") instanceof Map) {
            out.put("args", replace(Results.asMap(args.get("args")), stable));
        }
        return out;
    }

    /**
     * Asks the endpoint for a selector that finds the same node: fx:id, accessible text, label text, tooltip, and
     * last the positional ref. Null when the node is gone or none of them leads back to it.
     */
    static String resolve(String uidSelector, String base) throws InterruptedException {
        try {
            Map<String, Object> node = Results.asMap(Json.parse(
                    EndpointClient.get("/node", Map.of("selector", uidSelector), base)));
            String uid = Results.str(node.get("uid"));
            if (uid == null) {
                return null;
            }
            String id = Results.str(node.get("id"));
            if (id != null && !id.isBlank()) {
                List<String> found = matchingUids("id=" + id, base);
                if (found.size() == 1 && uid.equals(found.get(0))) {
                    return "id=" + id;
                }
                if (found.contains(uid) && uid.equals(uidOf("id=" + id + "@" + found.indexOf(uid), base))) {
                    return "id=" + id + "@" + found.indexOf(uid);
                }
            }
            Map<String, Object> candidates = new LinkedHashMap<>();
            candidates.put("accessible=", node.get("accessibleText"));
            // the text of an input is what somebody typed, not a name of the field
            candidates.put("text=", node.containsKey("editable") ? null : node.get("text"));
            candidates.put("tooltip=", node.get("tooltip"));
            for (Map.Entry<String, Object> c : candidates.entrySet()) {
                if (c.getValue() != null && !String.valueOf(c.getValue()).isBlank()
                        && List.of(uid).equals(matchingUids(c.getKey() + c.getValue(), base))) {
                    return c.getKey() + c.getValue();
                }
            }
            String ref = "ref=" + node.get("ref");
            return uid.equals(uidOf(ref, base)) ? ref : null;
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            return null; // the recording warns about the uid it had to keep
        }
    }

    private static List<String> matchingUids(String selector, String base) throws Exception {
        Object matches = Results.asMap(Json.parse(EndpointClient.get("/matches",
                Map.of("selector", selector, "limit", 200), base))).get("matches");
        List<String> uids = new ArrayList<>();
        if (matches instanceof List) {
            for (Object match : (List<?>) matches) {
                uids.add(Results.str(Results.asMap(match).get("uid")));
            }
        }
        return uids;
    }

    /** The uid of the node an action would use for this selector; null when there is none. */
    private static String uidOf(String selector, String base) throws Exception {
        try {
            return Results.str(Results.asMap(Json.parse(
                    EndpointClient.get("/node", Map.of("selector", selector), base))).get("uid"));
        } catch (HttpFailure e) {
            return null;
        }
    }
}
