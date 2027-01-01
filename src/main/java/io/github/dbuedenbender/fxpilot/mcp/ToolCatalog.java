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

import java.io.IOException;
import java.net.ConnectException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The MCP tools as one registry: each entry holds the definition shown by {@code tools/list}, the profile
 * it belongs to, what it does to the app (which drives the MCP annotations and {@code FXPILOT_DANGEROUS}),
 * whether it is recorded, and its handler.
 */
final class ToolCatalog {

    /**
     * Which tools {@code tools/list} offers ({@code FXPILOT_TOOLS=core|standard|all}, default core; with the
     * default, standard tools stay callable by name and in replay plans). Every endpoint operation stays reachable
     * through {@code fx_exec}, which is part of every profile.
     */
    enum Profile { CORE, STANDARD, ALL }

    /** What a tool does to the app. */
    enum Kind {
        /** Only reads the UI. */
        READ,
        /** Writes only FxPilot's own state or files (plans, baselines). */
        LOCAL,
        /** Drives the UI; the app may have real side effects. */
        WRITE,
        /** JavaScript, reflective setters or file writes; hidden with {@code FXPILOT_DANGEROUS=false}. */
        DANGEROUS
    }

    interface Handler {
        Map<String, Object> call(Map<String, Object> args, String base) throws Exception;
    }

    static final class Entry {
        final String name;
        final Profile profile;
        final Kind kind;
        final boolean recorded;
        final Handler handler;
        final Map<String, Object> definition;

        Entry(String name, Profile profile, Kind kind, boolean recorded, Handler handler, Map<String, Object> definition) {
            this.name = name;
            this.profile = profile;
            this.kind = kind;
            this.recorded = recorded;
            this.handler = handler;
            this.definition = definition;
        }
    }

    /** Endpoint operations that {@code FXPILOT_DANGEROUS=false} rejects, like {@code fxpilot.dangerous} on the endpoint. */
    static final Set<String> DANGEROUS_OPS = ToolPolicy.DANGEROUS_OPS;

    private static final Map<String, Entry> ENTRIES = new LinkedHashMap<>();

    static {
        for (Entry e : ToolDefinitions.define()) {
            if (ENTRIES.put(e.name, e) != null) {
                throw new IllegalStateException("duplicate tool " + e.name);
            }
        }
    }

    private ToolCatalog() {
    }

    static Profile parseProfile(String raw) {
        return ToolPolicy.parseProfile(raw);
    }

    /** For tests; the server reads FXPILOT_TOOLS and FXPILOT_DANGEROUS at startup. */
    static void configure(Profile newProfile, boolean allowDangerous) {
        ToolPolicy.configure(newProfile, allowDangerous);
    }

    /** For tests: the state of an unset FXPILOT_TOOLS (core listed, standard callable). */
    static void configureDefault(boolean allowDangerous) {
        ToolPolicy.configureDefault(allowDangerous);
    }

    /** For tests; the server reads FXPILOT_EXEC at startup. */
    static void configureExec(boolean allowExec) {
        ToolPolicy.configureExec(allowExec);
    }

    static boolean execAllowed() {
        return ToolPolicy.execAllowed();
    }

    static Profile profile() {
        return ToolPolicy.profile();
    }

    /** True when FXPILOT_TOOLS is unset: core is listed, standard tools stay callable. */
    static boolean isDefaultProfile() {
        return ToolPolicy.isDefaultProfile();
    }

    static boolean enabled(Entry e) {
        return ToolPolicy.enabled(e);
    }

    /** Definitions for {@code tools/list}: the tools of the active profile. */
    static List<Object> list() {
        List<Object> out = new ArrayList<>();
        for (Entry e : ENTRIES.values()) {
            if (ToolPolicy.listed(e)) {
                out.add(e.definition);
            }
        }
        return out;
    }

    static Collection<Entry> entries() {
        return Collections.unmodifiableCollection(ENTRIES.values());
    }

    static boolean isRecorded(String tool) {
        Entry e = ENTRIES.get(tool);
        return e != null && e.recorded;
    }

    /** The entry of a tool, or null for an unknown name. */
    static Entry entry(String tool) {
        return ENTRIES.get(tool);
    }

    static Map<String, Object> callTool(String name, Map<String, Object> a) throws Exception {
        if (name == null) {
            throw new RpcError(-32602, "tool name missing");
        }
        Entry e = ENTRIES.get(name);
        if (e == null) {
            throw new RpcError(-32602, "Unknown tool: " + name);
        }
        if (!enabled(e)) {
            return Results.toolError(ToolPolicy.disabledReason(name, e));
        }
        String blocked = blockedByPolicy(name, a);
        if (blocked != null) {
            return Results.toolError(blocked);
        }
        String base;
        try {
            base = EndpointClient.baseUrl(a.get("port"));
        } catch (RpcError ex) {
            return Results.toolError(ex.getMessage());
        }
        Recorder.beforeCall(a, base);
        Map<String, Object> result = invoke(name, a, base);
        Recorder.afterCall(a, base);
        Recorder.recordStep(name, a, result);
        return result;
    }

    /** Sub-actions of enabled tools that FXPILOT_DANGEROUS=false still rejects. */
    static String blockedByPolicy(String name, Map<String, Object> a) {
        return ToolPolicy.blockedByPolicy(name, a);
    }

    /** FXPILOT_DANGEROUS check without the profile check, for replayed steps; null when allowed. */
    static String dangerousBlocked(String name, Map<String, Object> a) {
        return ToolPolicy.dangerousBlocked(name, a);
    }

    /**
     * Path for a file the MCP server writes (plans, baselines, diffs, reports). With FXPILOT_DANGEROUS=false
     * it must lie below the working directory, so a client cannot write anywhere on the disk.
     */
    static Path writablePath(String raw) {
        return ToolPaths.writablePath(raw);
    }

    /** Path for a file a tool reads (plans, screenshot baselines); same rule as {@link #writablePath}. */
    static Path readablePath(String raw) {
        return ToolPaths.readablePath(raw);
    }

    /** Runs a tool without profile, policy and recording checks; callers check first. */
    static Map<String, Object> invoke(String name, Map<String, Object> a, String base) throws Exception {
        Entry e = ENTRIES.get(name);
        if (e == null) {
            throw new RpcError(-32602, "Unknown tool: " + name);
        }
        String invalid = invalidBooleanArgument(e, a);
        if (invalid != null) {
            return Results.toolError(invalid);
        }
        try {
            return e.handler.call(a, base);
        } catch (ToolError | RpcError ex) {
            // MCP: invalid input is a tool result with isError, which the model sees and can correct; JSON-RPC
            // errors are for unknown tools and malformed requests
            return Results.toolError(ex.getMessage());
        } catch (Json.ParseException ex) {
            return Results.toolError("Invalid JSON: " + ex.getMessage());
        } catch (ConnectException ex) {
            return Results.toolError("Cannot reach the app at " + base + ". Start it with the FxPilot endpoint enabled "
                    + "(-Dfxpilot.port=<port> or -javaagent:fxpilot.jar=port=<port>).");
        } catch (HttpFailure ex) {
            return Results.toolError(ex.getMessage());
        } catch (IOException ex) {
            return Results.toolError("I/O error talking to " + base + ": " + ex);
        }
    }

    /** Strict booleans at the MCP boundary: a string/number where the schema says boolean is rejected. */
    private static String invalidBooleanArgument(Entry e, Map<String, Object> a) {
        Object schema = e.definition.get("inputSchema");
        Object properties = schema instanceof Map ? ((Map<?, ?>) schema).get("properties") : null;
        if (!(properties instanceof Map)) {
            return null;
        }
        for (Map.Entry<?, ?> property : ((Map<?, ?>) properties).entrySet()) {
            String key = String.valueOf(property.getKey());
            Object value = a.get(key);
            if (value == null) {
                continue;
            }
            Object definition = property.getValue();
            if (definition instanceof Map && "boolean".equals(((Map<?, ?>) definition).get("type"))
                    && !(value instanceof Boolean)) {
                return "INVALID_VALUE: parameter '" + key + "' must be true or false, not '" + value + "'";
            }
        }
        return null;
    }
}
