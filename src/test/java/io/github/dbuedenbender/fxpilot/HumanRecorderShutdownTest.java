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

import javafx.application.Platform;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Stopping the endpoint while the FX thread does not answer, as after Platform.exit(). */
class HumanRecorderShutdownTest extends RecorderTestBase {

    private static long stopWithBlockedFxThread() throws Exception {
        CountDownLatch blocked = new CountDownLatch(1);
        CountDownLatch free = new CountDownLatch(1);
        Platform.runLater(() -> {
            blocked.countDown();
            try {
                free.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertTrue(blocked.await(10, TimeUnit.SECONDS));
        try {
            long start = System.nanoTime();
            FxPilotServer.stop();
            return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        } finally {
            free.countDown();
        }
    }

    @Test
    void anIdleRecorderDoesNotWaitForTheFxThread() throws Exception {
        long ms = stopWithBlockedFxThread();
        assertTrue(ms < 900, ms + " ms");
    }

    @Test
    void aRunningRecordingWaitsShortlyAndIsStillCleanedUpLater() throws Exception {
        HumanRecorder recorder = new HumanRecorder();
        TestUi.onFx(() -> recorder.start("own"));
        CountDownLatch free = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                free.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        long start = System.nanoTime();
        recorder.shutdown();
        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        free.countDown();
        assertTrue(ms < 5_000, ms + " ms");
        settle();
        assertEquals("idle", fx(recorder::status).get("status"));
        FxPilotException closed = assertThrows(FxPilotException.class, () -> recorder.start("late"));
        assertEquals(Codes.CONFLICT, closed.code);
        assertEquals("idle", recorder.status().get("status"));
    }
}
