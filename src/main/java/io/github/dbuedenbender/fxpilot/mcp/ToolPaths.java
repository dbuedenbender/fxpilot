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

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.regex.Pattern;

/**
 * File paths used by the MCP server's tools (plans, baselines, diffs, reports). With
 * {@code FXPILOT_DANGEROUS=false} they must stay below the working directory.
 */
final class ToolPaths {

    /** Windows opens a device for these names in every directory, also with an extension (CON.txt). */
    private static final Pattern WINDOWS_DEVICE = Pattern.compile(
            "(?i)(CON|PRN|AUX|NUL|CONIN\\$|CONOUT\\$|(COM|LPT)[0-9\u00B9\u00B2\u00B3])\\s*([.:].*)?");

    private ToolPaths() {
    }

    /**
     * Path for a file the MCP server writes (plans, baselines, diffs, reports). With FXPILOT_DANGEROUS=false
     * it must lie below the working directory, so a client cannot write anywhere on the disk.
     */
    static Path writablePath(String raw) {
        return confined(raw, "Writing");
    }

    /** Path for a file a tool reads (plans, screenshot baselines); same rule as {@link #writablePath}. */
    static Path readablePath(String raw) {
        return confined(raw, "Reading");
    }

    /**
     * Symbolic links are resolved for the part of the path that exists, so a link below the working
     * directory cannot point the write or read elsewhere. The resolved path is returned, so the file
     * operation uses the path that was checked, not one whose links could still change in between.
     * Paths that are outside by their text alone are rejected before any file access: merely looking at
     * {@code \\\\host\\share} makes Windows connect to that host and send the user's credentials.
     */
    private static Path confined(String raw, String verb) {
        Path path;
        try {
            path = Path.of(raw);
        } catch (InvalidPathException e) {
            throw new ToolError(verb + " '" + raw + "' is not possible: " + e.getMessage());
        }
        if (ToolPolicy.dangerousAllowed()) {
            return path;
        }
        try {
            Path lexicalCwd = Path.of("").toAbsolutePath().normalize();
            Path cwd = lexicalCwd.toRealPath();
            Path absolute = path.toAbsolutePath().normalize();
            if (!absolute.startsWith(lexicalCwd) && !absolute.startsWith(cwd)) {
                throw outside(raw, verb, cwd);
            }
            if (File.separatorChar == '\\' && namesDevice(path)) {
                throw new ToolError(verb + " '" + raw + "' is not allowed: it names a Windows device");
            }
            Path real = realPath(absolute);
            if (!real.startsWith(cwd)) {
                throw outside(raw, verb, cwd);
            }
            return real;
        } catch (IOException e) {
            throw new ToolError(verb + " '" + raw + "' is not allowed: " + e.getMessage());
        }
    }

    private static ToolError outside(String raw, String verb, Path cwd) {
        return new ToolError(verb + " '" + raw + "' is not allowed: with FXPILOT_DANGEROUS=false files must lie below "
                + cwd);
    }

    static boolean namesDevice(Path path) {
        for (Path name : path) {
            if (WINDOWS_DEVICE.matcher(name.toString()).matches()) {
                return true;
            }
        }
        return false;
    }

    private static Path realPath(Path absolute) throws IOException {
        Path existing = absolute;
        Path rest = null;
        while (existing != null && !Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
            Path name = existing.getFileName();
            rest = rest == null ? name : name.resolve(rest);
            existing = existing.getParent();
        }
        if (existing == null) {
            return absolute;
        }
        Path real = existing.toRealPath();
        return rest == null ? real : real.resolve(rest).normalize();
    }
}
