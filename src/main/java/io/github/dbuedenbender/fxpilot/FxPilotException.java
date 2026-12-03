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

import java.util.Map;

/**
 * Error with an HTTP status and a stable {@link Codes} code. Optional {@code details} (candidates, hints)
 * are returned next to {@code error} and {@code code}, so a client can recover without parsing the message.
 */
final class FxPilotException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    final int status;
    final String code;
    final transient Map<String, Object> details;

    FxPilotException(int status, String message) {
        this(status, null, message, null);
    }

    FxPilotException(int status, String code, String message) {
        this(status, code, message, null);
    }

    FxPilotException(int status, String code, String message, Map<String, Object> details) {
        super(message);
        this.status = status;
        this.code = code == null ? Codes.forStatus(status) : code;
        this.details = details;
    }
}
