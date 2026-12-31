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

import io.github.dbuedenbender.fxpilot.internal.Json;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Secrets of a replay: how the command line takes them, and that no output shows them. */
class ReplaySecretsTest {

    private static final String SECRET = "p\"<&\\w\u00F6rt 'x'";

    @TempDir
    Path work;

    private static final class Run {
        int code;
        String output;
    }

    /** Runs the replay CLI and returns its exit code with everything it printed. */
    private static Run cli(String... args) throws Exception {
        PrintStream out = System.out;
        PrintStream err = System.err;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Run run = new Run();
        try (PrintStream capture = new PrintStream(bytes, true, StandardCharsets.UTF_8)) {
            System.setOut(capture);
            System.setErr(capture);
            run.code = Recorder.replayMain(args);
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
        run.output = bytes.toString(StandardCharsets.UTF_8);
        return run;
    }

    private Run replay(Path plan, FakeEndpoint app, String... options) throws Exception {
        List<String> args = new ArrayList<>(List.of("--replay", plan.toString(), "--port", "" + app.port(), "--delay", "0"));
        args.addAll(Arrays.asList(options));
        return cli(args.toArray(new String[0]));
    }

    private Path plan(String secrets, String steps) throws Exception {
        return Files.writeString(work.resolve("plan.json"), "{\"secrets\":" + secrets + ",\"steps\":[" + steps + "]}");
    }

    private Path typePlan() throws Exception {
        return plan("[\"password\"]", "{\"tool\":\"fx_set_text\",\"args\":{\"selector\":\"a\",\"text\":\"${password}\"}}");
    }

    private Path file(byte[] content) throws Exception {
        return Files.write(work.resolve("secret.txt"), content);
    }

    private static String typed(FakeEndpoint app) {
        String request = app.requests.get(app.requests.size() - 1);
        String text = request.substring(request.indexOf("text=") + 5);
        return URLDecoder.decode(text.contains("&") ? text.substring(0, text.indexOf('&')) : text, StandardCharsets.UTF_8);
    }

    // ---- --var-file and --var-env

    @Test
    void varFileIsUtf8AndLosesExactlyOneLineEnd() throws Exception {
        String[][] cases = {{"p\u00E4ss", "p\u00E4ss"}, {"p\u00E4ss\n", "p\u00E4ss"}, {"p\u00E4ss\r\n", "p\u00E4ss"},
                {"a\nb\n\n", "a\nb\n"}, {" x= \n", " x= "}, {"\uFEFFx\r\n", "x"}};
        try (FakeEndpoint app = new FakeEndpoint(r -> FakeEndpoint.ok("{}"))) {
            for (String[] c : cases) {
                Run run = replay(typePlan(), app, "--var-file", "password=" + file(c[0].getBytes(StandardCharsets.UTF_8)));
                assertEquals(0, run.code, run.output);
                assertEquals(c[1], typed(app));
            }
        }
    }

    @Test
    void varEnvTakesTheValueOfTheEnvironmentVariable() throws Exception {
        Map.Entry<String, String> env = System.getenv().entrySet().stream()
                .filter(e -> e.getKey().matches("[A-Za-z_]+") && !e.getValue().isBlank()).findFirst().orElseThrow();
        try (FakeEndpoint app = new FakeEndpoint(r -> FakeEndpoint.ok("{}"))) {
            Run run = replay(typePlan(), app, "--var-env", "password=" + env.getKey());
            assertEquals(0, run.code, run.output);
            assertEquals(env.getValue(), typed(app));
        }
    }

    @Test
    void aMissingSourceEndsWithTwoAndDoesNotRepeatTheArgument() throws Exception {
        String plan = typePlan().toString();
        // whoever confuses the options passes the secret itself, so the text after = is never printed
        String[][] wrong = {{"--var-env", "password=geheim_123"}, {"--var-file", "password=geheim_123"},
                {"--var-file", "password=geheim_123\0"}, {"--var-env", "geheim_123"}, {"--var-file", "=geheim_123"},
                {"--var", "geheim_123"}, {"--var=password=geheim_123"}, {"--var", "password=my", "geheim_123"},
                {"--var-file", "password=" + file(new byte[]{(byte) 0xFF, 'g'})},
                {"--var-file", "password=" + Files.write(work.resolve("empty.txt"), new byte[]{'\n'})},
                {"--var-file", "password=" + work}};
        for (String[] options : wrong) {
            List<String> args = new ArrayList<>(List.of("--replay", plan));
            args.addAll(Arrays.asList(options));
            Run run = cli(args.toArray(new String[0]));
            assertEquals(2, run.code, String.join(" ", options) + ": " + run.output);
            assertFalse(run.output.isBlank());
            assertFalse(run.output.contains("geheim_123"), run.output);
        }
        Run typo = cli("--replay", plan, "--prot", "1");
        assertTrue(typo.output.contains("--prot"), "a misspelled option is still named: " + typo.output);
    }

    // ---- no output shows a secret

    private void assertHidden(String where, String text, String secret) {
        String json = Json.write(secret);
        for (String form : List.of(secret, json.substring(1, json.length() - 1), JUnitReport.xml(secret),
                URLEncoder.encode(secret, StandardCharsets.UTF_8))) {
            assertFalse(text.contains(form), where + " shows " + form + ":\n" + text);
        }
    }

    private void failsWithoutShowing(String steps, String answer, int status, String secret) throws Exception {
        Path report = work.resolve("report.xml");
        Path value = file(secret.getBytes(StandardCharsets.UTF_8));
        try (FakeEndpoint app = new FakeEndpoint(r ->
                new FakeEndpoint.Answer(status, answer.getBytes(StandardCharsets.UTF_8)))) {
            Run run = replay(plan("[\"password\"]", steps), app, "--var-file", "password=" + value,
                    "--report", report.toString(), "--continue-on-error");
            assertEquals(1, run.code, run.output);
            assertTrue(run.output.contains("${password}"), run.output);
            assertHidden("output", run.output, secret);
            assertHidden("report", Files.readString(report), secret);
            Map<String, Object> result = Recorder.replay(Map.of("file", work.resolve("plan.json").toString(),
                    "port", app.port(), "delayMs", 0, "variables", Map.of("password", secret)));
            assertHidden("structuredContent", String.valueOf(result), secret);
            assertHidden("structuredContent", Json.write(result), secret);
        }
    }

    @Test
    void aFailedCheckDoesNotShowTheSecretInAnyForm() throws Exception {
        String check = "{\"tool\":\"fx_assert\",\"args\":{\"selector\":\"a\",\"text\":\"${password}\"}}";
        failsWithoutShowing(check, Json.write(Map.of("text", "is " + SECRET)), 200, SECRET);
        failsWithoutShowing(check, Json.write(Map.of("error", "no " + SECRET, "code", "X")), 500, SECRET);
        failsWithoutShowing(check, "GET /node?text=" + URLEncoder.encode(SECRET, StandardCharsets.UTF_8) + " <b>"
                + JUnitReport.xml(SECRET) + "</b>", 500, SECRET);
        failsWithoutShowing(check, "{\"text\":\"x\"}", 200, "47");
        failsWithoutShowing("{\"tool\":\"fx_batch\",\"args\":{\"calls\":[" + check + "]}}", "{\"text\":\"x\"}", 200, SECRET);
        failsWithoutShowing("{\"tool\":\"fx_retry\",\"args\":{\"tool\":\"${password}\"}}", "{}", 200, SECRET);
    }

    @Test
    void aTextThatTheApplicationShortenedOrCleanedDoesNotShowThePart() throws Exception {
        String key = "Key-0123456789-0123456789-0123456789-0123456789-0123456789-0123456789";
        SecretMask mask = new SecretMask(Map.of("key", key, "pem", "line-one\r\nline-two"));
        assertEquals("[${key}] [${key}]", mask.mask("[" + key.substring(0, 30) + "...] [" + key.substring(0, 60) + "...]"));
        assertEquals("a ${pem} b ${pem}", mask.mask("a line-one\nline-two b LINE-ONELINE-TWO"));
        assertEquals("Load ... done, Key ...", mask.mask("Load ... done, Key ..."));
    }

    @Test
    void theLongestSecretWinsAndPlaceholdersStay() {
        SecretMask mask = new SecretMask(Map.of("a", "pass", "b", "password", "none", ""));
        assertEquals("${b} ${a} ${b}", mask.mask("password pass ${b}"));
        assertEquals("x", new SecretMask(Map.of()).mask("x"));
        assertEquals(null, new SecretMask(Map.of()).mask(null));
    }

    @Test
    void aValueFromAFileIsHiddenEvenIfThePlanDoesNotListItAsASecret() throws Exception {
        Path plan = plan("[]", "{\"tool\":\"fx_assert\",\"args\":{\"selector\":\"a\",\"text\":\"${who}\"}}");
        try (FakeEndpoint app = new FakeEndpoint(r -> FakeEndpoint.ok("{\"text\":\"x\"}"))) {
            Run hidden = replay(plan, app, "--var-file", "who=" + file("Contoso".getBytes(StandardCharsets.UTF_8)));
            assertTrue(hidden.output.contains("${who}") && !hidden.output.contains("Contoso"), hidden.output);
            Run shown = replay(plan, app, "--var", "who=Contoso");
            assertTrue(shown.output.contains("Contoso"), "an ordinary variable stays readable: " + shown.output);
        }
    }

    @Test
    void aDryRunDoesNotShowTheSecretEither() throws Exception {
        String plan = plan("[\"password\"]", "{\"tool\":\"fx_retry\",\"args\":{\"tool\":\"${password}\"}}").toString();
        Run run = cli("--replay", plan, "--dry-run", "--var", "password=geheim_123");
        assertEquals(1, run.code);
        assertTrue(run.output.contains("unknown tool ${password}"), run.output);
    }
}
