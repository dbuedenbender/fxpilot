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
import io.github.dbuedenbender.fxpilot.mcp.ToolCatalog.Entry;
import io.github.dbuedenbender.fxpilot.mcp.ToolCatalog.Kind;
import io.github.dbuedenbender.fxpilot.mcp.ToolCatalog.Profile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolCatalogTest {

    @AfterEach
    void restoreDefaults() {
        ToolCatalog.configure(Profile.STANDARD, true);
    }

    private static Set<String> listedNames() {
        Set<String> names = new HashSet<>();
        for (Object o : ToolCatalog.list()) {
            names.add(String.valueOf(((Map<?, ?>) o).get("name")));
        }
        return names;
    }

    @Test
    void everyToolHasADefinitionWithSchemaAndAnnotations() {
        for (Entry e : ToolCatalog.entries()) {
            Map<String, Object> d = e.definition;
            assertEquals(e.name, d.get("name"));
            assertTrue(String.valueOf(d.get("description")).length() > 10, e.name);
            Map<?, ?> schema = (Map<?, ?>) d.get("inputSchema");
            assertEquals("object", schema.get("type"));
            assertTrue(((Map<?, ?>) schema.get("properties")).containsKey("port"), e.name);
            Map<?, ?> annotations = (Map<?, ?>) d.get("annotations");
            assertEquals(e.kind == Kind.READ, annotations.get("readOnlyHint"), e.name);
            assertEquals(false, annotations.get("openWorldHint"));
        }
        assertEquals(60, ToolCatalog.entries().size(), "tool count changed; update README and the profiles");
    }

    @Test
    void everyToolSchemaDeclaresRequiredPropertiesWithTypeAndDescription() {
        for (Entry e : ToolCatalog.entries()) {
            Map<?, ?> schema = (Map<?, ?>) e.definition.get("inputSchema");
            Map<?, ?> properties = (Map<?, ?>) schema.get("properties");
            assertTrue(properties.containsKey("port"), e.name + " is missing the shared port argument");
            for (Map.Entry<?, ?> property : properties.entrySet()) {
                Map<?, ?> spec = (Map<?, ?>) property.getValue();
                assertNotNull(spec.get("type"), e.name + "." + property.getKey() + " has no type");
                assertFalse(String.valueOf(spec.get("description")).isBlank(),
                        e.name + "." + property.getKey() + " has no description");
            }
            Object required = schema.get("required");
            if (required != null) {
                for (Object name : (List<?>) required) {
                    assertTrue(properties.containsKey(name), e.name + " requires unknown property " + name);
                }
            }
        }
    }

    @Test
    void propsRejectsIncompleteArgumentTriples() {
        assertTrue(ToolDefinitions.props("a", "string", "A").containsKey("a"));
        assertEquals(0, ToolDefinitions.props().size());
        assertThrows(IllegalArgumentException.class, () -> ToolDefinitions.props("a", "string"));
    }

    @Test
    void annotationsMatchWhatTheToolsDo() {
        Map<?, ?> view = annotations("fx_get_view");
        assertEquals(true, view.get("readOnlyHint"));
        assertEquals(false, view.get("destructiveHint"));
        Map<?, ?> click = annotations("fx_click");
        assertEquals(false, click.get("readOnlyHint"));
        assertEquals(true, click.get("destructiveHint"));
        assertEquals(false, annotations("fx_record_start").get("destructiveHint"));
    }

    private static Map<?, ?> annotations(String tool) {
        for (Entry e : ToolCatalog.entries()) {
            if (e.name.equals(tool)) {
                return (Map<?, ?>) e.definition.get("annotations");
            }
        }
        throw new AssertionError(tool);
    }

    @Test
    void profilesAreNestedAndCoreStaysSmall() {
        ToolCatalog.configure(Profile.CORE, true);
        Set<String> core = listedNames();
        ToolCatalog.configure(Profile.STANDARD, true);
        Set<String> standard = listedNames();
        ToolCatalog.configure(Profile.ALL, true);
        Set<String> all = listedNames();
        assertTrue(standard.containsAll(core));
        assertTrue(all.containsAll(standard));
        assertTrue(core.size() <= 20, "core has " + core.size() + " tools");
        assertTrue(core.contains("fx_exec"), "fx_exec keeps every operation reachable");
        assertTrue(core.contains("fx_health") && core.contains("fx_get_view") && core.contains("fx_click"));
        assertEquals(60, all.size());
    }

    @Test
    void parsesProfileNames() {
        assertEquals(Profile.CORE, ToolCatalog.parseProfile(null), "unset lists the core tools");
        assertEquals(Profile.CORE, ToolCatalog.parseProfile("  "));
        assertEquals(Profile.CORE, ToolCatalog.parseProfile(" core "));
        assertEquals(Profile.STANDARD, ToolCatalog.parseProfile("Standard"));
        assertEquals(Profile.ALL, ToolCatalog.parseProfile("all"));
        assertEquals(Profile.CORE, ToolCatalog.parseProfile("everything"), "unknown values fall back to the default");
    }

    @Test
    void profileSizesAreStable() {
        // tools/list sizes that README, docs/tools.md and the Glama listing state: unset -> 17, standard -> 44, all -> 60
        ToolCatalog.configureDefault(true);
        assertEquals(17, listedNames().size(), "FXPILOT_TOOLS unset");
        ToolCatalog.configure(ToolCatalog.parseProfile("core"), true);
        assertEquals(17, listedNames().size(), "FXPILOT_TOOLS=core");
        ToolCatalog.configure(ToolCatalog.parseProfile("standard"), true);
        assertEquals(44, listedNames().size(), "FXPILOT_TOOLS=standard");
        ToolCatalog.configure(ToolCatalog.parseProfile("all"), true);
        assertEquals(60, listedNames().size(), "FXPILOT_TOOLS=all");
    }

    /**
     * Every client pays for tools/list in each session. Before the texts were shortened for 1.4 the lists had
     * 25702, 56789 and 66752 characters; standard stays at least 20 % below that. Measured with ", " and ": "
     * as separators, like json.dumps of Python.
     */
    @Test
    void theToolListStaysSmall() {
        assertListedSize(Profile.CORE, 20_700);
        assertListedSize(Profile.STANDARD, 45_430);
        assertListedSize(Profile.ALL, 55_100);
    }

    private static void assertListedSize(Profile profile, int limit) {
        ToolCatalog.configure(profile, true);
        int size = jsonLength(ToolCatalog.list());
        assertTrue(size <= limit, profile + " lists " + size + " characters, more than " + limit);
    }

    private static int jsonLength(Object value) {
        if (value instanceof Map) {
            int size = 2 * Math.max(1, ((Map<?, ?>) value).size());
            for (Map.Entry<?, ?> e : ((Map<?, ?>) value).entrySet()) {
                size += jsonLength(e.getKey()) + 2 + jsonLength(e.getValue());
            }
            return size;
        }
        if (value instanceof List) {
            int size = 2 * Math.max(1, ((List<?>) value).size());
            for (Object item : (List<?>) value) {
                size += jsonLength(item);
            }
            return size;
        }
        return Json.write(value).length();
    }

    @Test
    void onlyActionsOfferTheArgumentsThatReadsIgnore() {
        for (Entry e : ToolCatalog.entries()) {
            Map<?, ?> properties = (Map<?, ?>) ((Map<?, ?>) e.definition.get("inputSchema")).get("properties");
            for (String name : List.of("settleMs", "requireVisible", "requireEnabled")) {
                assertFalse(e.kind != Kind.WRITE && properties.containsKey(name), e.name + " offers " + name);
            }
        }
        assertTrue(((Map<?, ?>) ((Map<?, ?>) ToolCatalog.entry("fx_click").definition.get("inputSchema"))
                .get("properties")).keySet().containsAll(Set.of("settleMs", "requireVisible", "requireEnabled")));
    }

    @Test
    void theDefaultProfileListsCoreToolsAndLeavesTheRestOptIn() {
        ToolCatalog.configureDefault(true);
        Set<String> names = listedNames();
        assertTrue(names.containsAll(Set.of("fx_health", "fx_list_windows", "fx_get_view", "fx_get_node", "fx_find",
                "fx_click", "fx_set_text", "fx_type", "fx_press_key", "fx_select", "fx_set_value", "fx_set_checked",
                "fx_assert", "fx_wait_for", "fx_screenshot", "fx_batch", "fx_exec")),
                "default profile is missing everyday tools: " + names);
        assertFalse(names.contains("fx_record_start"), "record/replay is listed with FXPILOT_TOOLS=standard");
        assertFalse(names.contains("fx_robot_click"), "robot tools stay opt-in with FXPILOT_TOOLS=all");
        assertFalse(names.contains("fx_web"), "the extended tools stay opt-in");
        assertTrue(ToolCatalog.isDefaultProfile());
    }

    @Test
    void theDefaultProfileKeepsStandardToolsCallableForClientsAndReplayPlans() throws Exception {
        ToolCatalog.configureDefault(true);
        for (ToolCatalog.Entry e : ToolCatalog.entries()) {
            assertEquals(e.profile != Profile.ALL, ToolCatalog.enabled(e), e.name + " callable with FXPILOT_TOOLS unset");
        }
        Map<String, Object> hidden = ToolCatalog.callTool("fx_web", Map.of("selector", "x", "action", "html"));
        assertEquals(true, hidden.get("isError"));
        assertTrue(Results.textOf(hidden).contains("FXPILOT_TOOLS is unset"), Results.textOf(hidden));
        ToolCatalog.configure(ToolCatalog.parseProfile("core"), true);
        assertFalse(ToolCatalog.isDefaultProfile());
        assertFalse(ToolCatalog.enabled(ToolCatalog.entry("fx_table")), "an explicit core profile stays strict");
    }

    @Test
    void hiddenToolsAreRejectedWithAHint() throws Exception {
        ToolCatalog.configure(Profile.CORE, true);
        Map<String, Object> r = ToolCatalog.callTool("fx_web", Map.of("selector", "x", "action", "html"));
        assertEquals(true, r.get("isError"));
        assertTrue(Results.textOf(r).contains("FXPILOT_TOOLS=core"), Results.textOf(r));
    }

    @Test
    void dangerousToolsAreHiddenAndDangerousSubActionsBlocked() throws Exception {
        ToolCatalog.configure(Profile.ALL, false);
        Set<String> names = listedNames();
        assertFalse(names.contains("fx_web") || names.contains("fx_property") || names.contains("fx_image"));
        assertTrue(names.contains("fx_window"));
        assertTrue(Results.textOf(ToolCatalog.callTool("fx_web", Map.of("action", "execute"))).contains("FXPILOT_DANGEROUS"));
        assertNotNull(ToolCatalog.blockedByPolicy("fx_exec", Map.of("op", "webExecute")));
        assertNotNull(ToolCatalog.blockedByPolicy("fx_exec", Map.of("op", "webQuery")));
        assertNotNull(ToolCatalog.blockedByPolicy("fx_exec", Map.of("op", "webHtml")));
        assertNotNull(ToolCatalog.blockedByPolicy("fx_exec", Map.of("op", "webClick")));
        assertNotNull(ToolCatalog.blockedByPolicy("fx_exec", Map.of("op", "propertySet")));
        assertNotNull(ToolCatalog.blockedByPolicy("fx_window", Map.of("action", "close")));
        assertNotNull(ToolCatalog.blockedByPolicy("fx_exec", Map.of("op", "window", "args", Map.of("action", "close"))));
        assertNotNull(ToolCatalog.blockedByPolicy("fx_tab", Map.of("action", "close")));
        assertNotNull(ToolCatalog.blockedByPolicy("fx_exec", Map.of("op", "tab", "args", Map.of("action", "close"))));
        assertNotNull(ToolCatalog.blockedByPolicy("fx_clipboard", Map.of("action", "get")));
        assertNotNull(ToolCatalog.blockedByPolicy("fx_exec", Map.of("op", "clipboardGet")));
        assertNull(ToolCatalog.blockedByPolicy("fx_clipboard", Map.of("action", "set")));
        assertNull(ToolCatalog.blockedByPolicy("fx_tab", Map.of("action", "select")));
        assertNull(ToolCatalog.blockedByPolicy("fx_window", Map.of("action", "resize")));
        assertNull(ToolCatalog.blockedByPolicy("fx_exec", Map.of("op", "tableCell")));
        assertNotNull(ToolCatalog.dangerousBlocked("fx_web", Map.of("action", "html")), "replay must not bypass it");
        assertNull(ToolCatalog.dangerousBlocked("fx_click", Map.of()));
        ToolCatalog.configure(Profile.ALL, true);
        assertNull(ToolCatalog.blockedByPolicy("fx_exec", Map.of("op", "webExecute")));
        assertNull(ToolCatalog.dangerousBlocked("fx_web", Map.of("action", "execute")));
    }

    @Test
    void recordingCoversMutatingToolsOnly() {
        assertTrue(ToolCatalog.isRecorded("fx_click"));
        assertTrue(ToolCatalog.isRecorded("fx_set_expanded"), "expanding changes what later steps see");
        assertTrue(ToolCatalog.isRecorded("fx_wait_for"));
        assertFalse(ToolCatalog.isRecorded("fx_get_view"));
        assertFalse(ToolCatalog.isRecorded("fx_assert"), "fx_assert records itself only when it passes");
        assertFalse(ToolCatalog.isRecorded("fx_batch"), "batch steps are recorded one by one");
        for (Entry e : ToolCatalog.entries()) {
            if (e.kind == Kind.READ && e.recorded) {
                assertEquals("fx_wait_for", e.name);
            }
        }
    }

    // ---- the MCP server is a client of the endpoint; both sides must agree on these sets

    @Test
    void readOperationsMatchTheEndpoint() throws Exception {
        assertEquals(endpointOperations("READ"), ToolHandlers.EXEC_READ_OPS);
    }

    @Test
    void dangerousOperationsMatchTheEndpoint() throws Exception {
        assertEquals(endpointOperations("DANGEROUS"), ToolCatalog.DANGEROUS_OPS);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Set<String> endpointOperations(String kind) throws Exception {
        Class<?> ops = Class.forName("io.github.dbuedenbender.fxpilot.Operations");
        Class kindType = Class.forName("io.github.dbuedenbender.fxpilot.Operations$Kind");
        Method names = ops.getDeclaredMethod("names", kindType);
        names.setAccessible(true);
        return (Set<String>) names.invoke(null, Enum.valueOf(kindType, kind));
    }

    @Test
    void exampleConfigurationsOnlyNameExistingTools() {
        Set<String> all = new HashSet<>();
        for (Entry e : ToolCatalog.entries()) {
            all.add(e.name);
        }
        for (String t : List.of("fx_health", "fx_get_view", "fx_click", "fx_record_start", "fx_replay")) {
            assertTrue(all.contains(t), t);
        }
    }
}
