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
package io.github.dbuedenbender.fxpilot.internal;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Proof that an endpoint knows its token: HMAC-SHA256 with the token as key over a purpose string, the port and
 * a nonce chosen by the client. The port keeps a process on another port from passing on the proof of the real
 * endpoint. Not part of the FxPilot API; may change in any release.
 */
public final class EndpointProof {

    public static final String PATH = "/proof";

    private static final String PURPOSE = "fxpilot-endpoint-proof-v1";
    private static final SecureRandom RANDOM = new SecureRandom();

    private EndpointProof() {
    }

    public static String newNonce() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Nonces are base64url text; anything else could blur the borders between the signed fields. */
    public static boolean validNonce(String nonce) {
        return nonce != null && nonce.matches("[A-Za-z0-9_-]{22,128}");
    }

    public static String compute(String token, int port, String nonce) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(token.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] message = (PURPOSE + "\n" + port + "\n" + nonce).getBytes(StandardCharsets.UTF_8);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(message));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is not available", e);
        }
    }

    public static boolean matches(String proof, String token, int port, String nonce) {
        return proof != null && MessageDigest.isEqual(proof.getBytes(StandardCharsets.UTF_8),
                compute(token, port, nonce).getBytes(StandardCharsets.UTF_8));
    }
}
