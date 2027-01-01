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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static io.github.dbuedenbender.fxpilot.EndpointHttp.*;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A safety switch either takes effect or keeps the endpoint from starting; it never gets lost silently. */
class SafetySwitchesTest {

    private static final String[] PROPERTIES = {
            "fxpilot.port", "fxpilot.readonly", "fxpilot.dangerous", "fxpilot.strictSelectors"};

    private final PrintStream originalErr = System.err;
    private final ByteArrayOutputStream stderr = new ByteArrayOutputStream();

    @BeforeEach
    void captureStderr() throws Exception {
        TestUi.show();
        System.setErr(new PrintStream(stderr, true, StandardCharsets.UTF_8));
    }

    @AfterEach
    void reset() {
        System.setErr(originalErr);
        for (String p : PROPERTIES) {
            System.clearProperty(p);
        }
        FxPilotServer.stop();
        EndpointSwitches.agentArguments(Map.of());
    }

    private String stderr() {
        return stderr.toString(StandardCharsets.UTF_8);
    }

    private static void assertSwitches(boolean readonly, boolean dangerous, boolean strict) throws Exception {
        String health = read("/health");
        assertTrue(health.contains("\"readonly\":" + readonly), health);
        assertTrue(health.contains("\"dangerous\":" + dangerous), health);
        assertTrue(health.contains("\"strictSelectors\":" + strict), health);
    }

    @Test
    void agentArgumentsSetTheSwitches() throws Exception {
        FxPilotAgent.premain("port=0,token=none,readonly=true,dangerous=false,strictSelectors=true", null);
        assertSwitches(true, false, true);
        assertError(post("/click", "selector", "okButton"), 403, "READ_ONLY");
    }

    @Test
    void agentArgumentStrictSelectorsRejectsAmbiguousActions() throws Exception {
        FxPilotAgent.premain("port=0,token=none,strictSelectors= TRUE ", null);
        assertError(post("/click", "selector", "text=Dup"), 409, "NODE_AMBIGUOUS");
    }

    @Test
    void theDefaultsStayAsTheyWere() throws Exception {
        System.setProperty("fxpilot.readonly", " ");
        FxPilotAgent.premain("port=0,token=none,dangerous=", null);
        assertSwitches(false, true, false);
    }

    @ParameterizedTest
    @CsvSource({
            // agent argument, property, effective value
            "readonly=true,         fxpilot.readonly=false,        true  true  false",
            "readonly=false,        fxpilot.readonly=true,         true  true  false",
            "readonly=false,        fxpilot.readonly=false,        false true  false",
            "dangerous=false,       fxpilot.dangerous=true,        false false false",
            "dangerous=true,        fxpilot.dangerous=false,       false false false",
            "strictSelectors=true,  fxpilot.strictSelectors=false, false true  true",
            "strictSelectors=false, fxpilot.strictSelectors=true,  false true  true"})
    void theStricterSourceWins(String argument, String property, String expected) throws Exception {
        String[] p = property.split("=");
        System.setProperty(p[0], p[1]);
        FxPilotAgent.premain("port=0,token=none," + argument, null);
        String[] e = expected.split(" +");
        assertSwitches(Boolean.parseBoolean(e[0]), Boolean.parseBoolean(e[1]), Boolean.parseBoolean(e[2]));
    }

    @ParameterizedTest
    @CsvSource({"fxpilot.readonly, yes", "fxpilot.readonly, 1", "fxpilot.dangerous, no", "fxpilot.dangerous, 0",
            "fxpilot.strictSelectors, yes", "fxpilot.strictSelectors, on"})
    void anInvalidPropertyKeepsTheEndpointFromStarting(String property, String value) {
        System.setProperty(property, value);
        FxPilotServer.start(0, "none");
        assertFalse(FxPilotServer.isRunning());
        assertTrue(stderr().contains(property + "=" + value), stderr());
    }

    @Test
    void anInvalidValueIsReportedEvenIfAnotherSourceIsStrict() {
        System.setProperty("fxpilot.readonly", "yes");
        FxPilotAgent.premain("port=0,token=none,readonly=true", null);
        assertFalse(FxPilotServer.isRunning());
    }

    @ParameterizedTest
    @ValueSource(strings = {"readonly=yes", "dangerous=no", "strictSelectors=1", "readOnly=true", "readonly",
            "unknown=1", "deny=#ok", "notes=x", "readonly=true,readonly=false"})
    void invalidAgentArgumentsKeepTheEndpointFromStarting(String arguments) {
        FxPilotAgent.premain("port=0,token=s3cr3t," + arguments, null);
        assertFalse(FxPilotServer.isRunning());
        assertTrue(stderr().contains("could not start"), stderr());
        assertFalse(stderr().contains("s3cr3t"), stderr());
    }

    @Test
    void unknownAgentArgumentsNameTheAllowedKeys() {
        FxPilotAgent.premain("port=0,readOnly=true", null);
        assertTrue(stderr().contains("'readOnly'"), stderr());
        assertTrue(stderr().contains("port, token, readonly, dangerous, strictSelectors"), stderr());
    }

    @Test
    void denyAndNotesPointToTheSystemProperty() {
        FxPilotAgent.premain("port=0,deny=#a,#b", null);
        assertTrue(stderr().contains("-Dfxpilot.deny"), stderr());
        FxPilotAgent.premain("port=0,notes=a, b", null);
        assertTrue(stderr().contains("-Dfxpilot.notes"), stderr());
    }

    @Test
    void theRestOfATokenWithACommaIsNotPrinted() {
        FxPilotAgent.premain("port=0,token=abc,s3cr3t", null);
        assertFalse(FxPilotServer.isRunning());
        assertTrue(stderr().contains("could not start"), stderr());
        assertFalse(stderr().contains("s3cr3t"), stderr());
        assertFalse(stderr().contains("abc"), stderr());
    }

    @Test
    void rejectedAgentArgumentsAlsoStopALaterStartByTheApplication() {
        FxPilotAgent.premain("port=0,token=none,readonly=yes", null);
        FxPilotServer.start(0, "none");
        assertFalse(FxPilotServer.isRunning(), "the application must not open what the agent arguments wanted locked");
    }

    @Test
    void agentArgumentsAlsoApplyWhenTheApplicationStartsTheEndpoint() throws Exception {
        FxPilotAgent.premain("readonly=true,dangerous=false", null);
        assertFalse(FxPilotServer.isRunning());
        FxPilotServer.start(0, "none");
        assertSwitches(true, false, false);
    }

    @Test
    void aBusyPortKeepsTheAgentArguments() throws Exception {
        try (ServerSocket busy = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            FxPilotAgent.premain("port=" + busy.getLocalPort()
                    + ",token=none,readonly=true,dangerous=false,strictSelectors=true", null);
            assertFalse(FxPilotServer.isRunning());
        }
        assertTrue(runsWithin(5_000));
        assertSwitches(true, false, true);
    }

    @Test
    void anInvalidSwitchIsNotRetriedLikeABusyPort() throws Exception {
        System.setProperty("fxpilot.readonly", "yes");
        try (ServerSocket busy = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            FxPilotAgent.premain("port=" + busy.getLocalPort() + ",token=none", null);
        }
        assertFalse(stderr().contains("retrying"), stderr());
        assertTrue(stderr().contains("fxpilot.readonly=yes"), stderr());
        System.clearProperty("fxpilot.readonly");
        assertFalse(runsWithin(1_000), "a retry was pending");
    }

    @Test
    void argumentsForARunningEndpointAreReportedAsIgnored() throws Exception {
        FxPilotServer.start(0, "none");
        FxPilotAgent.agentmain("port=0,readonly=true", null);
        assertTrue(stderr().contains("already running"), stderr());
        assertSwitches(false, true, false);
    }

    @Test
    void theStartPrintsTheEffectiveSwitchesWithoutTheToken() {
        System.setProperty("fxpilot.dangerous", "FALSE");
        FxPilotAgent.premain("port=0,token=s3cr3t,readonly=true", null);
        assertTrue(stderr().contains("[fxpilot] readonly=true dangerous=false strictSelectors=false"), stderr());
        assertFalse(stderr().contains("s3cr3t"), stderr());
    }

    /** /health and the actions must agree also when the property changes after the start. */
    @Test
    void aValueThatTurnsInvalidLaterCountsAsStrict() throws Exception {
        FxPilotServer.start(0, "none");
        System.setProperty("fxpilot.strictSelectors", "yes");
        assertSwitches(false, true, true);
        assertError(post("/click", "selector", "text=Dup"), 409, "NODE_AMBIGUOUS");
    }

    private static boolean runsWithin(long millis) throws InterruptedException {
        long deadline = System.nanoTime() + millis * 1_000_000;
        while (!FxPilotServer.isRunning() && System.nanoTime() - deadline < 0) {
            Thread.sleep(50);
        }
        return FxPilotServer.isRunning();
    }
}
