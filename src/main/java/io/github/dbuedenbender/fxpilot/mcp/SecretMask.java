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

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Replaces secret values in the output of a replay (messages, JUnit report) with their {@code ${name}}.
 *
 * <p>{@link SecretScrubber} edits plans and leaves short values alone, because a wrong replacement would change what
 * a step does. Here it only makes a message harder to read, so a value of any length is replaced, also JSON, XML or
 * URL encoded, and where the application removed its line breaks or cut it off with "...".
 */
final class SecretMask {

    /** From this length on upper and lower case do not matter; below it, words in the message would suffer. */
    private static final int ANY_CASE = 4;
    /** A shorter beginning before "..." is no hint to the secret. */
    private static final int CUT_OFF = 4;
    private static final String ELLIPSIS = "...";

    /** Name per form of a secret value, longest form first. */
    private final Map<String, String> names = new LinkedHashMap<>();
    private final Pattern pattern;

    /** @param secrets secret value per variable name */
    SecretMask(Map<String, String> secrets) {
        Map<String, String> found = new HashMap<>();
        Set<String> alternatives = new LinkedHashSet<>();
        for (Map.Entry<String, String> secret : secrets.entrySet()) {
            for (String form : forms(secret.getValue())) {
                found.putIfAbsent(form, secret.getKey());
            }
            // matched first and kept, so that the secret "password" does not change ${password}
            alternatives.add(Pattern.quote("${" + secret.getKey() + "}"));
        }
        List<String> forms = new ArrayList<>(found.keySet());
        forms.sort(Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder()));
        for (String form : forms) {
            names.put(form, found.get(form));
            alternatives.add((form.length() >= ANY_CASE ? "(?iu:" : "(?:") + Pattern.quote(form) + ")");
        }
        pattern = names.isEmpty() ? null : Pattern.compile(String.join("|", alternatives));
    }

    private static Set<String> forms(String value) {
        Set<String> forms = new LinkedHashSet<>();
        // a text area keeps \n only, a text field drops all control characters
        for (String text : List.of(value, value.replace("\r\n", "\n"), value.replaceAll("[\\x00-\\x1F\\x7F]", ""))) {
            forms.add(text);
            String json = Json.write(text);
            json = json.substring(1, json.length() - 1);
            forms.add(json);
            StringBuilder ascii = new StringBuilder();
            json.chars().forEach(c -> ascii.append(c < 0x7F ? String.valueOf((char) c) : String.format("\\u%04x", c)));
            forms.add(ascii.toString());
            String xml = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
            forms.add(xml);
            xml = xml.replace("\"", "&quot;");
            forms.add(xml);
            forms.add(xml.replace("'", "&#39;"));
            forms.add(xml.replace("'", "&apos;"));
            forms.add(JUnitReport.xml(text));
            String url = URLEncoder.encode(text, StandardCharsets.UTF_8);
            forms.add(url);
            forms.add(url.replace("+", "%20"));
        }
        forms.remove("");
        return forms;
    }

    String mask(String text) {
        if (text == null || pattern == null) {
            return text;
        }
        return maskCutOff(pattern.matcher(text).replaceAll(m -> Matcher.quoteReplacement(replacement(m.group()))));
    }

    private String replacement(String match) {
        String name = names.get(match);
        if (name == null) {
            for (Map.Entry<String, String> e : names.entrySet()) {
                if (e.getKey().equalsIgnoreCase(match)) {
                    name = e.getValue();
                    break;
                }
            }
        }
        return name == null ? match : "${" + name + "}";
    }

    /** The endpoint shortens long texts of candidate nodes, so the message may hold only the start of a secret. */
    private String maskCutOff(String text) {
        StringBuilder sb = new StringBuilder(text);
        int dots = sb.indexOf(ELLIPSIS);
        while (dots >= 0) {
            int end = dots;
            String name = null;
            int length = 0;
            for (Map.Entry<String, String> e : names.entrySet()) {
                String form = e.getKey();
                for (int n = Math.min(form.length() - 1, end); n >= CUT_OFF && n > length; n--) {
                    if (form.regionMatches(true, 0, sb.substring(end - n, end), 0, n)) {
                        length = n;
                        name = e.getValue();
                    }
                }
            }
            if (name != null) {
                String placeholder = "${" + name + "}";
                sb.replace(end - length, end + ELLIPSIS.length(), placeholder);
                end = end - length + placeholder.length();
            } else {
                end += ELLIPSIS.length();
            }
            dots = sb.indexOf(ELLIPSIS, end);
        }
        return sb.toString();
    }
}
