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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The node an action works on. Every operation that changes something resolves its selectors here, so an ambiguous
 * selector is rejected in strict mode ({@code fxpilot.strictSelectors}) and reported with a warning otherwise.
 * Reads use {@link Selectors#find}. Runs on the FX thread.
 */
final class ActionTarget {

    final Node node;
    private final int matches;
    private final boolean ambiguous;
    /** Name of the selector parameter: {@code selector}, or {@code target} for a second node. */
    private final String parameter;

    private ActionTarget(Node node, int matches, boolean ambiguous, String parameter) {
        this.node = node;
        this.matches = matches;
        this.ambiguous = ambiguous;
        this.parameter = parameter;
    }

    /** The node of {@code selector}, {@code within} and {@code nth}, with the checks the request asks for. */
    static ActionTarget of(Map<String, String> p) {
        return resolve("selector", Params.req(p, "selector"), p.get("within"), p.get("nth"),
                Params.bool(p, "requireVisible"), Params.bool(p, "requireEnabled"));
    }

    /** The second node of an action: {@code target}, {@code targetWithin} and {@code targetNth}. */
    static ActionTarget second(Map<String, String> p) {
        return resolve("target", Params.req(p, "target"), p.get("targetWithin"), p.get("targetNth"), false, false);
    }

    static ActionTarget of(String selector, String within, String nth, boolean requireVisible, boolean requireEnabled) {
        return resolve("selector", selector, within, nth, requireVisible, requireEnabled);
    }

    private static ActionTarget resolve(String parameter, String selector, String within, String nth,
            boolean requireVisible, boolean requireEnabled) {
        List<Node> all = Selectors.findAll(selector, within);
        String index = nth != null && !nth.isBlank() ? nth : Selectors.inlineIdIndex(selector);
        Node node = Selectors.pickMatch(selector, all, index);
        if (requireVisible && !Selectors.isBranchVisible(node)) {
            throw new FxPilotException(409, Codes.NODE_HIDDEN, "Node '" + selector + "' is hidden");
        }
        if (requireEnabled && node.isDisabled()) {
            throw new FxPilotException(409, Codes.NODE_DISABLED, "Node '" + selector + "' is disabled");
        }
        boolean ambiguous = all.size() > 1 && index == null;
        if (ambiguous && FxThread.strictSelectors()) {
            String nthName = nthName(parameter);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("selector", selector);
            if (within != null) {
                details.put("within", within);
            }
            details.put("matches", all.size());
            details.put("candidates", Selectors.candidates(all, 5));
            details.put("hint", "Use a more specific selector, " + nthName + "=<index>, uid=<uid of a candidate>, "
                    + "or call fx_find to list them.");
            throw new FxPilotException(409, Codes.NODE_AMBIGUOUS, "Selector '" + selector + "' matches "
                    + all.size() + " nodes: " + Selectors.describe(all, 5)
                    + ". Use a more specific selector, " + nthName + "=<index>, or call fx_find to list them.", details);
        }
        return new ActionTarget(node, all.size(), ambiguous, parameter);
    }

    private static String nthName(String parameter) {
        return "target".equals(parameter) ? "targetNth" : "nth";
    }

    /** Adds the number of matches ({@code matches} or {@code targetMatches}) and a warning when the first of several was used. */
    void report(Map<String, Object> result) {
        if (!ambiguous) {
            return;
        }
        boolean second = "target".equals(parameter);
        result.put(second ? "targetMatches" : "matches", matches);
        warn(result, (second ? "Selector 'target'" : "Selector") + " matched " + matches + " nodes, used the first one. "
                + "Add #id, a CSS class, text= or " + nthName(parameter) + "=<index> to be specific, or call fx_find.");
    }

    /** Appends to the {@code warning} of an answer. */
    static void warn(Map<String, Object> result, String warning) {
        result.merge("warning", warning, (first, more) -> first + " " + more);
    }
}
