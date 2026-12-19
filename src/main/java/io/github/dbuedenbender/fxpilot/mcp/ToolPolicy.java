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

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Tool-profile and dangerous-operation policy configured from {@code FXPILOT_TOOLS}, {@code FXPILOT_DANGEROUS}
 * and {@code FXPILOT_EXEC}.
 */
final class ToolPolicy {

    /** Endpoint operations that {@code FXPILOT_DANGEROUS=false} rejects, like {@code fxpilot.dangerous} on the endpoint. */
    static final Set<String> DANGEROUS_OPS = Set.of("propertySet", "webExecute", "image");

    /** WebView operations that execute JavaScript but are classified as read/write on the endpoint. */
    private static final Set<String> WEB_SCRIPT_OPS = Set.of("webQuery", "webHtml", "webClick");

    private static volatile ToolCatalog.Profile profile = parseProfile(System.getenv("FXPILOT_TOOLS"));
    private static volatile boolean dangerousAllowed = !"false".equalsIgnoreCase(
            String.valueOf(System.getenv("FXPILOT_DANGEROUS")).trim());
    /**
     * {@code FXPILOT_EXEC=false} hides fx_exec, which reaches every endpoint operation and so bypasses the tool
     * profile. On by default in 1.x for compatibility.
     */
    private static volatile boolean execAllowed = !"false".equalsIgnoreCase(
            String.valueOf(System.getenv("FXPILOT_EXEC")).trim());

    private ToolPolicy() {
    }

    static ToolCatalog.Profile parseProfile(String raw) {
        if (raw == null || raw.isBlank()) {
            return ToolCatalog.Profile.STANDARD;
        }
        try {
            return ToolCatalog.Profile.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            System.err.println("[fxpilot] unknown FXPILOT_TOOLS='" + raw + "', using standard (core, standard, all)");
            return ToolCatalog.Profile.STANDARD;
        }
    }

    /** For tests; the server reads FXPILOT_TOOLS and FXPILOT_DANGEROUS at startup. */
    static void configure(ToolCatalog.Profile newProfile, boolean allowDangerous) {
        profile = newProfile;
        dangerousAllowed = allowDangerous;
    }

    /** For tests; the server reads FXPILOT_EXEC at startup. */
    static void configureExec(boolean allowExec) {
        execAllowed = allowExec;
    }

    static boolean execAllowed() {
        return execAllowed;
    }

    static ToolCatalog.Profile profile() {
        return profile;
    }

    static boolean dangerousAllowed() {
        return dangerousAllowed;
    }

    static boolean enabled(ToolCatalog.Entry e) {
        return e.profile.ordinal() <= profile.ordinal() && (e.kind != ToolCatalog.Kind.DANGEROUS || dangerousAllowed)
                && (execAllowed || !"fx_exec".equals(e.name));
    }

    static String disabledReason(String name, ToolCatalog.Entry e) {
        return name + " is not enabled: "
                + (e.kind == ToolCatalog.Kind.DANGEROUS && !dangerousAllowed ? "FXPILOT_DANGEROUS=false"
                : "fx_exec".equals(name) ? "FXPILOT_EXEC=false"
                : "FXPILOT_TOOLS=" + profile.name().toLowerCase(Locale.ROOT)
                        + (execAllowed ? "; use fx_exec or FXPILOT_TOOLS=all" : "; use FXPILOT_TOOLS=all"));
    }

    /** Sub-actions of enabled tools that FXPILOT_DANGEROUS=false still rejects. */
    static String blockedByPolicy(String name, Map<String, Object> a) {
        if (dangerousAllowed) {
            return null;
        }
        Map<String, Object> nested = a.get("args") instanceof Map ? Results.asMap(a.get("args")) : Map.of();
        String op = Results.str(a.get("op"));
        String action = "fx_exec".equals(name) ? Results.str(nested.get("action")) : Results.str(a.get("action"));
        boolean closes = "close".equalsIgnoreCase(action)
                && ("fx_window".equals(name) || "fx_tab".equals(name)
                        || "fx_exec".equals(name) && ("window".equals(op) || "tab".equals(op)));
        boolean readsClipboard = "fx_clipboard".equals(name) && !"set".equalsIgnoreCase(action)
                || "fx_exec".equals(name) && "clipboardGet".equals(op);
        boolean blocked = "fx_exec".equals(name) && (DANGEROUS_OPS.contains(op) || WEB_SCRIPT_OPS.contains(op))
                || closes || readsClipboard;
        return blocked ? name + (op == null ? "" : " op=" + op) + (action == null ? "" : " action=" + action)
                + " is disabled (FXPILOT_DANGEROUS=false)" : null;
    }

    /** FXPILOT_DANGEROUS check without the profile check, for replayed steps; null when allowed. */
    static String dangerousBlocked(String name, Map<String, Object> a) {
        ToolCatalog.Entry e = ToolCatalog.entry(name);
        if (e != null && e.kind == ToolCatalog.Kind.DANGEROUS && !dangerousAllowed) {
            return name + " is disabled (FXPILOT_DANGEROUS=false)";
        }
        if ("fx_exec".equals(name) && !execAllowed) {
            return "fx_exec is disabled (FXPILOT_EXEC=false)";
        }
        return blockedByPolicy(name, a);
    }
}
