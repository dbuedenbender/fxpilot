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

import javafx.application.Platform;
import javafx.scene.Node;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Runs scene-graph work on the FX thread and waits for it with a timeout. Actions that block the
 * FX thread (e.g. a handler that opens a modal dialog) return {@code status: pending}.
 */
final class FxThread {

    private static final long QUERY_TIMEOUT_MS = 10_000;
    static final long ACTION_WAIT_MS = 2_000;
    /** How long {@link #pending()} waits for the nested event loop of a modal dialog to answer. */
    private static final long DIALOG_QUERY_MS = 1_000;

    /**
     * Set while an endpoint task runs on the FX thread, so the human-interaction recorder can tell
     * FxPilot's own clicks, text changes and menu activations from real user input.
     */
    private static final ThreadLocal<Boolean> SYNTHETIC = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private FxThread() {
    }

    /** True while the FX thread is executing work triggered by FxPilot itself. */
    static boolean isSynthetic() {
        return Boolean.TRUE.equals(SYNTHETIC.get());
    }

    private static <T> T synthetic(Callable<T> task) throws Exception {
        boolean previous = Boolean.TRUE.equals(SYNTHETIC.get());
        SYNTHETIC.set(Boolean.TRUE);
        try {
            return task.call();
        } finally {
            SYNTHETIC.set(previous);
        }
    }

    /**
     * How long an action waits before it answers {@code pending}: {@code fxpilot.actionTimeoutMs} /
     * {@code FXPILOT_ACTION_TIMEOUT_MS}, 100 ms to 60 s, default 2 s. Slow handlers (a database call behind a
     * button) otherwise look like a modal dialog.
     */
    static long actionTimeoutMs() {
        String raw = System.getProperty("fxpilot.actionTimeoutMs", System.getenv("FXPILOT_ACTION_TIMEOUT_MS"));
        if (raw == null || raw.isBlank()) {
            return ACTION_WAIT_MS;
        }
        try {
            return Math.max(100, Math.min(60_000, Long.parseLong(raw.trim())));
        } catch (NumberFormatException e) {
            return ACTION_WAIT_MS;
        }
    }

    static boolean strictSelectors() {
        String raw = System.getProperty("fxpilot.strictSelectors", System.getenv("FXPILOT_STRICT"));
        return raw != null && Boolean.parseBoolean(raw.trim());
    }

    static <T> T query(Callable<T> task) {
        return query(task, QUERY_TIMEOUT_MS);
    }

    private static <T> T query(Callable<T> task, long timeoutMs) {
        if (Platform.isFxApplicationThread()) {
            try {
                return synthetic(task);
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
        CompletableFuture<T> future = new CompletableFuture<>();
        runLater(() -> {
            try {
                future.complete(synthetic(task));
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new FxPilotException(504, Codes.FX_THREAD_TIMEOUT, "FX thread did not respond within " + timeoutMs + " ms");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FxPilotException(500, Codes.INTERRUPTED, "interrupted");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            throw new RuntimeException(cause);
        }
    }

    /**
     * Runs an action that may block the FX thread (e.g. an event handler opening a modal dialog).
     * Returns after the action finished or after {@link #ACTION_WAIT_MS}, whichever comes first.
     */
    static Map<String, Object> action(String selector, Consumer<Node> action) {
        return action(selector, null, null, action);
    }

    static Map<String, Object> action(String selector, String within, String nth, Consumer<Node> action) {
        return action(selector, within, nth, false, false, action);
    }

    /**
     * Resolves the node, checks it (visible, enabled, ambiguity, deny list) and runs the action in one step
     * on the FX thread, so the checks see the same scene graph the action works on.
     */
    static Map<String, Object> action(String selector, String within, String nth,
            boolean requireVisible, boolean requireEnabled, Consumer<Node> action) {
        // Captured before the action starts, so a pending answer still carries the target metadata
        // (in particular "redacted" for PasswordFields) and a recording never stores a password in clear.
        AtomicReference<Map<String, Object>> target = new AtomicReference<>();
        Map<String, Object> result = interact(() -> {
            List<Node> all = Selectors.findAll(selector, within);
            boolean disambiguated = nth != null && !nth.isBlank();
            String index = disambiguated ? nth : Selectors.inlineIdIndex(selector);
            disambiguated = disambiguated || index != null;
            Node node = Selectors.pickMatch(selector, all, index);
            if (requireVisible && !Selectors.isBranchVisible(node)) {
                throw new FxPilotException(409, Codes.NODE_HIDDEN, "Node '" + selector + "' is hidden");
            }
            if (requireEnabled && node.isDisabled()) {
                throw new FxPilotException(409, Codes.NODE_DISABLED, "Node '" + selector + "' is disabled");
            }
            if (all.size() > 1 && !disambiguated && strictSelectors()) {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("selector", selector);
                if (within != null) {
                    details.put("within", within);
                }
                details.put("matches", all.size());
                details.put("candidates", Selectors.candidates(all, 5));
                details.put("hint", "Use a more specific selector, nth=<index>, uid=<uid of a candidate>, "
                        + "or call fx_find to list them.");
                throw new FxPilotException(409, Codes.NODE_AMBIGUOUS, "Selector '" + selector + "' matches "
                        + all.size() + " nodes: " + Selectors.describe(all, 5)
                        + ". Use a more specific selector, nth=<index>, or call fx_find to list them.", details);
            }
            DenyList.checkDenied(selector, node);
            if (node instanceof javafx.scene.control.PasswordField) {
                Map<String, Object> meta = new LinkedHashMap<>();
                meta.put("ref", Selectors.nodePath(node));
                if (node.getId() != null) {
                    meta.put("id", node.getId());
                }
                meta.put("redacted", true);
                target.set(meta);
            }
            // checked before the action, which may close the dialog
            javafx.stage.Stage blocking = Selectors.blockingModal(node);
            action.accept(node);
            Map<String, Object> actionResult = new LinkedHashMap<>();
            actionResult.put("status", "done");
            actionResult.put("node", NodeInfo.info(node));
            List<String> warnings = new java.util.ArrayList<>();
            if (all.size() > 1 && !disambiguated) {
                actionResult.put("matches", all.size());
                warnings.add("Selector matched " + all.size() + " nodes, used the first one. "
                        + "Add #id, a CSS class, text= or nth=<index> to be specific, or call fx_find.");
            }
            if (blocking != null) {
                actionResult.put("blockedBy", blocking.getTitle() == null ? "" : blocking.getTitle());
                warnings.add("The node is in a window behind the open modal dialog"
                        + (blocking.getTitle() == null || blocking.getTitle().isBlank() ? "" : " '" + blocking.getTitle() + "'")
                        + "; a user cannot reach it. Answer or close the dialog first, or target a node of the dialog.");
            }
            if (!warnings.isEmpty()) {
                actionResult.put("warning", String.join(" ", warnings));
            }
            return actionResult;
        });
        Map<String, Object> meta = target.get();
        if (meta != null && "pending".equals(result.get("status")) && !result.containsKey("node")) {
            Map<String, Object> copy = new LinkedHashMap<>(result);
            copy.put("node", meta);
            return copy;
        }
        return result;
    }

    /** Menu entries are model objects, so they bypass {@link #action} and are fired directly. */
    static Map<String, Object> actionMenu(String selector, String within, String nth, String menu, String item) {
        return interact(() -> Actions.clickMenu(selector, within, nth, menu, item));
    }

    /**
     * Like {@link #query}, for work that fires handlers (menu items, keys, dialog buttons): a handler that
     * opens a modal dialog blocks the FX thread, so this returns {@code status: pending} after
     * {@link #ACTION_WAIT_MS} instead of failing with FX_THREAD_TIMEOUT.
     */
    static Map<String, Object> interact(Callable<Map<String, Object>> task) {
        if (Platform.isFxApplicationThread()) {
            return query(task);
        }
        AtomicReference<Map<String, Object>> result = new AtomicReference<>();
        CompletableFuture<Void> done = new CompletableFuture<>();
        runLater(() -> {
            try {
                result.set(synthetic(task));
                done.complete(null);
            } catch (Throwable t) {
                done.completeExceptionally(t);
            }
        });
        if (awaitAction(done)) {
            return result.get();
        }
        // the caller only sees "pending"; a failure after that would otherwise vanish
        done.whenComplete((ok, error) -> {
            if (error != null) {
                System.err.println("[fxpilot] pending action failed later: " + error);
            }
        });
        return pending();
    }

    private static boolean awaitAction(CompletableFuture<?> done) {
        try {
            done.get(actionTimeoutMs(), TimeUnit.MILLISECONDS);
            return true;
        } catch (TimeoutException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FxPilotException(500, Codes.INTERRUPTED, "interrupted");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof FxPilotException) {
                throw (FxPilotException) cause;
            }
            if (cause instanceof NumberFormatException) {
                // e.g. index=abc; a client error, not a failing handler
                throw new FxPilotException(400, Codes.INVALID_NUMBER, "invalid number: " + cause.getMessage());
            }
            throw new FxPilotException(500, Codes.ACTION_FAILED, "Action failed: " + cause);
        }
    }

    /**
     * The answer for an action that has not returned. A modal dialog opened with {@code showAndWait} runs a nested
     * event loop, so its title, text and buttons can still be read; they go into the answer, so the agent sees the
     * dialog (often an error or a confirmation) before it sends the next action.
     */
    static Map<String, Object> pending() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "pending");
        List<Map<String, Object>> dialogs = null;
        try {
            dialogs = query(() -> Dialogs.modalDialogs(Set.of()), DIALOG_QUERY_MS);
        } catch (FxPilotException e) {
            // the FX thread is busy inside a handler, not in a dialog's nested event loop
        }
        if (dialogs != null && !dialogs.isEmpty()) {
            result.put("pendingReason", "modal-dialog");
            result.put("dialogs", dialogs);
            result.put("hint", "The action opened a modal dialog and waits for it. Read the dialog and answer it "
                    + "(fx_window action=accept|dismiss or click one of its buttons) before any other action.");
        } else {
            result.put("pendingReason", "handler");
            result.put("hint", "The FX thread is still busy, probably a modal dialog or a long-running handler. "
                    + "Call fx_list_windows or fx_screenshot to see what is open.");
        }
        return result;
    }

    /** Waits until the FX thread has processed the work that was already queued when the call arrived. */
    static Map<String, Object> idle() {
        if (!Platform.isFxApplicationThread()) {
            CompletableFuture<Void> done = new CompletableFuture<>();
            runLater(() -> done.complete(null));
            try {
                done.get(QUERY_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                throw new FxPilotException(504, Codes.FX_THREAD_TIMEOUT,
                        "FX thread did not become idle within " + QUERY_TIMEOUT_MS + " ms");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new FxPilotException(500, Codes.INTERRUPTED, "interrupted");
            } catch (ExecutionException e) {
                throw new FxPilotException(500, Codes.INTERNAL_ERROR, "idle wait failed: " + e.getCause());
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "done");
        return result;
    }

    private static void runLater(Runnable r) {
        try {
            Platform.runLater(r);
        } catch (IllegalStateException e) {
            throw new FxPilotException(503, Codes.TOOLKIT_NOT_RUNNING, "JavaFX toolkit is not running (yet): " + e.getMessage());
        }
    }
}
