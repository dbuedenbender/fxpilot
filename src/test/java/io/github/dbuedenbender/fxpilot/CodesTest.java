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

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CodesTest {

    @Test
    void forStatusMapsTheDocumentedStatuses() {
        assertEquals(Codes.BAD_REQUEST, Codes.forStatus(400));
        assertEquals(Codes.UNAUTHORIZED, Codes.forStatus(401));
        assertEquals(Codes.FORBIDDEN, Codes.forStatus(403));
        assertEquals(Codes.NODE_NOT_FOUND, Codes.forStatus(404));
        assertEquals(Codes.METHOD_NOT_ALLOWED, Codes.forStatus(405));
        assertEquals(Codes.CONFLICT, Codes.forStatus(409));
        assertEquals(Codes.BODY_TOO_LARGE, Codes.forStatus(413));
        assertEquals(Codes.TOOLKIT_NOT_RUNNING, Codes.forStatus(503));
        assertEquals(Codes.FX_THREAD_TIMEOUT, Codes.forStatus(504));
    }

    @Test
    void forStatusFallsBackByClass() {
        assertEquals(Codes.INTERNAL_ERROR, Codes.forStatus(500));
        assertEquals(Codes.INTERNAL_ERROR, Codes.forStatus(599));
        assertEquals(Codes.BAD_REQUEST, Codes.forStatus(418));
        assertEquals(Codes.BAD_REQUEST, Codes.forStatus(302));
    }

    @Test
    void codesAreUnique() throws Exception {
        Set<String> seen = new HashSet<>();
        for (Field field : Codes.class.getDeclaredFields()) {
            if (field.getType() == String.class && Modifier.isStatic(field.getModifiers())) {
                String code = (String) field.get(null);
                assertTrue(seen.add(code), "duplicate error code: " + code);
            }
        }
    }
}
