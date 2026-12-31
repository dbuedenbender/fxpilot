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

import io.github.dbuedenbender.fxpilot.internal.BooleanSetting;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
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

    /** Profile that {@code tools/list} offers when {@code FXPILOT_TOOLS} is unset (or not a profile name). */
    static final ToolCatalog.Profile DEFAULT_PROFILE = ToolCatalog.Profile.CORE;

    /**
     * Profile that calls by name, {@code fx_batch} and replay plans may use when {@code FXPILOT_TOOLS} is unset.
     * Until 1.3 the default was {@code standard}; the default now lists only the core tools, but plans and
     * clients that call a standard tool keep working. An explicit {@code FXPILOT_TOOLS} sets both to the same
     * profile.
     */
    static final ToolCatalog.Profile DEFAULT_CALLABLE_PROFILE = ToolCatalog.Profile.STANDARD;

    private static volatile ToolCatalog.Profile profile;
    private static volatile ToolCatalog.Profile callableProfile;

    static {
        ToolCatalog.Profile explicit = explicitProfile(System.getenv("FXPILOT_TOOLS"));
        profile = explicit == null ? DEFAULT_PROFILE : explicit;
        callableProfile = explicit == null ? DEFAULT_CALLABLE_PROFILE : explicit;
    }

    private static volatile boolean dangerousAllowed = allowedByEnv("FXPILOT_DANGEROUS");
    /**
     * {@code FXPILOT_EXEC=false} hides fx_exec, which reaches every endpoint operation and so bypasses the tool
     * profile. On by default in 1.x for compatibility.
     */
    private static volatile boolean execAllowed = allowedByEnv("FXPILOT_EXEC");

    private ToolPolicy() {
    }

    /** On unless switched off. An invalid value counts as off here; {@link #invalidSetting} ends the process for it. */
    private static boolean allowedByEnv(String name) {
        try {
            return !Boolean.FALSE.equals(BooleanSetting.parse(name, System.getenv(name)));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Error text for the first safety switch of the MCP server that is neither true nor false, or null. */
    static String invalidSetting() {
        try {
            for (String name : new String[]{"FXPILOT_DANGEROUS", "FXPILOT_EXEC"}) {
                BooleanSetting.parse(name, System.getenv(name));
            }
            EndpointClient.allowsUnverified();
            return null;
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }

    /**
     * The profile {@code tools/list} offers for a {@code FXPILOT_TOOLS} value: the named profile, or
     * {@link #DEFAULT_PROFILE} ({@code core}) when the value is unset, blank or unknown.
     */
    static ToolCatalog.Profile parseProfile(String raw) {
        ToolCatalog.Profile explicit = explicitProfile(raw);
        return explicit == null ? DEFAULT_PROFILE : explicit;
    }

    /** The named profile, or null when the value is unset, blank or unknown (unknown values are logged). */
    private static ToolCatalog.Profile explicitProfile(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return ToolCatalog.Profile.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            System.err.println("[fxpilot] unknown FXPILOT_TOOLS='" + raw
                    + "', using the default (core listed, standard callable); valid values: core, standard, all");
            return null;
        }
    }

    /** For tests; the server reads FXPILOT_TOOLS and FXPILOT_DANGEROUS at startup. Acts like an explicit value. */
    static void configure(ToolCatalog.Profile newProfile, boolean allowDangerous) {
        profile = newProfile;
        callableProfile = newProfile;
        dangerousAllowed = allowDangerous;
    }

    /** For tests: the state of an unset {@code FXPILOT_TOOLS}. */
    static void configureDefault(boolean allowDangerous) {
        profile = DEFAULT_PROFILE;
        callableProfile = DEFAULT_CALLABLE_PROFILE;
        dangerousAllowed = allowDangerous;
    }

    /** True when FXPILOT_TOOLS was unset (or unknown), so the listed and the callable profile differ. */
    static boolean isDefaultProfile() {
        return profile != callableProfile;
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

    /** Whether a tool may run: called by name, from fx_batch/fx_retry or as a replayed step. */
    static boolean enabled(ToolCatalog.Entry e) {
        return e.profile.ordinal() <= callableProfile.ordinal()
                && (e.kind != ToolCatalog.Kind.DANGEROUS || dangerousAllowed)
                && (execAllowed || !"fx_exec".equals(e.name));
    }

    /** Whether {@code tools/list} offers a tool; a subset of {@link #enabled}. */
    static boolean listed(ToolCatalog.Entry e) {
        return enabled(e) && e.profile.ordinal() <= profile.ordinal();
    }

    static String disabledReason(String name, ToolCatalog.Entry e) {
        return name + " is not enabled: "
                + (e.kind == ToolCatalog.Kind.DANGEROUS && !dangerousAllowed ? "FXPILOT_DANGEROUS=false"
                : "fx_exec".equals(name) ? "FXPILOT_EXEC=false"
                : (isDefaultProfile() ? "FXPILOT_TOOLS is unset (default profile)"
                        : "FXPILOT_TOOLS=" + profile.name().toLowerCase(Locale.ROOT))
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
                || "fx_exec".equals(name) && "clipboardGet".equals(op)
                || pastes(name, op, "fx_exec".equals(name) ? nested : a, action);
        boolean blocked = "fx_exec".equals(name) && (DANGEROUS_OPS.contains(op) || WEB_SCRIPT_OPS.contains(op))
                || closes || readsClipboard;
        return blocked ? name + (op == null ? "" : " op=" + op) + (action == null ? "" : " action=" + action)
                + " is disabled (FXPILOT_DANGEROUS=false)" : null;
    }

    /** Pasting makes the clipboard readable; like the endpoint this covers the text action and the paste keys. */
    private static boolean pastes(String name, String op, Map<String, Object> args, String action) {
        boolean exec = "fx_exec".equals(name);
        if ("fx_text".equals(name) || exec && "textAction".equals(op)) {
            return "paste".equalsIgnoreCase(action);
        }
        String keys;
        if ("fx_hotkey".equals(name) || exec && "hotkey".equals(op)) {
            keys = Results.str(args.get("keys"));
        } else if ("fx_press_key".equals(name) || exec && "pressKey".equals(op)) {
            keys = Results.str(args.get("modifiers")) + "+" + Results.str(args.get("key"));
        } else {
            return false;
        }
        if (keys == null) {
            return false;
        }
        String[] parts = keys.trim().toUpperCase(Locale.ROOT).split("[,+\\s]+");
        Set<String> modifiers = new HashSet<>(Arrays.asList(parts).subList(0, Math.max(0, parts.length - 1)));
        switch (parts.length == 0 ? "" : parts[parts.length - 1]) {
            case "PASTE": return true;
            case "INSERT": return modifiers.contains("SHIFT");
            case "V":
                return !Collections.disjoint(modifiers, Set.of("CTRL", "CONTROL", "META", "CMD", "COMMAND", "WIN"));
            default: return false;
        }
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
