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

import java.util.Map;

/**
 * Record &amp; replay facade for tool calls, plus the assertions shared by {@code fx_assert} and
 * {@code fx_wait_for}. Replay execution lives in {@link ReplayRunner}; the CLI entry point in
 * {@link ReplayCli}; the mutable recording state lives in {@link RecordingSession}.
 */
final class Recorder {

    /** Current plan format written by fx_record_stop; plans without the field are version 1 (FxPilot 1.0/1.1). */
    static final int PLAN_VERSION = 1;

    private static final RecordingSession SESSION = new RecordingSession();

    private Recorder() {
    }

    static boolean isRecording() {
        return SESSION.isRecording();
    }

    static Map<String, Object> startRecording(Map<String, Object> a) {
        return SESSION.startRecording(a);
    }

    static Map<String, Object> stopRecording(Map<String, Object> a) throws Exception {
        return SESSION.stopRecording(a);
    }

    static Map<String, Object> pauseRecording(Map<String, Object> a) {
        return SESSION.pauseRecording(a);
    }

    static Map<String, Object> resumeRecording(Map<String, Object> a) {
        return SESSION.resumeRecording(a);
    }

    static Map<String, Object> discardRecording(Map<String, Object> a) {
        return SESSION.discardRecording(a);
    }

    static void beforeCall(Map<String, Object> args, String base) throws InterruptedException {
        SESSION.beforeCall(args, base);
    }

    static void afterCall(Map<String, Object> args, String base) throws InterruptedException {
        SESSION.afterCall(args, base);
    }

    static void recordStep(String tool, Map<String, Object> args, Map<String, Object> result) {
        SESSION.recordStep(tool, args, result);
    }

    static void recordAssert(Map<String, Object> args) {
        SESSION.recordAssert(args);
    }

    static Map<String, Object> assertNode(Map<String, Object> a) throws Exception {
        return Assertions.assertNode(a);
    }

    static Map<String, Object> replay(Map<String, Object> a) throws Exception {
        return ReplayRunner.replay(a);
    }

    static Map<String, Object> replay(Map<String, Object> a, boolean cliMode) throws Exception {
        return ReplayRunner.replay(a, cliMode);
    }

    static int replayMain(String[] args) throws Exception {
        return ReplayCli.replayMain(args);
    }
}
