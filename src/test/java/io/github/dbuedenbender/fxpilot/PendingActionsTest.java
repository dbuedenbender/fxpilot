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

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PendingActionsTest {

    private final PendingActions actions = new PendingActions();

    @Test
    void anActionIsRunningUntilItFinishes() {
        String id = actions.started();
        assertEquals("running", actions.status(id).get("status"));
        actions.finished(id, null);
        Map<String, Object> done = actions.status(id);
        assertEquals("done", done.get("status"));
        assertFalse(done.containsKey("code"));
        assertEquals(List.of(), actions.failures());
    }

    @Test
    void aFailureKeepsCodeTypeAndPlaceButNotTheMessage() {
        String id = actions.started();
        actions.finished(id, new IllegalStateException("PIN 4711 rejected", new IllegalArgumentException("4711")));
        Map<String, Object> failed = actions.status(id);
        assertEquals("failed", failed.get("status"));
        assertEquals(Codes.ACTION_FAILED, failed.get("code"));
        String message = String.valueOf(failed.get("message"));
        assertTrue(message.contains("java.lang.IllegalStateException"), message);
        assertTrue(message.contains("caused by java.lang.IllegalArgumentException"), message);
        assertTrue(message.contains("PendingActionsTest"), message);
        assertFalse(message.contains("4711"), message);
        assertEquals(List.of(failed), actions.failures());
    }

    @Test
    void errorCodesOfTheEndpointAreKeptWithoutTheirText() {
        String id = actions.started();
        actions.finished(id, new FxPilotException(400, Codes.INVALID_VALUE, "'secret' is not a valid number"));
        assertEquals(Codes.INVALID_VALUE, actions.status(id).get("code"));
        assertFalse(String.valueOf(actions.status(id)).contains("secret"));
        id = actions.started();
        actions.finished(id, new NumberFormatException("secret"));
        assertEquals(Codes.INVALID_NUMBER, actions.status(id).get("code"));
    }

    @Test
    void aCyclicCauseEnds() {
        IllegalStateException outer = new IllegalStateException("a");
        IllegalStateException inner = new IllegalStateException("b", outer);
        outer.initCause(inner);
        String id = actions.started();
        actions.finished(id, outer);
        assertEquals("failed", actions.status(id).get("status"));
    }

    @Test
    void theNumberOfEntriesIsLimitedAndRunningActionsStayLongest() {
        String running = actions.started();
        String first = actions.started();
        actions.finished(first, null);
        for (int i = 0; i < PendingActions.MAX_ENTRIES; i++) {
            actions.finished(actions.started(), new IllegalStateException());
        }
        assertEquals("running", actions.status(running).get("status"));
        FxPilotException unknown = assertThrows(FxPilotException.class, () -> actions.status(first));
        assertEquals(Codes.ITEM_NOT_FOUND, unknown.code);
        assertEquals(PendingActions.MAX_FAILURES, actions.failures().size());

        for (int i = 0; i < PendingActions.MAX_ENTRIES; i++) {
            actions.started();
        }
        assertThrows(FxPilotException.class, () -> actions.status(running));
        actions.finished(running, null); // forgotten: nothing to update
        assertThrows(FxPilotException.class, () -> actions.status(running));
    }

    @Test
    void anIdOfAnotherApplicationRunIsUnknown() {
        String id = actions.started();
        PendingActions restarted = new PendingActions();
        assertNotEquals(id, restarted.started());
        assertThrows(FxPilotException.class, () -> restarted.status(id));
    }
}
