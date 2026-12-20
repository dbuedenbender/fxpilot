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

import io.github.dbuedenbender.fxpilot.internal.TokenFiles;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;

/**
 * Token exchange for {@code fxpilot.token=auto}: the endpoint generates a random token and writes it to
 * {@code <dir>/<port>.token}, where the MCP server reads it. The directory is per user
 * ({@code %LOCALAPPDATA%\FxPilot\ports} on Windows, {@code ~/.fxpilot/ports} elsewhere), and the file is
 * readable by the current user only: POSIX permissions {@code rw-------}, on Windows an ACL with a single entry
 * for the current user instead of the ACL inherited from the directory. {@code fxpilot.tokenDir} /
 * {@code FXPILOT_TOKEN_DIR} override the directory.
 *
 * <p>The file is written to a temporary file first and moved into place, so a reader never sees a half-written
 * token. The directory itself comes from {@link TokenFiles}, which the MCP server uses as well.
 */
final class TokenFile {

    static final String AUTO = "auto";

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Object LOCK_GUARD = new Object();

    private TokenFile() {
    }

    private interface LockedOperation<T> {
        T run() throws IOException;
    }

    /**
     * Serializes token writes and ownership-checked deletes across threads and processes on the same token
     * directory, so an old shutdown hook cannot delete a token file that a newer instance just wrote.
     */
    private static <T> T withLock(Path file, LockedOperation<T> operation) throws IOException {
        Path parent = file.getParent();
        if (parent == null) {
            return operation.run();
        }
        Path lockFile = parent.resolve("." + file.getFileName() + ".lock");
        synchronized (LOCK_GUARD) {
            try (FileChannel channel = FileChannel.open(lockFile,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
                FileLock lock = channel.lock();
                try {
                    return operation.run();
                } finally {
                    lock.release();
                }
            }
        }
    }

    static String generate() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static Path path(int port) {
        return TokenFiles.file(port);
    }

    static Path write(int port, String token) throws IOException {
        Path file = path(port);
        Files.createDirectories(file.getParent());
        return withLock(file, () -> {
            Path temp = Files.createTempFile(file.getParent(), ".token-", ".tmp");
            try {
                if (file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
                    Files.setPosixFilePermissions(temp, PosixFilePermissions.fromString("rw-------"));
                } else {
                    restrictAcl(temp);
                }
                Files.write(temp, token.getBytes(StandardCharsets.UTF_8));
                try {
                    Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
            return file;
        });
    }

    /**
     * Replaces the inherited ACL with one entry for the current user. Matters when {@code fxpilot.tokenDir} points
     * to a directory other users can read; a failure only warns, because the default directory under
     * {@code %LOCALAPPDATA%} is private anyway.
     */
    static void restrictAcl(Path file) {
        AclFileAttributeView view = Files.getFileAttributeView(file, AclFileAttributeView.class);
        if (view == null) {
            return;
        }
        try {
            UserPrincipal user = file.getFileSystem().getUserPrincipalLookupService()
                    .lookupPrincipalByName(System.getProperty("user.name"));
            AclEntry entry = AclEntry.newBuilder()
                    .setType(AclEntryType.ALLOW)
                    .setPrincipal(user)
                    .setPermissions(EnumSet.allOf(AclEntryPermission.class))
                    .build();
            view.setAcl(List.of(entry));
        } catch (IOException | RuntimeException e) {
            System.err.println("[fxpilot] could not restrict the ACL of the token file: " + e);
        }
    }

    /**
     * Deletes the token file only when it still contains this server's token. A late shutdown hook of an older
     * JVM on the same port must not remove the token file of a newer instance.
     */
    static void deleteIfOwned(int port, String token) {
        if (token == null || token.isEmpty()) {
            return;
        }
        Path file = path(port);
        Path parent = file.getParent();
        if (parent == null || !Files.isDirectory(parent)) {
            return;
        }
        try {
            withLock(file, () -> {
                if (!Files.isRegularFile(file)) {
                    return null;
                }
                String stored = new String(Files.readAllBytes(file), StandardCharsets.UTF_8).trim();
                if (MessageDigest.isEqual(stored.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8))) {
                    Files.deleteIfExists(file);
                }
                return null;
            });
        } catch (IOException e) {
            System.err.println("[fxpilot] could not delete token file: " + e);
        }
    }
}
