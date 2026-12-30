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
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a replay must not do on its own: write baselines, repeat actions, pass without checking anything. */
class ReplaySafetyTest {

    @TempDir
    Path work;

    @BeforeEach
    @AfterEach
    void defaults() {
        ToolCatalog.configure(ToolCatalog.Profile.STANDARD, true);
    }

    private Path plan(String steps) throws Exception {
        return Files.writeString(work.resolve("plan.json"), "{\"steps\":[" + steps + "]}");
    }

    private static Map<String, Object> replay(Path plan, FakeEndpoint app, Object... kv) throws Exception {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("file", plan.toString());
        args.put("port", app.port());
        args.put("delayMs", 0);
        for (int i = 0; i < kv.length; i += 2) {
            args.put((String) kv[i], kv[i + 1]);
        }
        return Recorder.replay(args);
    }

    private static boolean failed(Map<String, Object> r) {
        return Boolean.TRUE.equals(r.get("isError"));
    }

    // ---- baselines

    private static byte[] png(int rgb) throws Exception {
        BufferedImage image = new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB);
        for (int i = 0; i < 16; i++) {
            image.setRGB(i % 4, i / 4, rgb);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    @Test
    void aReplayNeitherCreatesNorOverwritesBaselinesUnlessAsked() throws Exception {
        byte[] red = png(0xFF0000);
        byte[] blue = png(0x0000FF);
        Path baseline = work.resolve("base.png");
        String args = "{\"baseline\":" + io.github.dbuedenbender.fxpilot.internal.Json.write(baseline.toString())
                + ",\"update\":true}";
        Path plan = plan("{\"tool\":\"fx_screenshot_diff\",\"args\":" + args + "}");
        try (FakeEndpoint app = new FakeEndpoint(r -> new FakeEndpoint.Answer(200, red))) {
            Map<String, Object> missing = replay(plan, app);
            assertTrue(failed(missing));
            assertTrue(Results.textOf(missing).contains("--update-baselines"), Results.textOf(missing));
            assertFalse(Files.exists(baseline));
            assertEquals(1, Recorder.replayMain(new String[]{"--replay", plan.toString(), "--port", "" + app.port()}));
            assertFalse(Files.exists(baseline));

            Path batch = Files.writeString(work.resolve("batch.json"), "{\"steps\":[{\"tool\":\"fx_batch\",\"args\":"
                    + "{\"calls\":[{\"tool\":\"fx_screenshot_diff\",\"args\":" + args + "}]}}]}");
            assertTrue(failed(replay(batch, app)), "a nested call follows the same rule");
            assertFalse(Files.exists(baseline));

            Files.write(baseline, blue);
            assertTrue(failed(replay(plan, app)), "update=true of an old plan must not hide the difference");
            assertEquals(java.util.Arrays.hashCode(blue), java.util.Arrays.hashCode(Files.readAllBytes(baseline)));

            assertEquals(0, Recorder.replayMain(new String[]{"--replay", plan.toString(), "--port", "" + app.port(),
                    "--update-baselines"}));
            assertFalse(failed(replay(plan, app)), "the new baseline matches");
            Files.delete(baseline);
            assertFalse(failed(replay(plan, app, "updateBaselines", true)));
            assertTrue(Files.exists(baseline));

            Files.delete(baseline);
            assertTrue(Results.textOf(ToolCatalog.callTool("fx_screenshot_diff",
                    Map.of("baseline", baseline.toString(), "port", app.port()))).startsWith("BASELINE CREATED"));
        }
    }

    // ---- retries

    private static FakeEndpoint failsOnce(int status, String code) throws Exception {
        AtomicInteger calls = new AtomicInteger();
        return new FakeEndpoint(r -> calls.getAndIncrement() == 0 ? FakeEndpoint.error(status, code)
                : FakeEndpoint.ok("{\"status\":\"done\",\"text\":\"x\"}"));
    }

    @Test
    void anActionThatDidNotStartIsRetriedUntilItSucceeds() throws Exception {
        Path plan = plan("{\"tool\":\"fx_click\",\"args\":{\"selector\":\"ok\"}}");
        for (String code : List.of("NODE_NOT_FOUND", "ACTION_NOT_STARTED")) {
            try (FakeEndpoint app = failsOnce(503, code)) {
                assertFalse(failed(replay(plan, app, "retries", 3)), code);
                assertEquals(2, app.requests.size(), app.requests.toString());
            }
        }
        try (FakeEndpoint app = failsOnce(404, "NODE_NOT_FOUND")) {
            assertTrue(failed(replay(plan, app)), "no retries by default");
            assertEquals(1, app.requests.size());
        }
    }

    @Test
    void anActionThatMayHaveHappenedIsNotRepeated() throws Exception {
        Path plan = plan("{\"tool\":\"fx_click\",\"args\":{\"selector\":\"ok\"}}");
        for (String code : List.of("ACTION_FAILED", "FX_THREAD_TIMEOUT")) {
            try (FakeEndpoint app = failsOnce(500, code)) {
                Map<String, Object> r = replay(plan, app, "retries", 3);
                assertTrue(failed(r));
                assertEquals(1, app.requests.size(), app.requests.toString());
                assertTrue(Results.textOf(r).contains("not retried"), Results.textOf(r));
            }
        }
    }

    @Test
    void checksAndReadsAreRetriedAfterEveryError() throws Exception {
        for (String step : List.of("{\"tool\":\"fx_assert\",\"args\":{\"selector\":\"ok\",\"text\":\"x\"}}",
                "{\"tool\":\"fx_exec\",\"args\":{\"op\":\"tableCell\"}}")) {
            try (FakeEndpoint app = failsOnce(500, "INTERNAL_ERROR")) {
                assertFalse(failed(replay(plan(step), app, "retries", 1)), step);
                assertEquals(2, app.requests.size());
            }
        }
    }

    // ---- variables

    @Test
    void aVariableValueIsNotExpandedAgain() throws Exception {
        Path plan = plan("{\"tool\":\"fx_set_text\",\"args\":{\"selector\":\"a\",\"text\":\"${a}-${b}\"}}");
        try (FakeEndpoint app = new FakeEndpoint(r -> FakeEndpoint.ok("{}"))) {
            Map<String, Object> variables = new LinkedHashMap<>();
            variables.put("a", "${b}$1");
            variables.put("b", "x");
            assertFalse(failed(replay(plan, app, "variables", variables)));
            String sent = java.net.URLDecoder.decode(app.requests.get(0), java.nio.charset.StandardCharsets.UTF_8);
            assertTrue(sent.contains("text=${b}$1-x"), sent);
        }
    }

    // ---- command line

    @Test
    void commandLinesThatAreNoReplayDoNotStartTheServer() throws Exception {
        assertEquals(0, ReplayCli.main(new String[]{"--help"}));
        assertEquals(0, ReplayCli.main(new String[]{"-h"}));
        assertEquals(0, ReplayCli.main(new String[]{"--replay", "--help"}));
        assertEquals(2, ReplayCli.main(new String[]{"--reply", "plan.json"}));
        assertEquals(2, ReplayCli.main(new String[]{"plan.json"}));
        assertEquals(2, ReplayCli.main(new String[]{"--replay", "--dry-run"}));
        assertTrue(ReplayCli.USAGE.contains("Exit codes"));
    }

    @Test
    void dryRunRejectsUnknownAndDisabledToolsAlsoWhenNested() throws Exception {
        String unknown = "{\"tool\":\"fx_clik\",\"args\":{}}";
        String disabled = "{\"tool\":\"fx_robot_click\",\"args\":{\"x\":1,\"y\":1}}";
        for (String step : List.of(unknown, disabled,
                "{\"tool\":\"fx_batch\",\"args\":{\"calls\":[" + unknown + "]}}",
                "{\"tool\":\"fx_retry\",\"args\":" + disabled + "}")) {
            Map<String, Object> r = Recorder.replay(Map.of("file", plan(step).toString(), "dryRun", true));
            assertTrue(failed(r), step);
            assertTrue(Results.textOf(r).contains("step 1"), Results.textOf(r));
            assertEquals(1, Recorder.replayMain(new String[]{"--replay", plan(step).toString(), "--dry-run"}));
        }
        assertEquals(0, Recorder.replayMain(new String[]{"--replay",
                plan("{\"tool\":\"fx_click\",\"args\":{}}").toString(), "--dry-run"}));
    }

    @Test
    void aPlanThatCannotRunStillGetsAJUnitReport() throws Exception {
        Path report = work.resolve("reports/r.xml");
        assertEquals(1, Recorder.replayMain(new String[]{"--replay",
                plan("{\"tool\":\"fx_click\",\"args\":{\"selector\":\"${who}\"}}").toString(),
                "--report", report.toString()}));
        String xml = Files.readString(report);
        assertTrue(xml.contains("failures=\"1\"") && xml.contains("without a value: who"), xml);

        assertEquals(2, Recorder.replayMain(new String[]{"--replay",
                Files.writeString(work.resolve("bad.json"), "{no").toString(), "--report", report.toString()}));
        assertFalse(Files.readString(report).contains("who"), "a malformed plan is reported too");
    }

    @Test
    void anIgnoredWindowArgumentOf1xPlansStaysLegalInAReplayOnly() throws Exception {
        String args = "{\"selector\":\"x\",\"window\":\"Main\"}";
        Path plan = plan("{\"tool\":\"fx_assert\",\"args\":" + args + "},{\"tool\":\"fx_wait_for\",\"args\":" + args + "}");
        try (FakeEndpoint app = new FakeEndpoint(r -> FakeEndpoint.ok("{}"))) {
            Map<String, Object> result = replay(plan, app);
            assertFalse(failed(result), Results.textOf(result));
            Map<?, ?> live = (Map<?, ?>) FxPilotMcpServer.dispatch("tools/call", Map.of("name", "fx_assert",
                    "arguments", Map.of("selector", "x", "window", "Main", "port", app.port())));
            assertEquals(true, live.get("isError"));
        }
    }
}
