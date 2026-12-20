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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;

import static org.junit.jupiter.api.Assertions.*;

/** Token file: atomic write, owner-only access, and deletion only of the server's own token. */
class TokenFileTest {

    @TempDir
    Path dir;

    @BeforeEach
    void useTempDir() {
        System.setProperty("fxpilot.tokenDir", dir.toString());
    }

    @AfterEach
    void reset() {
        System.clearProperty("fxpilot.tokenDir");
    }

    @Test
    void writesTheTokenForTheOwnerOnly() throws Exception {
        String token = TokenFile.generate();
        assertNotEquals(token, TokenFile.generate());
        Path file = TokenFile.write(4711, token);
        assertEquals(token, Files.readString(file, StandardCharsets.UTF_8));
        if (file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
        } else {
            AclFileAttributeView acl = Files.getFileAttributeView(file, AclFileAttributeView.class);
            assertEquals(1, acl.getAcl().size(), acl.getAcl().toString());
        }
        // a second write replaces the file in one step and leaves no temporary file behind
        TokenFile.write(4711, "second");
        assertEquals("second", Files.readString(file, StandardCharsets.UTF_8));
        try (var files = Files.list(file.getParent())) {
            assertEquals(0, files.filter(p -> p.getFileName().toString().endsWith(".tmp")).count(),
                    "temporary token files must be removed");
        }
    }

    @Test
    void deletesOnlyItsOwnToken() throws Exception {
        Path file = TokenFile.write(4712, "newer");
        TokenFile.deleteIfOwned(4712, "older");
        assertTrue(Files.exists(file), "a stale hook must not delete the token of a newer instance");
        TokenFile.deleteIfOwned(4712, null);
        assertTrue(Files.exists(file));
        TokenFile.deleteIfOwned(4712, "newer");
        assertFalse(Files.exists(file));
        TokenFile.deleteIfOwned(4712, "newer"); // missing file: no error
    }
}
