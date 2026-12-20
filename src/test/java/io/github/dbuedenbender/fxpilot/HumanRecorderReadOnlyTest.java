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

import io.github.dbuedenbender.fxpilot.internal.Json;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static io.github.dbuedenbender.fxpilot.EndpointHttp.assertError;
import static io.github.dbuedenbender.fxpilot.EndpointHttp.ok;
import static io.github.dbuedenbender.fxpilot.EndpointHttp.post;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Recording is observational and remains available in read-only mode, while actions stay blocked. */
class HumanRecorderReadOnlyTest extends UiTestBase {

    @Override
    void configure() {
        System.setProperty("fxpilot.readonly", "true");
    }

    @Test
    void recordingWorksInReadOnlyModeButDrivingDoesNot() throws Exception {
        assertError(post("/click", "selector", "okButton"), 403, "READ_ONLY");
        Map<?, ?> started = (Map<?, ?>) Json.parse(ok("/record/start", "name", "readonly"));
        assertEquals("recording", started.get("status"));
        TestUi.onFx(() -> InputOps.clickNode(Selectors.find("okButton"), "PRIMARY", 1, null));
        Map<?, ?> stopped = (Map<?, ?>) Json.parse(ok("/record/stop"));
        assertEquals("stopped", stopped.get("status"));
        Map<?, ?> plan = (Map<?, ?>) stopped.get("plan");
        List<?> steps = (List<?>) plan.get("steps");
        assertEquals(1, steps.size());
        assertEquals("fx_click", ((Map<?, ?>) steps.get(0)).get("tool"));
        Map<?, ?> status = (Map<?, ?>) Json.parse(EndpointHttp.read("/record/status"));
        assertEquals("idle", status.get("status"));
    }
}
