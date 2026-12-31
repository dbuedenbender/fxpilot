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
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static io.github.dbuedenbender.fxpilot.EndpointHttp.assertError;
import static io.github.dbuedenbender.fxpilot.EndpointHttp.ok;
import static io.github.dbuedenbender.fxpilot.EndpointHttp.post;
import static io.github.dbuedenbender.fxpilot.EndpointHttp.read;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every documented form of a {@code fxpilot.deny} pattern locks its target; every other form stops the endpoint. */
class DenyPatternsTest extends UiTestBase {

    /** A subclass an application might use for its risky buttons. */
    static class DangerButton extends Button {
        DangerButton(String text) {
            super(text);
        }
    }

    private int clicks;
    private Stage extra;

    private static void deny(String... patterns) {
        DenyList.setDenyPatterns(List.of(patterns));
    }

    private static void assertDenied(HttpResponse<String> response) {
        assertError(response, 403, "NODE_DENIED");
    }

    private void showExtra(Parent root) throws Exception {
        TestUi.onFx(() -> {
            extra = new Stage();
            extra.setScene(new Scene(root, 400, 300));
            extra.show();
            extra.requestFocus();
        });
    }

    private Button button(String id, Button button) {
        button.setId(id);
        button.setOnAction(e -> clicks++);
        return button;
    }

    private int clicks() throws Exception {
        return FxThread.query(() -> clicks);
    }

    /** The button of the reported case: mnemonic, tooltip, and here also an accessible text and a label. */
    private Button risky() throws Exception {
        Button risky = button("risky", new Button("_Wipe all"));
        risky.setTooltip(new Tooltip("Wipes data"));
        risky.setAccessibleText("Wipe everything");
        Label caption = new Label("Danger _zone");
        caption.setMnemonicParsing(true);
        caption.setLabelFor(risky);
        showExtra(new VBox(new HBox(caption, risky), button("harmless", new Button("Harmless"))));
        return risky;
    }

    // ---- nodes

    @ParameterizedTest
    @ValueSource(strings = {"#risky", "risky", "id=risky", "text=_Wipe all", "text=Wipe all", "text*=Wipe",
            "text*=_Wipe", "text= Wipe all", "tooltip=Wipes data", "tooltip*=data", "accessible=Wipe everything",
            "accessible*=everything", "label=Danger _zone", "label=Danger zone", "label*=zone"})
    void everyFormLocksTheNodeAndNothingElse(String pattern) throws Exception {
        risky();
        deny(pattern);
        assertDenied(post("/click", "selector", "risky"));
        assertDenied(post("/exec", "op", "click", "selector", "risky", "mode", "mouse"));
        assertDenied(post("/key", "selector", "risky", "key", "SPACE"));
        assertEquals(0, clicks());
        ok("/click", "selector", "harmless");
        assertEquals(1, clicks());
    }

    @ParameterizedTest
    @ValueSource(strings = {"role=button", "role= Button", "accessible=button", "accessible*=utto", "Button", ".button"})
    void rolesAndTypesLockEveryNodeOfTheirKind(String pattern) throws Exception {
        risky();
        deny(pattern);
        assertDenied(post("/click", "selector", "risky"));
        assertDenied(post("/click", "selector", "harmless"));
        ok("/setText", "selector", "nameField", "text", "still allowed");
        assertEquals(0, clicks());
    }

    @Test
    void aTypeNameLocksSubclassesToo() throws Exception {
        showExtra(new VBox(button("sub", new DangerButton("Sub")), button("anonymous", new DangerButton("Anon") {
        })));
        for (String pattern : new String[]{"Button", "ButtonBase", "DangerButton"}) {
            deny(pattern);
            assertDenied(post("/click", "selector", "sub"));
            assertDenied(post("/click", "selector", "anonymous"));
        }
        assertEquals(0, clicks());
        deny("CheckBox");
        ok("/click", "selector", "sub");
        assertEquals(1, clicks());
        // PasswordField extends TextField
        deny("TextField");
        assertDenied(post("/setText", "selector", "password", "text", "x"));
    }

    @Test
    void aPatternOnAnAncestorLocksItsContent() throws Exception {
        Button inner = button("inner", new Button("Inner"));
        VBox box = new VBox(inner);
        box.setId("machine.panel");
        box.setAccessibleText("Machine");
        showExtra(new VBox(box, button("outside", new Button("Outside"))));
        for (String pattern : new String[]{"id=machine.panel", "accessible=Machine", "accessible*=Mach"}) {
            deny(pattern);
            assertDenied(post("/click", "selector", "inner"));
            assertEquals(0, clicks());
        }
        ok("/click", "selector", "outside");
    }

    @Test
    void aDoubledUnderscoreIsARealOne() throws Exception {
        Button plain = button("plain", new Button("_Raw"));
        plain.setMnemonicParsing(false);
        showExtra(new VBox(button("file", new Button("my__file")), plain));
        deny("text=my_file");
        assertDenied(post("/click", "selector", "file"));
        // without mnemonic parsing the underscore is part of the caption
        deny("text=Raw");
        ok("/click", "selector", "plain");
        deny("text=_Raw");
        assertDenied(post("/click", "selector", "plain"));
        assertEquals(1, clicks());
    }

    @Test
    void whatSomebodyTypedIsNoCaption() throws Exception {
        ok("/setText", "selector", "nameField", "text", "Wipe all");
        deny("text=Wipe all", "text*=geheim");
        ok("/setText", "selector", "nameField", "text", "next");
        ok("/setText", "selector", "password", "text", "next");
    }

    @Test
    void aMnemonicPatternAlsoStopsTheIndirectWays() throws Exception {
        Button risky = risky();
        TestUi.onFx(() -> risky.setDefaultButton(true));
        double[] center = FxThread.query(() -> {
            Bounds b = risky.localToScene(risky.getBoundsInLocal());
            return new double[]{b.getCenterX(), b.getCenterY()};
        });
        int window = FxThread.query(() -> Selectors.windows().indexOf(extra));
        for (String pattern : new String[]{"text=Wipe all", "tooltip=Wipes data", "label=Danger zone", "id=risky",
                "role=button", "ButtonBase"}) {
            deny(pattern);
            assertDenied(post("/key", "selector", "harmless", "key", "ENTER"));
            assertDenied(post("/robotClick", "window", String.valueOf(window),
                    "x", String.valueOf(center[0]), "y", String.valueOf(center[1])));
            assertDenied(post("/exec", "op", "drag", "selector", "status", "target", "risky"));
            assertDenied(post("/exec", "op", "window", "action", "accept", "window", String.valueOf(window)));
        }
        assertEquals(0, clicks());
    }

    // ---- menu items

    private MenuItem wipe;

    private void showMenu() throws Exception {
        wipe = new CheckMenuItem("_Wipe disk");
        wipe.setId("wipeDisk");
        wipe.setOnAction(e -> clicks++);
        wipe.setAccelerator(KeyCombination.keyCombination("Ctrl+Shift+W"));
        MenuBar bar = new MenuBar(new Menu("_Tools", null, wipe));
        bar.setId("extraBar");
        showExtra(new VBox(bar, button("harmless", new Button("Harmless"))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"wipeDisk", "id=wipeDisk", "text=Wipe disk", "text=_Wipe disk", "text*=disk",
            "text=Tools", "text*=Tool", "MenuItem", "CheckMenuItem", "accessible=CHECK_MENU_ITEM", "role=menu"})
    void menuItemsAreLockedByPathAndAccelerator(String pattern) throws Exception {
        showMenu();
        deny(pattern);
        assertDenied(post("/exec", "op", "menu", "selector", "extraBar", "path", "_Tools > _Wipe disk"));
        assertDenied(post("/menu", "selector", "extraBar", "menu", "_Tools", "item", "_Wipe disk"));
        assertDenied(post("/exec", "op", "hotkey", "selector", "harmless", "keys", "CTRL+SHIFT+W"));
        assertEquals(0, clicks());
    }

    @Test
    void aMenuItemWithoutMnemonicParsingKeepsItsUnderscore() throws Exception {
        showMenu();
        TestUi.onFx(() -> wipe.setMnemonicParsing(false));
        deny("text=Wipe disk");
        ok("/exec", "op", "menu", "selector", "extraBar", "path", "_Tools > _Wipe disk");
        assertEquals(1, clicks());
        deny("text=_Wipe disk");
        assertDenied(post("/exec", "op", "menu", "selector", "extraBar", "path", "_Tools > _Wipe disk"));
    }

    @Test
    void theMenuBarParsesMnemonicsOfAMenuThatTurnsThemOff() throws Exception {
        showMenu();
        TestUi.onFx(() -> wipe.getParentMenu().setMnemonicParsing(false));
        String shown = FxThread.query(() ->
                ((javafx.scene.text.Text) extra.getScene().lookup(".menu-bar .menu .text")).getText());
        assertEquals("Tools", shown);
        deny("text=Tools");
        assertDenied(post("/exec", "op", "menu", "selector", "extraBar", "path", "_Tools > _Wipe disk"));
    }

    @Test
    void contextMenuItemsAreLockedByTheirShownText() throws Exception {
        Label owner = new Label("owner");
        MenuItem item = new MenuItem("_Erase");
        item.setOnAction(e -> clicks++);
        owner.setContextMenu(new ContextMenu(item));
        showExtra(new VBox(owner));
        TestUi.onFx(() -> owner.getContextMenu().show(owner, 10, 10));
        for (String pattern : new String[]{"text=Erase", "text*=Eras", "MenuItem", "accessible=menu_item"}) {
            deny(pattern);
            assertDenied(post("/exec", "op", "contextMenuItem", "item", "_Erase"));
            assertDenied(post("/exec", "op", "click", "selector", ".menu-item", "mode", "mouse"));
        }
        assertEquals(0, clicks());
    }

    // ---- tabs

    @ParameterizedTest
    @ValueSource(strings = {"adminTab", "id=adminTab", "text=_Admin", "text=Admin", "text*=Adm", "tooltip=For admins",
            "tooltip*=admins", "Tab", "accessible=TAB_ITEM", "role=tab"})
    void tabsAreLocked(String pattern) throws Exception {
        Tab admin = new Tab("_Admin", new Label("admin"));
        admin.setId("adminTab");
        admin.setTooltip(new Tooltip("For admins"));
        TabPane pane = new TabPane(new Tab("Start", new Label("start")), admin);
        pane.setId("extraTabs");
        showExtra(pane);
        deny(pattern);
        assertDenied(post("/exec", "op", "tab", "selector", "extraTabs", "tab", "_Admin"));
        assertDenied(post("/select", "selector", "extraTabs", "value", "_Admin"));
        assertDenied(post("/exec", "op", "click", "selector", ".tab", "within", "extraTabs", "nth", "1",
                "mode", "mouse"));
        TestUi.onFx(pane::requestFocus);
        assertDenied(post("/key", "selector", "extraTabs", "key", "END"));
        assertEquals(0, FxThread.query(() -> pane.getSelectionModel().getSelectedIndex()));
    }

    // ---- the caption helper follows JavaFX

    @ParameterizedTest
    @ValueSource(strings = {"_Delete all", "Delete all", "E_xit", "my__file", "Exit_(q) now",
            "x_(", "_(ab)", "_", "end_", "a_b_c", "__", "", "Sa_(ve"})
    void theShownTextIsWhatJavaFxDraws(String raw) throws Exception {
        Button b = new Button(raw);
        b.setMinWidth(300);
        showExtra(new VBox(b));
        String[] texts = FxThread.query(() -> {
            Node drawn = b.lookup(".text");
            return new String[]{drawn == null ? "" : ((javafx.scene.text.Text) drawn).getText(), ShownText.of((Labeled) b)};
        });
        assertEquals(texts[0], texts[1]);
    }

    /** JavaFX 21 throws while it draws these, so they cannot be compared with a button. */
    @Test
    void theShownTextCoversMnemonicsThatJavaFx21CannotDraw() {
        assertEquals("Exit", ShownText.withoutMnemonic("Exit_(q)"));
        assertEquals("a_bc", ShownText.withoutMnemonic("a__b_c"));
        assertEquals("_x", ShownText.withoutMnemonic("___x"));
        assertEquals(null, ShownText.withoutMnemonic(null));
    }

    // ---- start

    @ParameterizedTest
    @ValueSource(strings = {"uid=n12", "ref=VBox[0]/Button[1]", "path=VBox[0]", "text=", "text*= ", "tooltip=", "id=",
            "accessible*=", "label=", "role=", "role=knob", "#", ".", "id=save@1", "Button#deleteAll", "Button.danger",
            "#a.b", ".a.b", "#pane .button", "#pane > Button", ".danger:hover", "VBox Button", "*", "Text=Wipe",
            "text = Wipe", "class=Button", "javafx.scene.control.Button", "\"#deleteAll\"", "Save-button", "#ok,uid=n1"})
    void anInvalidPatternKeepsTheEndpointFromStarting(String patterns) throws Exception {
        FxPilotServer.stop();
        System.setProperty("fxpilot.deny", patterns);
        PrintStream original = System.err;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setErr(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            FxPilotServer.start(0, "none");
        } finally {
            System.setErr(original);
        }
        String message = captured.toString(StandardCharsets.UTF_8);
        String invalid = patterns.substring(patterns.indexOf(',') + 1).trim();
        assertFalse(FxPilotServer.isRunning(), patterns);
        assertTrue(message.contains("fxpilot.deny") && message.contains("'" + invalid + "'"), message);
        // the application itself goes on
        assertEquals("", FxThread.query(() -> ((Label) Selectors.find("status")).getText()));
    }

    @Test
    void anInvalidPatternDoesNotReplaceTheOnesInForce() {
        deny("#okButton");
        assertThrows(IllegalArgumentException.class, () -> deny("#deleteAll", "uid=n1"));
        assertEquals(1, DenyList.size());
    }

    @Test
    void healthReportsTheNumberOfPatternsButNotThePatterns() throws Exception {
        assertTrue(read("/health").contains("\"denyPatterns\":0"));
        FxPilotServer.stop();
        // a pattern without a match is fine, its window may open later
        System.setProperty("fxpilot.deny", " #deleteAll, .danger ,,text=Not there yet,");
        FxPilotServer.start(0, token());
        String health = read("/health");
        assertTrue(health.contains("\"denyPatterns\":3"), health);
        assertFalse(health.contains("deleteAll"), health);
        ok("/setText", "selector", "nameField", "text", "x");
    }

    @Test
    void aPatternLocksAWindowThatOpensLater() throws Exception {
        deny("text=Erase", "label=Target");
        TextField target = new TextField();
        target.setId("target");
        Label label = new Label("Target");
        label.setLabelFor(target);
        showExtra(new VBox(button("erase", new Button("_Erase")), label, target));
        assertDenied(post("/click", "selector", "erase"));
        assertDenied(post("/setText", "selector", "target", "text", "x"));
        assertEquals(0, clicks());
    }
}
