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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** The JUnit XML report of a replay: one testcase per step of the plan. */
final class JUnitReport {

    private final long started = System.nanoTime();
    private final StringBuilder testcases = new StringBuilder();
    private int tests;
    private int failures;
    private int skipped;

    void passed(String name, long nanos) {
        testcase(name, nanos, null);
    }

    void failed(String name, long nanos, String message) {
        failures++;
        testcase(name, nanos, "<failure message=\"" + xml(message) + "\"/>");
    }

    void skipped(String name) {
        skipped++;
        testcase(name, 0, "<skipped/>");
    }

    private void testcase(String name, long nanos, String outcome) {
        tests++;
        testcases.append("      <testcase name=\"").append(xml(name)).append("\" classname=\"fxpilot\" time=\"")
                .append(seconds(nanos)).append(outcome == null ? "\"/>\n" : "\">" + outcome + "</testcase>\n");
    }

    void write(Path file) throws IOException {
        if (file.getParent() != null) {
            Files.createDirectories(file.getParent());
        }
        Files.writeString(file, "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<testsuite name=\"fxpilot\" tests=\"" + tests + "\" failures=\"" + failures
                + "\" errors=\"0\" skipped=\"" + skipped + "\" time=\"" + seconds(System.nanoTime() - started) + "\">\n"
                + testcases + "</testsuite>\n", StandardCharsets.UTF_8);
    }

    private static String seconds(long nanos) {
        return String.format(Locale.ROOT, "%.3f", nanos / 1e9);
    }

    /**
     * Escapes an attribute value. Characters that XML 1.0 does not allow, not even as a reference, become a visible
     * Java escape; line breaks and tabs become references, because a parser turns them into spaces otherwise.
     */
    static String xml(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(value.length() + 16);
        value.codePoints().forEach(c -> {
            switch (c) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                case '\t':
                case '\n':
                case '\r': sb.append("&#").append(c).append(';'); break;
                default:
                    if (c < 0x20 || c >= 0xD800 && c <= 0xDFFF || c == 0xFFFE || c == 0xFFFF) {
                        sb.append(String.format("\\u%04x", c));
                    } else {
                        sb.appendCodePoint(c);
                    }
            }
        });
        return sb.toString();
    }
}
