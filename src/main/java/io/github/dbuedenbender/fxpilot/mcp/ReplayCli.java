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

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Command-line entry point for {@code --replay plan.json}.
 */
final class ReplayCli {

    private ReplayCli() {
    }

    /** CLI mode: java -jar fxpilot.jar --replay plan.json [--port N] [--delay MS] [--continue-on-error] */
    static int replayMain(String[] args) throws Exception {
        return replayCli(args);
    }
    private static int replayCli(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Usage: java -jar fxpilot.jar --replay <plan.json> "
                    + "[--port <n>] [--delay <ms>] [--continue-on-error] [--retry <n>] "
                    + "[--screenshot-on-failure] [--report <xml>] [--var key=value] [--dry-run] [--list-steps]");
            return 2;
        }
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("file", args[1]);
        Map<String, Object> variables = new LinkedHashMap<>();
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
                    case "--list-steps":
                        a.put("listSteps", true);
                        break;
                    case "--report":
                        a.put("junitReport", args[++i]);
                        break;
                    case "--var": {
                        String assignment = args[++i];
                        int eq = assignment.indexOf('=');
                        if (eq <= 0) {
                            System.err.println("Invalid --var, use key=value");
                            return 2;
                        }
                        variables.put(assignment.substring(0, eq), assignment.substring(eq + 1));
                        break;
                    }
                    default:
                        // a typo such as --prot must not silently replay against the default port
                        System.err.println("Unknown option: " + args[i]);
                        return 2;
                }
            }
        } catch (ArrayIndexOutOfBoundsException | NumberFormatException e) {
            System.err.println("Invalid argument: " + e.getMessage());
            return 2;
        }
        if (!variables.isEmpty()) {
            a.put("variables", variables);
        }
        Map<String, Object> result;
        try {
            result = ReplayRunner.replay(a, true);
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
}
