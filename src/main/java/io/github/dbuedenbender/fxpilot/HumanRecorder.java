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

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Records a developer's semantic interactions with the running JavaFX application into the same
 * planVersion=1 replay plan format as the MCP-side recorder. Everything that FxPilot itself causes is
 * ignored via {@link FxThread#isSynthetic()}. State and listeners live on the FX thread.
 *
 * <p>{@link RecorderListeners} attaches to the windows, {@link RecorderInput} decides what the user did, and
 * {@link RecorderSteps} and {@link RecorderText} turn it into steps of the {@link RecorderPlan}. All of them live as
 * long as one recording, so {@link #finish()} is the only place that resets anything.
 */
final class HumanRecorder {

    private static final class Session {
        final RecorderPlan plan;
        final RecorderSteps steps;
        final RecorderListeners listeners;

        Session(String name) {
            plan = new RecorderPlan(name);
            steps = new RecorderSteps(plan);
            listeners = new RecorderListeners(plan, steps.text, new RecorderInput(plan, steps));
        }
    }

    private static final long SHUTDOWN_WAIT_MS = 1_000;

    /** Null while idle. Written on the FX thread only; volatile, so {@link #shutdown()} can read it from any thread. */
    private volatile Session session;
    private volatile boolean closed;

    Map<String, Object> start(String name) {
        if (session != null) {
            throw conflict("Already recording '" + session.plan.name
                    + "'. Stop or discard the current recording first.");
        }
        Session started = new Session(name);
        session = started;
        if (closed) {
            // shutdown() saw no recording and will not come back to remove the listeners
            session = null;
            throw conflict("The endpoint is shutting down.");
        }
        started.listeners.attach();
        return status();
    }

    Map<String, Object> status() {
        if (session != null) {
            return session.plan.status();
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "idle");
        m.put("recording", false);
        m.put("paused", false);
        return m;
    }

    Map<String, Object> pause() {
        Session current = active();
        if (!current.plan.isRecording()) {
            throw conflict("Recording is already paused.");
        }
        current.steps.flush();
        current.plan.state(RecorderPlan.State.PAUSED);
        return status();
    }

    Map<String, Object> resume() {
        Session current = active();
        if (current.plan.isRecording()) {
            throw conflict("Recording is not paused.");
        }
        current.plan.state(RecorderPlan.State.RECORDING);
        return status();
    }

    Map<String, Object> discard() {
        int count = active().plan.size();
        finish();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "discarded");
        result.put("discardedSteps", count);
        result.put("recording", false);
        return result;
    }

    Map<String, Object> stop() {
        Session current = active();
        current.steps.flush();
        finish();
        return current.plan.result();
    }

    /**
     * Called when the endpoint stops: removes all listeners from the still running application. An exited toolkit
     * drops runLater work silently, so the wait is short; if the FX thread is only busy, the queued cleanup still
     * runs when it is free again.
     */
    void shutdown() {
        closed = true;
        if (session == null) {
            return;
        }
        if (Platform.isFxApplicationThread()) {
            finish();
            return;
        }
        CountDownLatch done = new CountDownLatch(1);
        try {
            Platform.runLater(() -> {
                try {
                    finish();
                } finally {
                    done.countDown();
                }
            });
            done.await(SHUTDOWN_WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (IllegalStateException e) {
            // the toolkit is not running, so no scene can deliver events any more
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Session active() {
        if (session == null) {
            throw conflict("Not recording. Start a recording first.");
        }
        return session;
    }

    private void finish() {
        Session finished = session;
        if (finished == null) {
            return;
        }
        session = null;
        finished.plan.state(RecorderPlan.State.FINISHED);
        finished.listeners.detach();
    }

    private static FxPilotException conflict(String message) {
        return new FxPilotException(409, Codes.CONFLICT, message);
    }
}
