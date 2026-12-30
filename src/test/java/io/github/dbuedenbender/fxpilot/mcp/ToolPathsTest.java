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
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** With FXPILOT_DANGEROUS=false a path is judged by its text before anything touches the file system. */
class ToolPathsTest {

    @BeforeEach
    void confined() {
        ToolCatalog.configure(ToolCatalog.Profile.ALL, false);
    }

    @AfterEach
    void restoreDefaults() {
        ToolCatalog.configure(ToolCatalog.Profile.STANDARD, true);
    }

    @Test
    void pathsOutsideAreRejectedAndPathsInsideWork() {
        assertThrows(ToolError.class, () -> ToolPaths.readablePath("../outside.png"));
        assertThrows(ToolError.class, () -> ToolPaths.writablePath("target/../../outside.png"));
        assertTrue(ToolPaths.readablePath("target/new/dir/file.png").isAbsolute());
        assertTrue(ToolPaths.writablePath(Path.of("target", "x.png").toAbsolutePath().toString()).endsWith("x.png"));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void networkAndDevicePathsAreRejectedWithoutContactingTheHost() throws Exception {
        // 192.0.2.0/24 is reserved for documentation: an access would wait for the SMB timeout
        long started = System.nanoTime();
        for (String raw : List.of("\\\\192.0.2.1\\share\\a.png", "//192.0.2.1/share/a.png", "\\\\.\\pipe\\x",
                "\\\\?\\C:\\x", "target\\NUL", "target/con.png", "COM1")) {
            assertThrows(ToolError.class, () -> ToolPaths.readablePath(raw), raw);
            assertThrows(ToolError.class, () -> ToolPaths.writablePath(raw), raw);
        }
        Map<String, Object> diff = ToolCatalog.callTool("fx_screenshot_diff",
                Map.of("baseline", "\\\\192.0.2.1\\share\\a.png", "port", 1));
        assertEquals(true, diff.get("isError"));
        assertTrue(Results.textOf(diff).contains("FXPILOT_DANGEROUS=false"), Results.textOf(diff));
        assertTrue(System.nanoTime() - started < 2_000_000_000L, "a rejected path was accessed");
        assertFalse(ToolPaths.namesDevice(Path.of("console", "auxiliary.png", "com.png")));
    }

    @Test
    void anUnusablePathIsAToolError() {
        assertThrows(ToolError.class, () -> ToolPaths.readablePath("a\0b"));
    }
}
