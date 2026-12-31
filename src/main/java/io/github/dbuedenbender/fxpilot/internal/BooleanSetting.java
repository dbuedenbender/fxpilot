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
package io.github.dbuedenbender.fxpilot.internal;

/**
 * Strict on/off settings. {@code Boolean.parseBoolean} reads "yes" or "1" as false, which silently turns off a
 * lock the operator meant to set, so every other word than true and false is an error here.
 */
public final class BooleanSetting {

    private BooleanSetting() {
    }

    /**
     * True or false in any case, null for a value that is unset or blank.
     *
     * @throws IllegalArgumentException for any other value, naming the setting and the value
     */
    public static Boolean parse(String name, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String v = value.trim();
        if ("true".equalsIgnoreCase(v)) {
            return Boolean.TRUE;
        }
        if ("false".equalsIgnoreCase(v)) {
            return Boolean.FALSE;
        }
        throw new IllegalArgumentException("invalid setting " + name + "=" + v + " (must be true or false)");
    }
}
