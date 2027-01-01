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

import javafx.animation.PauseTransition;
import javafx.scene.control.Button;
import javafx.util.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static io.github.dbuedenbender.fxpilot.EndpointHttp.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code settleMs} ends with the first new modal dialog and otherwise lasts as long as asked. */
class EndpointSettleTest extends UiTestBase {

    @Override
    void configure() {
        System.setProperty("fxpilot.actionTimeoutMs", "400");
    }

    @AfterEach
    void closeDialogs() throws Exception {
        System.clearProperty("fxpilot.actionTimeoutMs");
        TestUi.show();
    }

    private static long millisSince(long nanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - nanos);
    }

    @Test
    void aNewDialogEndsTheWait() throws Exception {
        long started = System.nanoTime();
        String body = ok("/click", "selector", "laterDialog", "settleMs", "8000");
        assertTrue(millisSince(started) < 4000, "answered after " + millisSince(started) + " ms");
        assertTrue(body.contains("\"title\":\"Confirm\""), body);
        assertTrue(body.contains("\"buttons\":[\"Close\"]"), body);
    }

    @Test
    void aDialogThatOpensLaterDuringTheWaitIsReported() throws Exception {
        TestUi.onFx(() -> {
            Button later = (Button) Selectors.find("laterDialog");
            Button ok = (Button) Selectors.find("okButton");
            ok.setOnAction(e -> {
                PauseTransition pause = new PauseTransition(Duration.millis(600));
                pause.setOnFinished(x -> later.fire());
                pause.play();
            });
        });
        long started = System.nanoTime();
        String body = ok("/click", "selector", "okButton", "settleMs", "8000");
        assertTrue(millisSince(started) >= 500 && millisSince(started) < 5000, "took " + millisSince(started) + " ms");
        assertTrue(body.contains("\"title\":\"Confirm\""), body);
    }

    @Test
    void withoutADialogTheWholeTimeIsWaited() throws Exception {
        long started = System.nanoTime();
        String body = ok("/click", "selector", "okButton", "settleMs", "700");
        assertTrue(millisSince(started) >= 700, "answered after " + millisSince(started) + " ms");
        assertFalse(body.contains("\"dialogs\""), body);
    }

    @Test
    void aDialogThatWasOpenBeforeDoesNotEndTheWait() throws Exception {
        assertTrue(ok("/click", "selector", "openDialog").contains("\"status\":\"pending\""));
        long started = System.nanoTime();
        String body = ok("/hover", "selector", "closeDialog", "settleMs", "700");
        assertTrue(millisSince(started) >= 700, "answered after " + millisSince(started) + " ms");
        assertFalse(body.contains("\"dialogs\""), body);
        ok("/click", "selector", "closeDialog");
        assertEquals("Dialog closed", status());
    }
}
