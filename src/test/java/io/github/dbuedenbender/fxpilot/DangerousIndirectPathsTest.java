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

import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.MenuBar;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCombination;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;

import static io.github.dbuedenbender.fxpilot.EndpointHttp.assertError;
import static io.github.dbuedenbender.fxpilot.EndpointHttp.ok;
import static io.github.dbuedenbender.fxpilot.EndpointHttp.post;
import static io.github.dbuedenbender.fxpilot.EndpointHttp.status;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** {@code fxpilot.dangerous=false}: no way to paste the clipboard into a field or to close a tab. */
class DangerousIndirectPathsTest extends UiTestBase {

    @Override
    void configure() {
        System.setProperty("fxpilot.dangerous", "false");
    }

    @BeforeEach
    void fillClipboard() throws Exception {
        TestUi.onFx(() -> {
            ClipboardContent content = new ClipboardContent();
            content.putString("from another app");
            Clipboard.getSystemClipboard().setContent(content);
            ((Button) Selectors.find("deleteAll")).setDefaultButton(false);
        });
    }

    private static void assertBlocked(HttpResponse<String> response) {
        assertError(response, 403, "DANGEROUS_DISABLED");
    }

    private static int tabs() throws Exception {
        return FxThread.query(() -> ((TabPane) Selectors.find("tabs")).getTabs().size());
    }

    @Test
    void pastingByActionOrKeyIsRejected() throws Exception {
        assertBlocked(post("/exec", "op", "textAction", "selector", "nameField", "action", "paste"));
        for (String keys : new String[]{"CTRL+V", "META+V", "CTRL+SHIFT+V", "SHIFT+INSERT", "PASTE"}) {
            assertBlocked(post("/exec", "op", "hotkey", "selector", "nameField", "keys", keys));
        }
        assertBlocked(post("/key", "selector", "nameField", "key", "v", "modifiers", "CTRL"));
        assertEquals("", TestEndpoint.text("nameField"));
        ok("/key", "selector", "nameField", "key", "v");
        ok("/exec", "op", "textAction", "selector", "nameField", "action", "copy");
        assertEquals("v", TestEndpoint.text("nameField"));
    }

    @Test
    void pastingStaysPossibleWhenDangerousIsAllowed() throws Exception {
        Policy.setDangerousAllowed(true);
        ok("/exec", "op", "textAction", "selector", "nameField", "action", "paste");
        assertEquals("from another app", TestEndpoint.text("nameField"));
        ok("/exec", "op", "click", "selector", ".tab-close-button", "within", "tabs", "nth", "2", "mode", "mouse");
        assertEquals(4, tabs());
    }

    @Test
    void theBuiltInPasteItemOfATextFieldIsRejected() throws Exception {
        TestUi.onFx(() -> {
            TextInputControl name = (TextInputControl) Selectors.find("nameField");
            name.setContextMenu(null);
            name.setText("abc");
            name.requestFocus();
        });
        ok("/exec", "op", "contextMenu", "selector", "nameField");
        String paste = FxThread.query(() -> {
            for (javafx.stage.Window w : javafx.stage.Window.getWindows()) {
                if (w instanceof javafx.scene.control.ContextMenu) {
                    return ((javafx.scene.control.ContextMenu) w).getItems().get(4).getText();
                }
            }
            return null;
        });
        assertBlocked(post("/exec", "op", "contextMenuItem", "item", paste));
        assertBlocked(post("/exec", "op", "click", "selector", ".menu-item", "nth", "4", "mode", "mouse"));
        for (int i = 0; i < 8; i++) {
            HttpResponse<String> focused = post("/key", "selector", "nameField", "key", "DOWN");
            assertEquals(200, focused.statusCode(), focused.body());
            boolean onPaste = FxThread.query(() -> SkinNodes.chosenMenuItems(Selectors.find("nameField")).stream()
                    .anyMatch(n -> SkinNodes.menuItem(n) != null && paste.equals(SkinNodes.menuItem(n).getText())));
            if (onPaste) {
                assertBlocked(post("/key", "selector", "nameField", "key", "ENTER"));
                break;
            }
            assertEquals(true, i < 7, "DOWN never reached the paste item");
        }
        assertEquals("abc", TestEndpoint.text("nameField"));
    }

    @Test
    void menuItemsWithAPasteShortcutAreRejected() throws Exception {
        TestUi.onFx(() -> ((MenuBar) Selectors.find("menuBar")).getMenus().get(0).getItems().get(0)
                .setAccelerator(KeyCombination.keyCombination("Shortcut+V")));
        assertBlocked(post("/exec", "op", "menu", "path", "File > Save"));
        assertBlocked(post("/menu", "menu", "File", "item", "Save"));
        assertEquals("", status());
    }

    @Test
    void closingATabWithTheMouseIsRejected() throws Exception {
        assertBlocked(post("/exec", "op", "click", "selector", ".tab-close-button", "within", "tabs", "nth", "2",
                "mode", "mouse"));
        assertBlocked(post("/click", "selector", ".tab-close-button", "within", "tabs", "nth", "2"));
        assertBlocked(post("/exec", "op", "click", "selector", ".tab", "within", "tabs", "nth", "2",
                "button", "MIDDLE", "mode", "mouse"));
        assertBlocked(post("/exec", "op", "drag", "selector", ".tab-close-button", "target", "okButton"));
        double[] close = FxThread.query(() -> {
            Node n = Selectors.find(".tab-close-button", "tabs", "0");
            Bounds b = n.localToScene(n.getBoundsInLocal());
            return new double[]{b.getCenterX(), b.getCenterY()};
        });
        assertBlocked(post("/robotClick", "x", String.valueOf(close[0]), "y", String.valueOf(close[1])));
        assertEquals(5, tabs());
        ok("/exec", "op", "click", "selector", ".tab", "within", "tabs", "nth", "1", "mode", "mouse");
        assertEquals("Advanced", FxThread.query(() ->
                ((TabPane) Selectors.find("tabs")).getSelectionModel().getSelectedItem().getText()));
    }
}
