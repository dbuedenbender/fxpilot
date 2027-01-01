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
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpPrincipal;
import javafx.application.Platform;
import javafx.scene.control.Button;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.github.dbuedenbender.fxpilot.EndpointHttp.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Requests that meet a busy FX thread: what did not start is cancelled, what started is reported as running. */
class FxThreadBusyTest extends UiTestBase {

    private final long queryTimeout = FxThread.queryTimeoutMs;
    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void reset() throws Exception {
        release.countDown();
        FxThread.queryTimeoutMs = queryTimeout;
        System.clearProperty("fxpilot.actionTimeoutMs");
        TestUi.onFx(() -> { });
    }

    private void blockFxThread() throws Exception {
        CountDownLatch blocked = new CountDownLatch(1);
        Platform.runLater(() -> {
            blocked.countDown();
            await(release);
        });
        assertTrue(blocked.await(10, TimeUnit.SECONDS));
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(20, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void unblockFxThread() throws Exception {
        release.countDown();
        TestUi.onFx(() -> { }); // everything queued before this has run
    }

    @Test
    void aQueryThatTimesOutInTheQueueNeverRuns() throws Exception {
        FxThread.queryTimeoutMs = 200;
        blockFxThread();
        assertError(get("/windows"), 504, "FX_THREAD_TIMEOUT");
        AtomicBoolean ran = new AtomicBoolean();
        FxPilotException e = assertThrows(FxPilotException.class, () -> FxThread.query(() -> {
            ran.set(true);
            return null;
        }));
        assertTrue(e.getMessage().contains("dropped before it started"), e.getMessage());
        unblockFxThread();
        assertFalse(ran.get(), "a request answered with a timeout must not run afterwards");
    }

    @Test
    void anActionThatNeverStartedIsCancelledWithItsOwnCode() throws Exception {
        String before = status();
        FxThread.queryTimeoutMs = 200;
        System.setProperty("fxpilot.actionTimeoutMs", "100");
        blockFxThread();
        assertError(post("/click", "selector", "okButton"), 503, "ACTION_NOT_STARTED");
        assertError(post("/click", "selector", "okButton", "settleMs", "10"), 503, "ACTION_NOT_STARTED");
        unblockFxThread();
        FxThread.queryTimeoutMs = queryTimeout;
        assertEquals(before, status(), "the cancelled click must not reach the button");
    }

    @Test
    void anActionWaitsForAHandlerThatIsAboutToFinish() throws Exception {
        System.setProperty("fxpilot.actionTimeoutMs", "100");
        blockFxThread();
        Thread later = new Thread(() -> {
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                return;
            }
            release.countDown();
        });
        later.start();
        String before = "\"status\":\"done\"";
        assertTrue(ok("/click", "selector", "okButton").contains(before), "the queue time does not count as action time");
    }

    @Test
    void aBusyHandlerIsPendingAndStarted() throws Exception {
        System.setProperty("fxpilot.actionTimeoutMs", "100");
        TestUi.onFx(() -> ((Button) Selectors.find("okButton")).setOnAction(e -> await(release)));
        String body = ok("/click", "selector", "okButton");
        assertTrue(body.contains("\"status\":\"pending\""), body);
        assertTrue(body.contains("\"started\":true"), body);
        assertTrue(body.contains("\"pendingReason\":\"handler\""), body);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> json(String body) {
        return (Map<String, Object>) Json.parse(body);
    }

    private static Map<String, Object> actionStatus(Object id) throws Exception {
        return json(read("/exec", "op", "actionStatus", "actionId", String.valueOf(id)));
    }

    private Map<String, Object> pendingClick(Runnable afterwards) throws Exception {
        System.setProperty("fxpilot.actionTimeoutMs", "100");
        TestUi.onFx(() -> ((Button) Selectors.find("okButton")).setOnAction(e -> {
            await(release);
            afterwards.run();
        }));
        Map<String, Object> answer = json(ok("/click", "selector", "okButton"));
        assertEquals("pending", answer.get("status"));
        return answer;
    }

    @Test
    void aLateFailureCanBeReadByItsActionId() throws Exception {
        Map<String, Object> answer = pendingClick(() -> {
            throw new IllegalStateException("late failure of 4711");
        });
        Object id = answer.get("actionId");
        assertNotNull(id, "pending names the action");
        // the handler still blocks the FX thread, so this must not go through it
        FxThread.queryTimeoutMs = 200;
        assertError(get("/windows"), 504, "FX_THREAD_TIMEOUT");
        assertEquals("running", actionStatus(id).get("status"));
        FxThread.queryTimeoutMs = queryTimeout;
        unblockFxThread();
        Map<String, Object> failed = actionStatus(id);
        assertEquals("failed", failed.get("status"));
        assertEquals("ACTION_FAILED", failed.get("code"));
        assertTrue(String.valueOf(failed.get("message")).contains("java.lang.IllegalStateException"), failed.toString());
        assertFalse(failed.toString().contains("4711"), failed.toString());
        // without actionStatus (fx_exec switched off) fx_health shows it
        assertTrue(String.valueOf(json(read("/health")).get("failedActions")).contains(id.toString()));
    }

    @Test
    void aLateSuccessIsDone() throws Exception {
        Object id = pendingClick(() -> { }).get("actionId");
        unblockFxThread();
        assertEquals("done", actionStatus(id).get("status"));
        assertFalse(String.valueOf(json(read("/health")).get("failedActions")).contains(id.toString()));
    }

    @Test
    void theHintOfAPendingActionNamesNoToolThatCanBeSwitchedOff() throws Exception {
        String hint = String.valueOf(pendingClick(() -> { }).get("hint"));
        assertTrue(hint.contains("actionStatus") && hint.contains("fx_health"), hint);
        assertFalse(hint.contains("fx_exec"), hint);
    }

    @Test
    void anUnknownActionIdIsReported() throws Exception {
        assertError(get("/exec", "op", "actionStatus", "actionId", "nope-1"), 404, "ITEM_NOT_FOUND");
        assertError(get("/exec", "op", "actionStatus"), 400, "BAD_REQUEST");
    }

    @Test
    void aStopThatTimesOutKeepsTheRecording() throws Exception {
        ok("/record/start", "name", "kept");
        FxThread.queryTimeoutMs = 200;
        blockFxThread();
        assertError(post("/record/stop"), 504, "FX_THREAD_TIMEOUT");
        unblockFxThread();
        FxThread.queryTimeoutMs = queryTimeout;
        assertTrue(ok("/record/stop").contains("\"name\":\"kept\""));
        assertError(post("/record/stop"), 409, "CONFLICT");
    }

    @Test
    void aPlanWhoseAnswerCouldNotBeSentIsReturnedByTheNextStop() throws Exception {
        EndpointRouter router = new EndpointRouter(server());
        ok("/record/start", "name", "lost");
        BrokenClient client = new BrokenClient("/record/stop");
        router.handle(client);
        assertTrue(client.answered);
        client.broken = false;
        router.handle(client);
        String plan = client.out.toString("UTF-8");
        assertTrue(plan.contains("\"plan\"") && plan.contains("\"name\":\"lost\""), plan);

        ok("/record/start", "name", "unwanted");
        client.broken = true;
        router.handle(client);
        client = new BrokenClient("/record/discard");
        client.broken = false;
        router.handle(client);
        assertTrue(client.out.toString("UTF-8").contains("\"status\":\"discarded\""), client.out.toString("UTF-8"));
        HttpResponse<String> stopped = post("/record/stop");
        assertError(stopped, 409, "CONFLICT");
    }

    private static FxPilotServer server() throws Exception {
        java.lang.reflect.Field field = FxPilotServer.class.getDeclaredField("instance");
        field.setAccessible(true);
        return (FxPilotServer) field.get(null);
    }

    /** A POST whose client is gone when the answer is sent. */
    private static final class BrokenClient extends HttpExchange {
        private final String path;
        private final Headers request = new Headers();
        private java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        private boolean broken = true;
        private boolean answered;

        BrokenClient(String path) {
            this.path = path;
            request.set("Host", "127.0.0.1:" + FxPilotServer.port());
            request.set("X-FxPilot-Client", "test");
        }

        @Override
        public void sendResponseHeaders(int status, long length) throws IOException {
            answered = true;
            if (broken) {
                throw new IOException("connection reset");
            }
        }

        @Override
        public Headers getRequestHeaders() {
            return request;
        }

        @Override
        public Headers getResponseHeaders() {
            return new Headers();
        }

        @Override
        public URI getRequestURI() {
            return URI.create(path);
        }

        @Override
        public String getRequestMethod() {
            return "POST";
        }

        @Override
        public HttpContext getHttpContext() {
            return null;
        }

        @Override
        public void close() {
        }

        @Override
        public InputStream getRequestBody() {
            return new ByteArrayInputStream(new byte[0]);
        }

        @Override
        public OutputStream getResponseBody() {
            return out;
        }

        @Override
        public InetSocketAddress getRemoteAddress() {
            return null;
        }

        @Override
        public int getResponseCode() {
            return 200;
        }

        @Override
        public InetSocketAddress getLocalAddress() {
            return null;
        }

        @Override
        public String getProtocol() {
            return "HTTP/1.1";
        }

        @Override
        public Object getAttribute(String name) {
            return null;
        }

        @Override
        public void setAttribute(String name, Object value) {
        }

        @Override
        public void setStreams(InputStream i, OutputStream o) {
        }

        @Override
        public HttpPrincipal getPrincipal() {
            return null;
        }
    }
}
