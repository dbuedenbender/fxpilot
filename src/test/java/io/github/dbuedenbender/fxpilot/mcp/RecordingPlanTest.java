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

import io.github.dbuedenbender.fxpilot.internal.Json;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What an agent recording writes into the plan, and a user recording whose application was restarted. */
class RecordingPlanTest {

    private static final Map<String, Object> DONE = Results.text("{\"status\":\"done\"}");

    @BeforeEach
    @AfterEach
    void reset() throws Exception {
        ToolCatalog.configure(ToolCatalog.Profile.STANDARD, true);
        if (Recorder.isRecording()) {
            Recorder.discardRecording(Map.of("port", 1));
        }
    }

    private static List<?> steps(Map<?, ?> plan) {
        return (List<?>) plan.get("steps");
    }

    private static Map<?, ?> args(Map<?, ?> plan, int step) {
        return (Map<?, ?>) ((Map<?, ?>) steps(plan).get(step)).get("args");
    }

    private static Map<?, ?> stop() throws Exception {
        return (Map<?, ?>) Json.parse(Results.textOf(Recorder.stopRecording(Map.of())));
    }

    // ---- secrets

    @Test
    void aKnownSecretIsReplacedInAllOtherSteps() throws Exception {
        Recorder.startRecording(Map.of());
        Recorder.recordStep("fx_set_text", Map.of("selector", "pin", "text", "s3cret-pin", "sensitive", true), DONE);
        Recorder.recordStep("fx_wait_for", Map.of("selector", "text=Key s3cret-pin", "value", "s3cret-pin"), DONE);
        Recorder.recordAssert(Map.of("selector", "status", "text", "Stored s3cret-pin."));
        Recorder.recordStep("fx_exec", Map.of("op", "tableCellSet", "args", Map.of("value", "s3cret-pin")), DONE);
        Map<?, ?> plan = stop();
        assertFalse(Json.write(plan).contains("s3cret"), Json.write(plan));
        assertEquals("${password}", args(plan, 1).get("value"));
        assertEquals("text=Key ${password}", args(plan, 1).get("selector"));
        assertEquals("Stored ${password}.", args(plan, 2).get("text"));
        assertEquals("${password}", ((Map<?, ?>) args(plan, 3).get("args")).get("value"));
    }

    @Test
    void shortSecretsAreOnlyReplacedWhereTheyStandAlone() {
        SecretScrubber s = new SecretScrubber(Map.of("12", "a", "4711", "b", "password", "password"));
        assertEquals("${a}", s.scrub(Map.of("text", "12")).get("text"));
        assertEquals("Room 12", s.scrub(Map.of("text", "Room 12")).get("text"));
        assertEquals("PIN ${b}!", s.scrub(Map.of("text", "PIN 4711!")).get("text"));
        assertEquals("Order 47110", s.scrub(Map.of("text", "Order 47110")).get("text"));
        assertEquals("${b}", s.scrub(Map.of("value", 4711L)).get("value"));
        assertEquals(4711L, s.scrub(Map.of("rowCount", 4711L)).get("rowCount"));
        assertEquals("password", s.scrub(Map.of("selector", "password")).get("selector"));
        assertEquals("password", s.scrub(Map.of("name", "password")).get("name"));
        assertEquals("${password} ${password}", s.scrub(Map.of("text", "${password} password")).get("text"));
    }

    @Test
    void pendingTextOfAnOrdinaryFieldStaysInThePlan() throws Exception {
        Recorder.startRecording(Map.of());
        Recorder.recordStep("fx_set_text", Map.of("selector", "customer", "text", "Acme"),
                Results.text("{\"status\":\"pending\",\"node\":{\"id\":\"customer\",\"redacted\":false}}"));
        Recorder.recordStep("fx_set_text", Map.of("selector", "other", "text", "unknown-target"),
                Results.text("{\"status\":\"pending\"}"));
        Map<?, ?> plan = stop();
        assertEquals("Acme", args(plan, 0).get("text"));
        assertEquals("${password}", args(plan, 1).get("text"));
    }

    @Test
    void updateIsNotPartOfThePlan() throws Exception {
        Recorder.startRecording(Map.of());
        Recorder.recordStep("fx_screenshot_diff", Map.of("baseline", "b.png", "update", true), DONE);
        assertEquals(Map.of("baseline", "b.png"), args(stop(), 0));
    }

    // ---- uid selectors

    @Test
    void anUnresolvableUidIsReportedAtStop() throws Exception {
        Recorder.startRecording(Map.of());
        Recorder.recordStep("fx_click", Map.of("selector", "uid=n7"), DONE);
        java.nio.file.Path file = java.nio.file.Path.of("target", "mcp-test", "uid-plan.json");
        String stopped = Results.textOf(Recorder.stopRecording(Map.of("file", file.toString())));
        assertTrue(stopped.contains("uid=n7") && stopped.contains("step 1"), stopped);
        Map<?, ?> plan = (Map<?, ?>) Json.parse(java.nio.file.Files.readString(file));
        assertEquals(1, ((List<?>) plan.get("warnings")).size());
    }

    // ---- restarted application

    @Test
    void stopAfterARestartOfTheApplicationEndsTheRecording() throws Exception {
        try (FakeEndpoint app = new FakeEndpoint(r -> r.contains("/record/start") ? FakeEndpoint.ok("{}")
                : FakeEndpoint.error(409, "CONFLICT"))) {
            Map<String, Object> user = Map.of("source", "user", "port", app.port());
            Recorder.startRecording(user);
            Map<String, Object> stopped = Recorder.stopRecording(Map.of());
            assertEquals(true, stopped.get("isError"));
            assertTrue(Results.textOf(stopped).contains("restarted"), Results.textOf(stopped));
            assertFalse(Recorder.isRecording());

            assertFalse(Boolean.TRUE.equals(Recorder.startRecording(user).get("isError")), "a new recording can start");
            assertFalse(Boolean.TRUE.equals(Recorder.discardRecording(Map.of()).get("isError")));
            assertFalse(Recorder.isRecording());
        }
    }

    @Test
    void discardEndsTheRecordingEvenWithoutTheApplicationButStopKeepsIt() throws Exception {
        FakeEndpoint app = new FakeEndpoint(r -> FakeEndpoint.ok("{}"));
        Recorder.startRecording(Map.of("source", "user", "port", app.port()));
        app.close();
        assertEquals(true, Recorder.stopRecording(Map.of("port", 1)).get("isError"));
        assertTrue(Recorder.isRecording(), "an unreachable application may still have the recording");
        String discarded = Results.textOf(Recorder.discardRecording(Map.of("port", 1)));
        assertTrue(discarded.contains("did not confirm"), discarded);
        assertFalse(Recorder.isRecording());
    }
}
