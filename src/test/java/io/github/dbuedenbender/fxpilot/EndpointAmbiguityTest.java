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

import io.github.dbuedenbender.fxpilot.internal.Json;
import javafx.scene.control.Button;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static io.github.dbuedenbender.fxpilot.EndpointHttp.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An ambiguous selector is treated the same by every action: an error in strict mode, a warning otherwise. */
class EndpointAmbiguityTest extends UiTestBase {

    /** Every action that resolves a selector without going through /click's path; .button matches many nodes. */
    private static final String[][] ACTIONS = {
            {"/key", "selector", ".button", "key", "SPACE"},
            {"/exec", "op", "pressKey", "selector", ".button", "key", "SPACE"},
            {"/exec", "op", "hotkey", "selector", ".button", "keys", "SHIFT+F5"},
            {"/expand", "selector", "TreeView", "index", "0"},
            {"/menu", "selector", "MenuBar", "menu", "File", "item", "Save"},
            {"/exec", "op", "menu", "selector", "MenuBar", "path", "File > Save"},
            {"/exec", "op", "contextMenu", "selector", ".button"},
            {"/exec", "op", "drag", "selector", ".button", "target", "status"},
            {"/exec", "op", "drag", "selector", "status", "target", ".button"},
            {"/exec", "op", "scrollTo", "selector", "scrollPane", "target", ".button"},
            {"/exec", "op", "scrollTo", "selector", ".button"},
            {"/exec", "op", "webExecute", "selector", ".button", "script", "1"},
    };

    @TempDir
    static Path temp;

    private static void addSecondMenuBarAndTree() throws Exception {
        TestUi.onFx(() -> {
            MenuItem save = new MenuItem("Save");
            TreeItem<String> root = new TreeItem<>("second");
            root.getChildren().add(new TreeItem<>("child"));
            ((VBox) Selectors.find("status").getScene().getRoot()).getChildren()
                    .addAll(new MenuBar(new Menu("File", null, save)), new TreeView<>(root));
        });
    }

    private static String[] parameters(String[] action, String... more) {
        String[] kv = new String[action.length - 1 + more.length];
        System.arraycopy(action, 1, kv, 0, action.length - 1);
        System.arraycopy(more, 0, kv, action.length - 1, more.length);
        return kv;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> json(String body) {
        return (Map<String, Object>) Json.parse(body);
    }

    @Test
    void strictModeRejectsAnAmbiguousSelectorInEveryAction() throws Exception {
        addSecondMenuBarAndTree();
        System.setProperty("fxpilot.strictSelectors", "true");
        for (String[] action : ACTIONS) {
            assertError(post(action[0], parameters(action)), 409, Codes.NODE_AMBIGUOUS);
        }
        Path file = temp.resolve("strict.png");
        assertError(post("/exec", "op", "image", "selector", ".button", "file", file.toString()), 409, Codes.NODE_AMBIGUOUS);
        assertFalse(Files.exists(file));
        assertEquals("", status(), "nothing was triggered");
    }

    @Test
    void strictModeAcceptsAnIndexAndNamesTheParametersOfTheTarget() throws Exception {
        System.setProperty("fxpilot.strictSelectors", "true");
        ok("/key", "selector", "text=Dup", "nth", "1", "key", "F5");
        ok("/exec", "op", "drag", "selector", "status", "target", ".button", "targetNth", "0");
        ok("/exec", "op", "scrollTo", "selector", "scrollPane", "target", ".button", "targetNth", "last");
        String body = post("/exec", "op", "drag", "selector", "status", "target", ".button").body();
        assertTrue(body.contains("targetNth=<index>"), body);
        // reads keep using the first match
        read("/node", "selector", ".button");
        read("/exec", "op", "tooltip", "selector", ".button");
    }

    @Test
    void withoutStrictModeTheAnswerWarns() throws Exception {
        addSecondMenuBarAndTree();
        // the first .button would be a real one; keys and drags must not fire anything here
        TestUi.onFx(() -> Selectors.findAll(".button").forEach(n -> ((Button) n).setOnAction(null)));
        for (String[] action : ACTIONS) {
            if (action[1].equals("op") && (action[2].equals("webExecute")
                    || action[2].equals("scrollTo") && action[4].equals(".button"))) {
                continue; // a button is no WebView and does not scroll
            }
            Map<String, Object> answer = json(ok(action[0], parameters(action)));
            boolean second = "status".equals(value(action, "selector")) || "scrollPane".equals(value(action, "selector"));
            assertTrue(((Number) answer.get(second ? "targetMatches" : "matches")).intValue() > 1, String.valueOf(answer));
            assertTrue(String.valueOf(answer.get("warning")).contains("used the first one"), String.valueOf(answer));
        }
        assertNull(json(ok("/key", "selector", "okButton", "key", "F5")).get("warning"));
    }

    private static String value(String[] action, String name) {
        for (int i = 1; i + 1 < action.length; i += 2) {
            if (name.equals(action[i])) {
                return action[i + 1];
            }
        }
        return null;
    }

    @Test
    void keysHonorTheVisibilityAndEnabledRequirement() throws Exception {
        assertError(post("/key", "selector", "hiddenButton", "key", "F5", "requireVisible", "true"), 409, Codes.NODE_HIDDEN);
        assertError(post("/key", "selector", "disabledButton", "key", "F5", "requireEnabled", "true"), 409,
                Codes.NODE_DISABLED);
        assertError(post("/exec", "op", "contextMenu", "selector", "disabledButton", "requireEnabled", "true"), 409,
                Codes.NODE_DISABLED);
    }
}
