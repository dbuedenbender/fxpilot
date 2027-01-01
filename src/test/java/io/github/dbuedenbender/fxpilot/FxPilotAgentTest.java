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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The agent entry points are normally loaded by the JVM through {@code -javaagent}; these tests call
 * them directly. {@code Instrumentation} is not used by the implementation, so {@code null} is enough.
 */
class FxPilotAgentTest {

    @TempDir
    Path tokenDir;

    @BeforeEach
    void keepTokenFilesOutOfTheUserProfile() {
        System.setProperty("fxpilot.tokenDir", tokenDir.toString());
    }

    @AfterEach
    void stop() {
        FxPilotServer.stop();
        System.clearProperty("fxpilot.tokenDir");
        System.clearProperty("fxpilot.port");
        EndpointSwitches.agentArguments(Map.of());
    }

    @Test
    void startsEndpointFromAgentArguments() {
        FxPilotAgent.premain("port = 0, token = secret", null);
        assertTrue(FxPilotServer.isRunning());
        assertTrue(FxPilotServer.port() > 0);
    }

    @Test
    void fallsBackToThePortProperty() {
        System.setProperty("fxpilot.port", "0");
        FxPilotAgent.agentmain(null, null);
        assertTrue(FxPilotServer.isRunning());
    }

    @Test
    void doesNotStartWithABlankPort() {
        FxPilotAgent.premain("port= ", null);
        assertFalse(FxPilotServer.isRunning());
    }

    /** These used to be ignored, and with them locks such as readonly=true. */
    @Test
    void unknownArgumentsPreventTheStart() {
        FxPilotAgent.premain("unknown,port=0,token=secret", null);
        assertFalse(FxPilotServer.isRunning());
        FxPilotAgent.premain("also=ignored,port=0,token=secret", null);
        assertFalse(FxPilotServer.isRunning());
    }

    @Test
    void waitsForABusyPort() throws Exception {
        int port;
        try (ServerSocket busy = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = busy.getLocalPort();
            FxPilotAgent.premain("port=" + port + ",token=secret", null);
            assertFalse(FxPilotServer.isRunning());
        }
        assertTrue(runsWithin(5_000));
        assertEquals(port, FxPilotServer.port());
    }

    @Test
    void stopCancelsWaitingForABusyPort() throws Exception {
        try (ServerSocket busy = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            FxPilotAgent.premain("port=" + busy.getLocalPort() + ",token=secret", null);
            FxPilotServer.stop();
        }
        assertFalse(runsWithin(1_000));
    }

    @Test
    void givesUpWhenThePortStaysBusy() throws Exception {
        try (ServerSocket busy = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            FxPilotServer.startRetrying(busy.getLocalPort(), "secret", 300);
            Thread.sleep(1_000);
        }
        assertFalse(runsWithin(1_000));
    }

    @Test
    void aLaterLoadWithAFreePortStartsWhileARetryIsPending() throws Exception {
        try (ServerSocket busy = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            FxPilotAgent.premain("port=" + busy.getLocalPort() + ",token=secret", null);
            assertFalse(FxPilotServer.isRunning());
            FxPilotAgent.agentmain("port=0,token=secret", null);
            assertTrue(FxPilotServer.isRunning());
        }
    }

    @Test
    void aLaterLoadWithABusyPortReplacesThePendingRetry() throws Exception {
        int port;
        try (ServerSocket second = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = second.getLocalPort();
            try (ServerSocket first = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                FxPilotAgent.premain("port=" + first.getLocalPort() + ",token=secret", null);
                FxPilotAgent.agentmain("port=" + port + ",token=secret", null);
            }
            assertFalse(runsWithin(1_000));
        }
        assertTrue(runsWithin(5_000));
        assertEquals(port, FxPilotServer.port());
    }

    private static boolean runsWithin(long millis) throws InterruptedException {
        long deadline = System.nanoTime() + millis * 1_000_000;
        while (!FxPilotServer.isRunning() && System.nanoTime() - deadline < 0) {
            Thread.sleep(50);
        }
        return FxPilotServer.isRunning();
    }

    @Test
    void rejectsAnInvalidPort() {
        FxPilotAgent.premain("port=not-a-number", null);
        assertFalse(FxPilotServer.isRunning());
    }
}
