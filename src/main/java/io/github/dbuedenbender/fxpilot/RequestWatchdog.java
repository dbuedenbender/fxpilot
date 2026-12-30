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

import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Time limit for the network part of a request. {@code HttpServer} reads a request with blocking calls on a pool
 * thread, so a few clients that send half a request would occupy every thread for good. The JDK's own limit,
 * {@code sun.net.httpserver.maxReqTime}, applies to every {@code HttpServer} of the host application and is read
 * only once per JVM; this one is limited to FxPilot's endpoint. Interrupting a thread that is blocked on a
 * {@code SocketChannel} closes the channel, which ends the request.
 *
 * <p>The limit is off while the endpoint works on the request, so it never interrupts an action.
 */
final class RequestWatchdog {

    /** For receiving the whole request; tests shorten it. */
    static volatile long readTimeoutMs = 10_000;
    private static final long WRITE_TIMEOUT_MS = 60_000;

    private static final ThreadLocal<Watch> CURRENT = new ThreadLocal<>();

    private final ScheduledThreadPoolExecutor timer;

    RequestWatchdog() {
        timer = new ScheduledThreadPoolExecutor(1, r -> {
            Thread t = new Thread(r, "fxpilot-watchdog");
            t.setDaemon(true);
            return t;
        });
        timer.setRemoveOnCancelPolicy(true);
    }

    /** Wraps a task of the HTTP server; the read limit starts with it. */
    Runnable watch(Runnable task) {
        return () -> {
            Watch watch = new Watch(Thread.currentThread());
            CURRENT.set(watch);
            watch.arm(readTimeoutMs);
            try {
                task.run();
            } finally {
                CURRENT.remove();
                watch.end();
            }
        };
    }

    /** The request is complete; the endpoint may now take as long as the action needs. */
    static void requestRead() {
        Watch watch = CURRENT.get();
        if (watch != null) {
            watch.disarm();
        }
    }

    /** The response is about to be written to a client that may not read it. */
    static void responseStarts() {
        Watch watch = CURRENT.get();
        if (watch != null) {
            watch.arm(WRITE_TIMEOUT_MS);
        }
    }

    void shutdown() {
        timer.shutdownNow();
    }

    private final class Watch {
        private final Thread thread;
        private Future<?> timeout;
        private int generation;
        private boolean fired;

        Watch(Thread thread) {
            this.thread = thread;
        }

        synchronized void arm(long millis) {
            disarm();
            int armed = generation;
            try {
                timeout = timer.schedule(() -> fire(armed), millis, TimeUnit.MILLISECONDS);
            } catch (RejectedExecutionException e) {
                // the endpoint is stopping, which closes the connections anyway
            }
        }

        synchronized void disarm() {
            generation++;
            if (timeout != null) {
                timeout.cancel(false);
                timeout = null;
            }
        }

        private synchronized void fire(int armed) {
            if (armed == generation) {
                fired = true;
                thread.interrupt();
            }
        }

        /** Clears the interrupt: under load the task runs on the server's dispatcher thread, which must go on. */
        synchronized void end() {
            disarm();
            if (fired) {
                Thread.interrupted();
            }
        }
    }
}
