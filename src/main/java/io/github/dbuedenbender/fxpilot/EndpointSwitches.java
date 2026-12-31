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

import io.github.dbuedenbender.fxpilot.internal.BooleanSetting;

import java.util.Map;

/**
 * The safety switches of the endpoint: readonly, dangerous and strictSelectors. Each can come from an agent
 * argument, a system property and an environment variable. The stricter value wins, so no source can loosen what
 * another one locks, and an invalid value in any of them is an error.
 */
final class EndpointSwitches {

    /**
     * Arguments of the last agent load. They hold for the whole JVM like system properties, so they also apply to a
     * start that waits for a busy port and to one by the application.
     */
    private static volatile Map<String, String> agentArguments = Map.of();
    /** Why the last agent load was rejected, or null. */
    private static volatile String agentError;

    final boolean readOnly;
    final boolean dangerous;
    final boolean strictSelectors;

    private EndpointSwitches(boolean readOnly, boolean dangerous, boolean strictSelectors) {
        this.readOnly = readOnly;
        this.dangerous = dangerous;
        this.strictSelectors = strictSelectors;
    }

    static void agentArguments(Map<String, String> arguments) {
        agentArguments = Map.copyOf(arguments);
        agentError = null;
    }

    /** Keeps the endpoint from starting: an argument that was not understood may have been meant as a lock. */
    static void rejectAgentArguments(String error) {
        agentError = error;
    }

    /** @throws IllegalArgumentException when a value is invalid or the agent arguments were rejected */
    static EndpointSwitches read() {
        String error = agentError;
        if (error != null) {
            throw new IllegalArgumentException(error);
        }
        return new EndpointSwitches(
                anySourceSays(true, "readonly", "fxpilot.readonly", "FXPILOT_READONLY"),
                !anySourceSays(false, "dangerous", "fxpilot.dangerous", "FXPILOT_DANGEROUS"),
                readStrictSelectors());
    }

    /** Read per action, so the property can change while the endpoint runs; an invalid value then counts as strict. */
    static boolean strictSelectors() {
        try {
            return readStrictSelectors();
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    private static boolean readStrictSelectors() {
        return anySourceSays(true, "strictSelectors", "fxpilot.strictSelectors", "FXPILOT_STRICT");
    }

    private static boolean anySourceSays(boolean strictValue, String argument, String property, String env) {
        // all three are parsed before they are compared, so an invalid value never hides behind a valid one
        Boolean fromAgent = BooleanSetting.parse("agent argument " + argument, agentArguments.get(argument));
        Boolean fromProperty = BooleanSetting.parse(property, System.getProperty(property));
        Boolean fromEnv = BooleanSetting.parse(env, System.getenv(env));
        Boolean strict = strictValue;
        return strict.equals(fromAgent) || strict.equals(fromProperty) || strict.equals(fromEnv);
    }

    @Override
    public String toString() {
        return "readonly=" + readOnly + " dangerous=" + dangerous + " strictSelectors=" + strictSelectors;
    }
}
