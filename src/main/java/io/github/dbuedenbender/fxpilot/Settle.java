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

import javafx.stage.Window;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * {@code settleMs} on write requests. Many applications open their dialogs later with
 * {@code Platform.runLater}, after the handler of the action has returned; the action then answers {@code done}
 * although a modal dialog is about to block the UI. With {@code settleMs > 0} the endpoint watches for that long
 * after a {@code done} and answers as soon as a modal window is open that was not open before, listed under
 * {@code dialogs}. Without one the full time passes.
 */
final class Settle {

    static final int MAX_SETTLE_MS = 10_000;
    private static final long POLL_MS = 50;

    private Settle() {
    }

    static Map<String, Object> apply(Map<String, String> p, Supplier<Map<String, Object>> action) {
        int settleMs = Params.bounded(p, "settleMs", 0, 0, MAX_SETTLE_MS);
        if (settleMs == 0) {
            return action.get();
        }
        Set<Window> before;
        try {
            before = FxThread.query(Dialogs::modalWindows);
        } catch (FxPilotException e) {
            if (Codes.FX_THREAD_TIMEOUT.equals(e.code)) {
                throw new FxPilotException(503, Codes.ACTION_NOT_STARTED, e.getMessage()
                        + ". The action was not started; it is safe to retry.");
            }
            throw e;
        }
        Map<String, Object> result = action.get();
        if (!"done".equals(result.get("status"))) {
            return result; // pending already lists the dialog, errors are thrown
        }
        List<Map<String, Object>> late = awaitDialogs(before, settleMs);
        if (late.isEmpty()) {
            return result;
        }
        Map<String, Object> answer = new LinkedHashMap<>(result);
        answer.put("dialogs", late);
        answer.put("hint", "A modal dialog opened after the action had returned. Read it and answer it "
                + "(fx_window action=accept|dismiss or click one of its buttons) before any other action.");
        return answer;
    }

    /** Dialogs that were not open before: the first ones that show up, or none after {@code settleMs}. */
    private static List<Map<String, Object>> awaitDialogs(Set<Window> before, int settleMs) {
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(settleMs);
        while (true) {
            long leftMs = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime() + 999_999);
            if (leftMs <= 0) {
                FxThread.idle();
                return FxThread.query(() -> Dialogs.modalDialogs(before));
            }
            try {
                Thread.sleep(Math.min(POLL_MS, leftMs));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new FxPilotException(500, Codes.INTERRUPTED, "interrupted");
            }
            List<Map<String, Object>> late = FxThread.query(() -> Dialogs.modalDialogs(before));
            if (!late.isEmpty()) {
                return late;
            }
        }
    }
}
