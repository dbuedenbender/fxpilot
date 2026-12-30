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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Replaces the secret values of a recording with their {@code ${variable}} wherever else the steps contain them,
 * e.g. in an fx_assert that checks the text typed before.
 *
 * <p>An argument that equals a secret is always replaced. Inside a longer text a secret of six or more characters
 * is replaced anywhere, one of four or five only as a whole word, and a shorter one not at all: "12" says nothing
 * in "Order 4712". Arguments that name an operation, a key, a column or a file are left alone, and so are fx:id and
 * CSS selectors, because a field called "password" is not the password "password".
 */
final class SecretScrubber {

    private static final int ANYWHERE = 6;
    private static final int WHOLE_WORD = 4;

    private static final Set<String> STRUCTURAL = Set.of("tool", "op", "action", "commit", "button", "mode", "modifiers",
            "key", "keys", "name", "property", "column", "order", "nth", "targetNth", "css", "file", "baseline",
            "saveDiff", "snapshot");
    private static final Set<String> SELECTORS = Set.of("selector", "within", "target", "targetWithin");
    private static final Pattern TEXT_SELECTOR = Pattern.compile("((?:text|label|accessible|tooltip)\\*?=)(.*)",
            Pattern.DOTALL);
    /** Arguments whose value may be recorded as a JSON number although it was typed as text. */
    private static final Set<String> TEXT_VALUES = Set.of("text", "value", "propertyValue");

    private final Map<String, String> placeholders = new LinkedHashMap<>();
    private final Pattern inside;

    /** @param variables variable name per secret value */
    SecretScrubber(Map<String, String> variables) {
        List<String> values = new ArrayList<>();
        List<String> alternatives = new ArrayList<>();
        for (Map.Entry<String, String> e : variables.entrySet()) {
            if (e.getKey().isEmpty()) {
                continue;
            }
            placeholders.put(e.getKey(), "${" + e.getValue() + "}");
            values.add(e.getKey());
            // matched first and kept, so that the secret "password" does not change ${password}
            alternatives.add(Pattern.quote("${" + e.getValue() + "}"));
        }
        values.sort(Comparator.comparingInt(String::length).reversed());
        for (String value : values) {
            if (value.length() >= ANYWHERE) {
                alternatives.add(Pattern.quote(value));
            } else if (value.length() >= WHOLE_WORD) {
                alternatives.add("(?<![\\p{L}\\p{N}])" + Pattern.quote(value) + "(?![\\p{L}\\p{N}])");
            }
        }
        inside = Pattern.compile(String.join("|", alternatives));
    }

    Map<String, Object> scrub(Map<String, Object> args) {
        if (placeholders.isEmpty()) {
            return args;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : args.entrySet()) {
            out.put(e.getKey(), scrub(e.getKey(), e.getValue()));
        }
        return out;
    }

    private Object scrub(String name, Object value) {
        if (value instanceof Map) {
            return scrub(Results.asMap(value));
        }
        if (value instanceof List) {
            List<Object> out = new ArrayList<>();
            for (Object item : (List<?>) value) {
                out.add(scrub(name, item));
            }
            return out;
        }
        if (value instanceof Number && TEXT_VALUES.contains(name)) {
            String placeholder = placeholders.get(String.valueOf(value));
            return placeholder == null ? value : placeholder;
        }
        if (!(value instanceof String) || STRUCTURAL.contains(name)) {
            return value;
        }
        if (SELECTORS.contains(name)) {
            Matcher m = TEXT_SELECTOR.matcher((String) value);
            return m.matches() ? m.group(1) + scrubText(m.group(2)) : value;
        }
        return scrubText((String) value);
    }

    private String scrubText(String text) {
        String exact = placeholders.get(text);
        return exact != null ? exact : inside.matcher(text).replaceAll(m ->
                Matcher.quoteReplacement(placeholders.getOrDefault(m.group(), m.group())));
    }
}
