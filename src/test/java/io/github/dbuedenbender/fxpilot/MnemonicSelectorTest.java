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

import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Accordion;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;

import static io.github.dbuedenbender.fxpilot.EndpointHttp.assertError;
import static io.github.dbuedenbender.fxpilot.EndpointHttp.ok;
import static io.github.dbuedenbender.fxpilot.EndpointHttp.post;
import static io.github.dbuedenbender.fxpilot.EndpointHttp.read;
import static io.github.dbuedenbender.fxpilot.EndpointHttp.status;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Captions with a mnemonic are found by the text on the screen; the raw text keeps working and wins. */
class MnemonicSelectorTest extends UiTestBase {

    private void showExtra(Parent root) throws Exception {
        TestUi.onFx(() -> {
            Stage extra = new Stage();
            extra.setScene(new Scene(root, 400, 300));
            extra.show();
        });
    }

    private static Button button(String id, String text) {
        Button b = new Button(text);
        b.setId(id);
        return b;
    }

    private static MenuItem item(String text) {
        MenuItem item = new MenuItem(text);
        item.setOnAction(e -> ((Label) Selectors.find("status")).setText("fired " + text));
        return item;
    }

    private static void assertMatches(int count, String selector) throws Exception {
        String body = read("/matches", "selector", selector);
        assertTrue(body.contains("\"count\":" + count + ","), selector + ": " + body);
    }

    @Test
    void textFindsTheShownCaption() throws Exception {
        assertMatches(1, "text=Purge");
        assertMatches(1, "text=_Purge");
        ok("/click", "selector", "text=Purge");
        assertEquals("Purged", status());
        showExtra(new VBox(button("exit", "E_xit now"), button("file", "my__file")));
        assertMatches(1, "text*=Exit");
        assertMatches(1, "text=my_file");
        assertMatches(0, "text=myfile");
    }

    @Test
    void theRawTextWinsSoOldPlansFindTheSameNode() throws Exception {
        showExtra(new VBox(button("marked", "_Store"), button("plain", "Store")));
        System.setProperty("fxpilot.strictSelectors", "true");
        assertMatches(1, "text=Store");
        assertTrue(ok("/click", "selector", "text=Store").contains("\"id\":\"plain\""));
    }

    @Test
    void typedTextIsNeverReinterpreted() throws Exception {
        TextField field = new TextField("_Typed");
        showExtra(new VBox(field));
        assertMatches(0, "text=Typed");
        assertMatches(1, "text=_Typed");
    }

    @Test
    void menuPathsAcceptTheShownTexts() throws Exception {
        MenuBar bar = new MenuBar(new Menu("_Tools", null, item("_Wipe disk"), item("Wipe disk"),
                new Menu("E_xport", null, item("_PDF"))));
        bar.setId("bar");
        MenuButton more = new MenuButton("More", null, item("_Reset"));
        more.setId("more");
        showExtra(new VBox(bar, more));
        ok("/exec", "op", "menu", "selector", "bar", "path", "Tools > Export > PDF");
        assertEquals("fired _PDF", status());
        ok("/exec", "op", "menu", "selector", "bar", "path", "Tools > Wipe disk");
        assertEquals("fired Wipe disk", status());
        ok("/exec", "op", "menu", "selector", "bar", "path", "_Tools > _Wipe disk");
        assertEquals("fired _Wipe disk", status());
        ok("/menu", "selector", "bar", "menu", "Tools", "item", "Wipe disk");
        assertEquals("fired Wipe disk", status());
        ok("/exec", "op", "menu", "selector", "more", "path", "Reset");
        assertEquals("fired _Reset", status());
        assertError(post("/menu", "selector", "bar", "menu", "Tools", "item", "Nothing"), 404, "ITEM_NOT_FOUND");
    }

    @Test
    void contextMenuItemsAcceptTheShownText() throws Exception {
        Label owner = new Label("owner");
        owner.setContextMenu(new ContextMenu(new Menu("_More", null, item("_Same")), item("Same"), item("_Erase")));
        showExtra(new VBox(owner));
        TestUi.onFx(() -> owner.getContextMenu().show(owner, 10, 10));
        ok("/exec", "op", "contextMenuItem", "item", "Erase");
        assertEquals("fired _Erase", status());
        TestUi.onFx(() -> owner.getContextMenu().show(owner, 10, 10));
        ok("/exec", "op", "contextMenuItem", "item", "Same");
        assertEquals("fired Same", status());
    }

    @Test
    void accordionPanesAcceptTheShownText() throws Exception {
        TitledPane details = new TitledPane("_Details", new Label("d"));
        details.setMnemonicParsing(true);
        Accordion accordion = new Accordion(new TitledPane("Start", new Label("s")), details);
        accordion.setId("panes");
        showExtra(new VBox(accordion));
        ok("/exec", "op", "accordion", "selector", "panes", "pane", "Details");
        assertEquals("_Details", FxThread.query(() -> accordion.getExpandedPane().getText()));
    }

    /** A tab header has no mnemonics: JavaFX draws the underscore, so the title is the shown text already. */
    @Test
    void tabTitlesKeepTheirUnderscore() throws Exception {
        TabPane tabs = new TabPane(new Tab("One"), new Tab("_Two"));
        tabs.setId("extraTabs");
        showExtra(tabs);
        assertEquals("_Two", FxThread.query(() ->
                ((Label) tabs.lookupAll(".tab-label").toArray()[1]).getText()));
        assertEquals(false, FxThread.query(() ->
                ((Label) tabs.lookupAll(".tab-label").toArray()[1]).isMnemonicParsing()));
        assertError(post("/exec", "op", "tab", "selector", "extraTabs", "tab", "Two"), 404, "TAB_NOT_FOUND");
        ok("/exec", "op", "tab", "selector", "extraTabs", "tab", "_Two");
    }
}
