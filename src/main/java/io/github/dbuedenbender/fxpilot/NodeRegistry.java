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

import javafx.scene.Node;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Session-stable node handles for the {@code uid=} selector. A {@code ref} is a position in the scene graph and
 * changes when a popup, a dialog or a re-layout moves the node; a {@code uid} stays valid for the lifetime of
 * the node object. Weak keys and values keep the registry from holding closed windows alive.
 *
 * <p>A uid is only valid in the JVM that issued it, so it does not belong in a recorded plan.
 */
final class NodeRegistry {

    static final String PREFIX = "n";

    private static final Map<Node, String> IDS = new WeakHashMap<>();
    private static final Map<String, WeakReference<Node>> BY_ID = new HashMap<>();
    private static long next = 1;

    private NodeRegistry() {
    }

    static synchronized String uid(Node node) {
        String id = IDS.get(node);
        if (id != null) {
            return id;
        }
        id = PREFIX + next++;
        IDS.put(node, id);
        BY_ID.put(id, new WeakReference<>(node));
        if ((next & 0xFF) == 0) {
            cleanup();
        }
        return id;
    }

    /** The node of a uid; STALE_UID when it was collected or never issued. */
    static synchronized Node find(String uid) {
        String key = uid == null ? "" : uid.trim();
        WeakReference<Node> ref = BY_ID.get(key);
        Node node = ref == null ? null : ref.get();
        if (node == null) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("uid", key);
            details.put("hint", "The node was removed or re-created, or the uid comes from another session. "
                    + "Fetch the view or the node again and use the new uid.");
            throw new FxPilotException(404, Codes.STALE_UID, "Node uid '" + key + "' is no longer available", details);
        }
        return node;
    }

    /** For tests: forget all handles, so the stale path is deterministic. */
    static synchronized void reset() {
        IDS.clear();
        BY_ID.clear();
        next = 1;
    }

    static synchronized int size() {
        cleanup();
        return BY_ID.size();
    }

    private static void cleanup() {
        for (Iterator<Map.Entry<String, WeakReference<Node>>> it = BY_ID.entrySet().iterator(); it.hasNext(); ) {
            if (it.next().getValue().get() == null) {
                it.remove();
            }
        }
    }
}
