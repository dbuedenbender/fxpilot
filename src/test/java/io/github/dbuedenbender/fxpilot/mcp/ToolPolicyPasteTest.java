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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** {@code FXPILOT_DANGEROUS=false} rejects the calls that paste, whichever tool carries them. */
class ToolPolicyPasteTest {

    @BeforeEach
    void disallowDangerous() {
        ToolPolicy.configureDefault(false);
    }

    @AfterEach
    void reset() {
        ToolPolicy.configureDefault(true);
    }

    @Test
    void pastingIsBlocked() {
        assertNotNull(ToolPolicy.blockedByPolicy("fx_text", Map.of("action", "paste")));
        assertNotNull(ToolPolicy.blockedByPolicy("fx_exec", Map.of("op", "textAction", "args", Map.of("action", "paste"))));
        assertNotNull(ToolPolicy.blockedByPolicy("fx_hotkey", Map.of("keys", "ctrl+v")));
        assertNotNull(ToolPolicy.blockedByPolicy("fx_hotkey", Map.of("keys", "PASTE")));
        assertNotNull(ToolPolicy.blockedByPolicy("fx_exec", Map.of("op", "hotkey", "args", Map.of("keys", "SHIFT+INSERT"))));
        assertNotNull(ToolPolicy.blockedByPolicy("fx_press_key", Map.of("key", "V", "modifiers", "META")));
        assertNotNull(ToolPolicy.blockedByPolicy("fx_exec",
                Map.of("op", "pressKey", "args", Map.of("key", "v", "modifiers", "SHIFT,CTRL"))));
    }

    @Test
    void otherKeysAndTextActionsStayAllowed() {
        assertNull(ToolPolicy.blockedByPolicy("fx_text", Map.of("action", "copy")));
        assertNull(ToolPolicy.blockedByPolicy("fx_press_key", Map.of("key", "V")));
        assertNull(ToolPolicy.blockedByPolicy("fx_press_key", Map.of("key", "INSERT")));
        assertNull(ToolPolicy.blockedByPolicy("fx_hotkey", Map.of("keys", "CTRL+S")));
        ToolPolicy.configureDefault(true);
        assertNull(ToolPolicy.blockedByPolicy("fx_text", Map.of("action", "paste")));
    }
}
