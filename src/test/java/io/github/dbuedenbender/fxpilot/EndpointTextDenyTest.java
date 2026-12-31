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

import javafx.scene.control.Button;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import org.junit.jupiter.api.Test;

import static io.github.dbuedenbender.fxpilot.EndpointHttp.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** A text input that {@code fxpilot.deny} rejects must leave the field as it was. #deleteAll is the default button. */
class EndpointTextDenyTest extends UiTestBase {

    @Override
    void configure() {
        System.setProperty("fxpilot.deny", "#deleteAll,#wipeKey,#tabKey,#pickLookup");
    }

    private static void addMenuItem(String id, KeyCode accelerator) throws Exception {
        TestUi.onFx(() -> {
            MenuItem item = new MenuItem(id);
            item.setId(id);
            item.setAccelerator(new KeyCodeCombination(accelerator));
            item.setOnAction(e -> field().setText("fired " + id));
            Menu menu = ((MenuBar) Selectors.find("menuBar")).getMenus().get(0);
            menu.getItems().add(item);
        });
    }

    private static void prepareField() throws Exception {
        TestUi.onFx(() -> {
            field().setText("old");
            Selectors.find("nextField").requestFocus();
        });
    }

    private static TextField field() {
        return (TextField) Selectors.find("commitField");
    }

    private static void assertUntouched() throws Exception {
        assertEquals("old", FxThread.query(() -> field().getText()));
        assertEquals("nextField", FxThread.query(() -> field().getScene().getFocusOwner().getId()),
                "a rejected input does not move the focus either");
        assertEquals("", status());
    }

    @Test
    void aDeniedDefaultButtonRejectsTheTextBeforeItIsWritten() throws Exception {
        prepareField();
        assertError(post("/setText", "selector", "commitField", "text", "NEW", "commit", "enter"), 403, Codes.NODE_DENIED);
        assertUntouched();
        assertError(post("/setText", "selector", "commitField", "text", "NEW", "commit", "enter", "typed", "true"),
                403, Codes.NODE_DENIED);
        assertUntouched();
        assertError(post("/type", "selector", "commitField", "text", "abc", "commit", "enter"), 403, Codes.NODE_DENIED);
        assertUntouched();
    }

    @Test
    void aDeniedAcceleratorRejectsTypedTextBeforeTheFieldIsCleared() throws Exception {
        addMenuItem("wipeKey", KeyCode.X);
        prepareField();
        assertError(post("/setText", "selector", "commitField", "text", "axb", "typed", "true"), 403, Codes.NODE_DENIED);
        assertUntouched();
        assertError(post("/type", "selector", "commitField", "text", "axb"), 403, Codes.NODE_DENIED);
        assertUntouched();
    }

    @Test
    void aDeniedTabAcceleratorRejectsCommitTabAndTheFallbackOfCommitFocus() throws Exception {
        addMenuItem("tabKey", KeyCode.TAB);
        prepareField();
        for (String commit : new String[]{"tab", "focus"}) {
            assertError(post("/setText", "selector", "commitField", "text", "NEW", "commit", commit), 403, Codes.NODE_DENIED);
            assertUntouched();
            assertError(post("/type", "selector", "commitField", "text", "NEW", "commit", commit), 403, Codes.NODE_DENIED);
            assertUntouched();
        }
    }

    @Test
    void aTextTooLongToTypeLeavesTheField() throws Exception {
        prepareField();
        assertError(post("/setText", "selector", "commitField", "text", "a".repeat(Actions.MAX_TYPED + 1),
                "typed", "true"), 400, Codes.INVALID_VALUE);
        assertUntouched();
    }

    @Test
    void aButtonThatBecomesTheDefaultWhileTypingIsStillDenied() throws Exception {
        prepareField();
        TestUi.onFx(() -> {
            Button delete = (Button) Selectors.find("deleteAll");
            delete.setDefaultButton(false);
            field().textProperty().addListener((obs, was, is) -> delete.setDefaultButton(true));
        });
        assertError(post("/setText", "selector", "commitField", "text", "NEW", "commit", "enter"), 403, Codes.NODE_DENIED);
        assertEquals("", status(), "neither the field's action nor the button may run");
    }

    @Test
    void allowedInputStillCommits() throws Exception {
        TestUi.onFx(() -> ((Button) Selectors.find("deleteAll")).setDefaultButton(false));
        ok("/setText", "selector", "commitField", "text", "one", "commit", "enter");
        assertEquals("committed one", status());
        ok("/setText", "selector", "commitField", "text", "two", "commit", "focus");
        assertEquals("blurred two", status());
    }

    @Test
    void aMalformedButtonIndexDoesNotOpenTheCellEditor() throws Exception {
        assertError(post("/exec", "op", "tableLookup", "selector", "notesTable", "row", "0", "column", "Pick",
                "buttonIndex", "x"), 400, Codes.INVALID_NUMBER);
        assertEquals(null, FxThread.query(() -> ((TableView<?>) Selectors.find("notesTable")).getEditingCell()));
    }
}
