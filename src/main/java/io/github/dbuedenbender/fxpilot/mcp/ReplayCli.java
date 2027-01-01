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

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Command-line entry point for {@code --replay plan.json}.
 */
final class ReplayCli {

    private ReplayCli() {
    }

    static final String USAGE = String.join(System.lineSeparator(),
            "Usage: java -jar fxpilot.jar                       start the MCP server on stdin/stdout",
            "       java -jar fxpilot.jar --help                show this text",
            "       java -jar fxpilot.jar --replay <plan.json> [options]",
            "",
            "Replay options:",
            "  --port <n>               port of the application (default: FXPILOT_URL or 8765)",
            "  --delay <ms>             pause between steps (default 300)",
            "  --continue-on-error      run the remaining steps after a failed one",
            "  --retry <n>              repeat a failed step; an action only if it cannot have happened",
            "  --screenshot-on-failure  write fxpilot/failure-step-N.png",
            "  --report <xml>           write a JUnit XML report",
            "  --var key=value          value for ${key}; repeat for more. Other users of the machine may see it in the",
            "                           process list, so pass passwords with one of the next two options",
            "  --var-env key=NAME       value for ${key} from the environment variable NAME",
            "  --var-file key=path      value for ${key} from a UTF-8 file, without one line end at its end",
            "  --update-baselines       write the fx_screenshot_diff baselines instead of comparing with them",
            "  --dry-run                check the plan, its variables and its tools without the application",
            "  --list-steps             print the steps without the application",
            "",
            "Exit codes: 0 passed; 1 a step failed or the plan cannot run (unreadable, no steps, missing variable,",
            "unknown or disabled tool in --dry-run); 2 wrong command line, --var-env or --var-file without a value,",
            "invalid setting or malformed plan.");

    /**
     * Handles every command line that does not start the server. An unknown first argument is an error: a typo
     * such as --reply would otherwise start a server that waits on stdin for ever, and the CI job with it.
     */
    static int main(String[] args) throws Exception {
        if ("--replay".equals(args[0]) || "-r".equals(args[0])) {
            return replayMain(args);
        }
        if (isHelp(args[0])) {
            System.out.println(USAGE);
            return 0;
        }
        System.err.println(unknownOption(args[0]));
        System.err.println(USAGE);
        return 2;
    }

    private static boolean isHelp(String arg) {
        return "--help".equals(arg) || "-h".equals(arg) || "-?".equals(arg) || "help".equals(arg);
    }

    /** CLI mode: java -jar fxpilot.jar --replay plan.json [--port N] [--delay MS] [--continue-on-error] */
    static int replayMain(String[] args) throws Exception {
        return replayCli(args);
    }
    private static int replayCli(String[] args) throws Exception {
        for (int i = 1; i < args.length; i++) {
            if ("--help".equals(args[i]) || "-h".equals(args[i])) {
                System.out.println(USAGE);
                return 0;
            }
        }
        if (args.length < 2 || args[1].startsWith("--")) {
            System.err.println("Usage: java -jar fxpilot.jar --replay <plan.json> [options], see --help");
            return 2;
        }
        String invalid = ToolPolicy.invalidSetting();
        if (invalid != null) {
            System.err.println("[fxpilot] " + invalid);
            return 2;
        }
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("file", args[1]);
        Map<String, Object> variables = new LinkedHashMap<>();
        Set<String> secretNames = new HashSet<>();
        try {
            for (int i = 2; i < args.length; i++) {
                switch (args[i]) {
                    case "--port":
                        a.put("port", Integer.parseInt(args[++i]));
                        break;
                    case "--delay":
                        a.put("delayMs", Long.parseLong(args[++i]));
                        break;
                    case "--continue-on-error":
                        a.put("stopOnError", false);
                        break;
                    case "--retry":
                        a.put("retries", Integer.parseInt(args[++i]));
                        break;
                    case "--screenshot-on-failure":
                        a.put("screenshotOnFailure", true);
                        break;
                    case "--dry-run":
                        a.put("dryRun", true);
                        break;
                    case "--update-baselines":
                        a.put("updateBaselines", true);
                        break;
                    case "--list-steps":
                        a.put("listSteps", true);
                        break;
                    case "--report":
                        a.put("junitReport", args[++i]);
                        break;
                    case "--var":
                    case "--var-env":
                    case "--var-file": {
                        String option = args[i];
                        String assignment = args[++i];
                        int eq = assignment.indexOf('=');
                        if (eq <= 0) {
                            System.err.println("Invalid " + option + ", use key="
                                    + ("--var".equals(option) ? "value" : "--var-env".equals(option) ? "NAME" : "path"));
                            return 2;
                        }
                        String name = assignment.substring(0, eq);
                        String value = assignment.substring(eq + 1);
                        if (!"--var".equals(option)) {
                            value = "--var-env".equals(option) ? fromEnvironment(name, value) : fromFile(name, value);
                            secretNames.add(name);
                        }
                        variables.put(name, value);
                        break;
                    }
                    default:
                        // a typo such as --prot must not silently replay against the default port
                        System.err.println(unknownOption(args[i]));
                        return 2;
                }
            }
        } catch (ArrayIndexOutOfBoundsException | NumberFormatException e) {
            System.err.println("Invalid argument: " + e.getMessage());
            return 2;
        } catch (ToolError e) {
            System.err.println(e.getMessage());
            return 2;
        }
        if (!variables.isEmpty()) {
            a.put("variables", variables);
        }
        Map<String, Object> result;
        try {
            result = ReplayRunner.replay(a, true, secretNames);
        } catch (ToolError e) {
            System.err.println(e.getMessage());
            return 2;
        } catch (Exception e) {
            // Malformed plan JSON/structure and I/O errors should be a clean CLI error, not a stack trace.
            System.err.println("Replay failed: " + e.getMessage());
            return 2;
        }
        System.out.println(Results.textOf(result));
        return Boolean.TRUE.equals(result.get("isError")) ? 1 : 0;
    }

    /** Names a misspelled option, but never a value: "--var password=my secret" without quotes ends up here too. */
    private static String unknownOption(String arg) {
        if (!arg.startsWith("--") && arg.length() > 2) {
            return "Unexpected argument (not shown, it may belong to a value). Put a value with spaces in quotes.";
        }
        int eq = arg.indexOf('=');
        return "Unknown option: " + (eq < 0 ? arg : arg.substring(0, eq));
    }

    /** The messages leave out NAME and path: whoever confuses the options with --var wrote the secret there. */
    private static String fromEnvironment(String name, String variable) {
        String value = variable.isEmpty() ? null : System.getenv(variable);
        if (value == null || value.isEmpty()) {
            // a CI system passes a secret that is not configured as an empty variable
            throw new ToolError("--var-env " + name + ": the environment variable named after = is not set or empty");
        }
        return value;
    }

    private static String fromFile(String name, String path) {
        String value;
        try {
            value = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(Files.readAllBytes(Path.of(path)))).toString();
        } catch (CharacterCodingException e) {
            throw new ToolError("--var-file " + name + ": the file is not UTF-8");
        } catch (IOException | InvalidPathException e) {
            throw new ToolError("--var-file " + name + ": the file named after = cannot be read");
        }
        if (value.startsWith("\uFEFF")) {
            value = value.substring(1); // written by Windows editors, like in a plan
        }
        if (value.endsWith("\n")) {
            value = value.substring(0, value.length() - (value.endsWith("\r\n") ? 2 : 1));
        }
        if (value.isEmpty()) {
            throw new ToolError("--var-file " + name + ": the file is empty");
        }
        return value;
    }
}
