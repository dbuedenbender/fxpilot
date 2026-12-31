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

/**
 * Parsing and normalisation of selector strings: the bare fx:id shorthand, {@code id=<fx:id>[@<n>]} and
 * {@code name=value} prefixes.
 */
final class SelectorParser {

    private SelectorParser() {
    }

    static String normalize(String selector) {
        if (selector == null || selector.isBlank()) {
            throw new FxPilotException(400, Codes.INVALID_SELECTOR, "selector is required");
        }
        String s = selector.trim();
        if (s.startsWith("text=") || s.startsWith("text*=") || s.startsWith("id=")
                || s.startsWith("accessible=") || s.startsWith("accessible*=")
                || s.startsWith("label=") || s.startsWith("label*=")
                || s.startsWith("tooltip=") || s.startsWith("tooltip*=")
                || s.startsWith("uid=")
                || s.startsWith("ref=") || s.startsWith("path=")) {
            return s;
        }
        return isBareId(s) ? "#" + s : s;
    }

    /** A plain name with a lower-case first letter is an fx:id, any other plain name a type. */
    static boolean isBareId(String s) {
        return s.matches("[A-Za-z_][A-Za-z0-9_\\-]*") && !Character.isUpperCase(s.charAt(0));
    }

    /** Index from the older {@code id=<fx:id>@<n>} selector form, or {@code null}. */
    static String inlineIdIndex(String selector) {
        String sel = normalize(selector);
        return sel.startsWith("id=") ? parseIdSelector(sel.substring(3)).index : null;
    }

    /**
     * Splits the payload of an {@code id=} selector into the literal fx:id and an optional
     * {@code @<n>} match index. A trailing {@code @} is only an index when digits follow it.
     */
    static Selectors.IdSpec parseIdSelector(String spec) {
        String id = spec;
        String index = null;
        int at = spec.lastIndexOf('@');
        if (at > 0 && spec.substring(at + 1).matches("\\d+")) {
            id = spec.substring(0, at);
            index = spec.substring(at + 1);
        }
        return new Selectors.IdSpec(id, index);
    }
}
