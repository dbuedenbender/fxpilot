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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import io.github.dbuedenbender.fxpilot.internal.Json;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every check of fx_assert and fx_wait_for: one value that matches and one that does not. */
class AssertionFieldsTest {

    private static final String NODE = "{\"uid\":\"n1\",\"text\":\"Saved\",\"value\":\"AT\",\"visible\":true,"
            + "\"visibleInScene\":true,\"disabled\":false,\"selected\":true,\"selectedIndex\":2,"
            + "\"selectedIndices\":[0,2],\"rowCount\":5,\"focused\":true,\"progress\":0.5,"
            + "\"tooltip\":\"Saves\",\"accessibleText\":\"Save form\"}";

    private static FakeEndpoint endpoint(String node) throws Exception {
        return new FakeEndpoint(request -> request.startsWith("GET /matches") ? FakeEndpoint.ok("{\"count\":3}")
                : request.startsWith("GET /exec") ? FakeEndpoint.ok("{\"value\":\"SN-1\"}") : FakeEndpoint.ok(node));
    }

    private static Map<String, Object> run(String tool, FakeEndpoint app, Map<String, Object> checks) throws Exception {
        Map<String, Object> args = new LinkedHashMap<>(checks);
        args.put("selector", "x");
        args.put("port", app.port());
        if ("fx_wait_for".equals(tool)) {
            args.put("timeoutMs", 0);
        }
        return ToolCatalog.callTool(tool, args);
    }

    @Test
    void argumentsForActionsStayLegalInAPlan() throws Exception {
        try (FakeEndpoint app = endpoint(NODE)) {
            for (String tool : new String[]{"fx_assert", "fx_wait_for"}) {
                assertPasses(true, tool, app, Map.of("text", "Saved", "settleMs", 5, "requireVisible", true,
                        "requireEnabled", true));
            }
        }
    }

    private static void assertPasses(boolean expected, String tool, FakeEndpoint app, Map<String, Object> checks)
            throws Exception {
        Map<String, Object> r = run(tool, app, checks);
        assertEquals(expected, !Boolean.TRUE.equals(r.get("isError")), tool + " " + checks + ": " + Results.textOf(r));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "exists | true | false",
            "visible | true | false",
            "enabled | true | false",
            "selected | true | false",
            "checked | true | false",
            "selectedIndex | 2 | 1",
            "selectedIndices | \"0, 2\" | \"0\"",
            "rowCount | 5 | 4",
            "focused | true | false",
            "progress | 0.5 | 0.6",
            "tooltip | \"Saves\" | \"Save\"",
            "accessibleText | \"Save form\" | \"Save\"",
            "count | 3 | 2",
            "text | \"Saved\" | \"saved\"",
            "value | \"AT\" | \"DE\""})
    void eachFieldMatchesAndMismatches(String field, String match, String mismatch) throws Exception {
        try (FakeEndpoint app = endpoint(NODE)) {
            for (String tool : new String[]{"fx_assert", "fx_wait_for"}) {
                assertPasses(true, tool, app, Map.of(field, Json.parse(match)));
                assertPasses(false, tool, app, Map.of(field, Json.parse(mismatch)));
            }
        }
    }

    @Test
    void propertyIsComparedWithPropertyValueAndNotAcceptedAlone() throws Exception {
        try (FakeEndpoint app = endpoint(NODE)) {
            for (String tool : new String[]{"fx_assert", "fx_wait_for"}) {
                assertPasses(true, tool, app, Map.of("property", "serial", "propertyValue", "SN-1"));
                assertPasses(false, tool, app, Map.of("property", "serial", "propertyValue", "SN-2"));
                assertPasses(false, tool, app, Map.of("propertyValue", "SN-1"));
            }
        }
    }

    @Test
    void unknownArgumentsFailAndIgnoredMetadataStaysLegal() throws Exception {
        try (FakeEndpoint app = endpoint(NODE)) {
            for (String tool : new String[]{"fx_assert", "fx_wait_for"}) {
                Map<String, Object> typo = run(tool, app, Map.of("txt", "anything"));
                assertEquals(true, typo.get("isError"));
                assertTrue(Results.textOf(typo).contains("txt"), Results.textOf(typo));
                assertPasses(true, tool, app, Map.of("comment", "step 3", "settleMs", 10, "requireVisible", true,
                        "within", "#form", "nth", "0"));
            }
            assertPasses(true, "fx_assert", app, Map.of("timeoutMs", 100));
        }
    }

    @Test
    void onlyNodeCodesProveThatANodeIsGone() throws Exception {
        for (String tool : new String[]{"fx_assert", "fx_wait_for"}) {
            for (String code : new String[]{"NODE_NOT_FOUND", "STALE_UID"}) {
                try (FakeEndpoint app = new FakeEndpoint(r -> FakeEndpoint.error(404, code))) {
                    assertPasses(true, tool, app, Map.of("exists", false));
                    assertPasses(false, tool, app, Map.of("exists", true));
                }
            }
            for (String code : new String[]{"WINDOW_NOT_FOUND", "UNKNOWN_ENDPOINT"}) {
                try (FakeEndpoint app = new FakeEndpoint(r -> FakeEndpoint.error(404, code))) {
                    assertPasses(false, tool, app, Map.of("exists", false));
                }
            }
        }
    }

    @Test
    void aNodeInAHiddenParentIsNotVisible() throws Exception {
        try (FakeEndpoint app = endpoint(NODE.replace("\"visibleInScene\":true", "\"visibleInScene\":false"))) {
            assertPasses(false, "fx_assert", app, Map.of("visible", true));
            assertPasses(true, "fx_assert", app, Map.of("visible", false));
            assertPasses(true, "fx_assert", app, Map.of("enabled", true));
            assertPasses(false, "fx_wait_for", app, Map.of("enabled", true));
        }
    }
}
