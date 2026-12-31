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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The JUnit report as a CI server reads it: with an XML parser. */
class JUnitReportTest {

    @TempDir
    Path work;

    private static Element parse(Path report) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(report.toFile()).getDocumentElement();
    }

    private static Element child(Element parent, String name, int index) {
        return (Element) parent.getElementsByTagName(name).item(index);
    }

    private Element report(List<Map<String, Object>> steps, Object... kv) throws Exception {
        Path report = work.resolve("report.xml");
        // escaped, because a lone surrogate cannot be written as UTF-8
        StringBuilder plan = new StringBuilder();
        Json.write(Map.of("steps", steps)).chars().forEach(c ->
                plan.append(c < 0x7F ? String.valueOf((char) c) : String.format("\\u%04x", c)));
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("file", Files.writeString(work.resolve("plan.json"), plan).toString());
        args.put("junitReport", report.toString());
        args.put("delayMs", 0);
        for (int i = 0; i < kv.length; i += 2) {
            args.put((String) kv[i], kv[i + 1]);
        }
        Recorder.replay(args);
        return parse(report);
    }

    private static Map<String, Object> step(String tool) {
        return Map.of("tool", tool, "args", Map.of());
    }

    @Test
    void charactersThatXmlForbidsAreShownInsteadOfBreakingTheReport() throws Exception {
        String expected = "a\u0001b\uD800c\uFFFFd\uD83D\uDE00e\nf\tg\rh<&>\"";
        try (FakeEndpoint app = new FakeEndpoint(r -> FakeEndpoint.ok("{\"text\":\"x\"}"))) {
            Element suite = report(List.of(Map.of("tool", "fx_assert",
                    "args", Map.of("selector", "x", "text", expected))), "port", app.port());
            String message = child(suite, "failure", 0).getAttribute("message");
            assertTrue(message.contains("a\\u0001b\\ud800c\\uffffd\uD83D\uDE00e\nf\tg\rh<&>\""), message);
        }
    }

    @Test
    void aPlanErrorWithAControlCharacterIsWellFormedToo() throws Exception {
        Element suite = report(List.of(Map.of("tool", "fx_click", "args", Map.of("selector", "${a\u0002}"))));
        assertTrue(child(suite, "failure", 0).getAttribute("message").contains("a\\u0002"));
        assertEquals("0", suite.getAttribute("skipped"));
        assertTrue(Double.parseDouble(suite.getAttribute("time")) >= 0);
    }

    @Test
    void stepsAfterTheFailureAreListedAsSkippedAndCounted() throws Exception {
        try (FakeEndpoint app = new FakeEndpoint(r -> FakeEndpoint.ok("{}"))) {
            Element suite = report(List.of(step("fx_health"), step("fx_unknown"), step("fx_health"),
                    step("fx_list_windows")), "port", app.port());
            assertEquals("4", suite.getAttribute("tests"));
            assertEquals("1", suite.getAttribute("failures"));
            assertEquals("2", suite.getAttribute("skipped"));
            assertEquals(4, suite.getElementsByTagName("testcase").getLength());
            assertEquals(2, suite.getElementsByTagName("skipped").getLength());
            assertEquals("step 4 fx_list_windows", child(suite, "testcase", 3).getAttribute("name"));
            assertEquals(1, child(suite, "testcase", 3).getElementsByTagName("skipped").getLength());
        }
    }

    @Test
    void everyTestcaseAndTheSuiteHaveATimeInSeconds() throws Exception {
        java.util.Locale before = java.util.Locale.getDefault();
        java.util.Locale.setDefault(java.util.Locale.GERMANY);
        try (FakeEndpoint app = new FakeEndpoint(r -> {
            try {
                Thread.sleep(60);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return FakeEndpoint.ok("{}");
        })) {
            Element suite = report(List.of(step("fx_health"), step("fx_unknown")), "port", app.port());
            double first = Double.parseDouble(child(suite, "testcase", 0).getAttribute("time"));
            assertTrue(first >= 0.05 && first < 30, "seconds: " + first);
            assertTrue(Double.parseDouble(child(suite, "testcase", 1).getAttribute("time")) >= 0);
            assertTrue(Double.parseDouble(suite.getAttribute("time")) >= first);
        } finally {
            java.util.Locale.setDefault(before);
        }
    }
}
