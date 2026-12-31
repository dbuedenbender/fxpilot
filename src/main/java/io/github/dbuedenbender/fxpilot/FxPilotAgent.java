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

import java.lang.instrument.Instrumentation;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Java agent entry point:
 * {@code -javaagent:fxpilot.jar=port=8765[,token=secret][,readonly=true][,dangerous=false][,strictSelectors=true]}.
 * Starts the FxPilot endpoint without any change to the application code. Requests that arrive
 * before the JavaFX toolkit is up are answered with HTTP 503. A busy port is retried for a few seconds, so
 * the endpoint survives an app that restarts itself. Unknown arguments keep the endpoint from starting; the
 * application itself runs on.
 */
public final class FxPilotAgent {

    private static final long BIND_RETRY_MS = 10_000;

    private static final List<String> KEYS = List.of("port", "token", "readonly", "dangerous", "strictSelectors");
    private static final String ALLOWED = "allowed: " + String.join(", ", KEYS);

    private FxPilotAgent() {
    }

    public static void premain(String args, Instrumentation inst) {
        start(args);
    }

    public static void agentmain(String args, Instrumentation inst) {
        start(args);
    }

    private static void start(String args) {
        if (FxPilotServer.isRunning()) {
            System.err.println("[fxpilot] the endpoint is already running; these agent arguments are ignored");
            return;
        }
        Map<String, String> arguments;
        try {
            arguments = parse(args);
        } catch (IllegalArgumentException e) {
            EndpointSwitches.rejectAgentArguments(e.getMessage());
            System.err.println("[fxpilot] could not start: " + e.getMessage());
            return;
        }
        EndpointSwitches.agentArguments(arguments);
        String port = arguments.get("port");
        String token = arguments.get("token");
        if (port == null) {
            port = System.getProperty("fxpilot.port", System.getenv("FXPILOT_PORT"));
        }
        if (token == null) {
            token = System.getProperty("fxpilot.token", System.getenv("FXPILOT_TOKEN"));
        }
        if (port == null || port.isBlank()) {
            System.err.println("[fxpilot] agent loaded without port, use -javaagent:fxpilot.jar=port=8765");
            return;
        }
        if (!JavaFxCheck.supported()) {
            return;
        }
        try {
            FxPilotServer.startRetrying(Integer.parseInt(port.trim()), token, BIND_RETRY_MS);
        } catch (NumberFormatException e) {
            System.err.println("[fxpilot] invalid port '" + port + "'");
        }
    }

    /**
     * Rejects everything it does not know. A part without a key is only counted, not quoted: it may be the rest of
     * a token that contains a comma.
     */
    private static Map<String, String> parse(String args) {
        Map<String, String> arguments = new HashMap<>();
        String[] parts = args == null ? new String[0] : args.split(",");
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].isBlank()) {
                continue;
            }
            int eq = parts[i].indexOf('=');
            if (eq < 0) {
                throw new IllegalArgumentException("agent argument no. " + (i + 1) + " is not key=value; " + ALLOWED);
            }
            String key = parts[i].substring(0, eq).trim();
            if (key.equals("deny") || key.equals("notes")) {
                throw new IllegalArgumentException("'" + key + "' is no agent argument, because its value can contain "
                        + "commas; use -Dfxpilot." + key + "=... instead");
            }
            if (!KEYS.contains(key)) {
                throw new IllegalArgumentException("unknown agent argument '" + key + "'; " + ALLOWED);
            }
            if (arguments.put(key, parts[i].substring(eq + 1).trim()) != null) {
                throw new IllegalArgumentException("agent argument '" + key + "' is given twice");
            }
        }
        return arguments;
    }
}
