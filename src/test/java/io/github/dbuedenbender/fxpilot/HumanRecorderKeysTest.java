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
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TreeTableColumn;
import javafx.scene.control.TreeTableView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.VBox;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Keyboard recording with real key events: text field keys and shortcuts that belong to a menu entry. */
class HumanRecorderKeysTest extends RecorderTestBase {

    private TextField first;
    private TextField second;

    @BeforeEach
    void fields() {
        first = new TextField();
        second = new TextField();
        first.setId("first");
        second.setId("second");
    }

    @Test
    void tabCommitsTheTextAndShiftTabIsAKeyOfItsOwn() throws Exception {
        showOnly(new VBox(first, second));
        TestUi.onFx(first::requestFocus);
        startRecording();
        robotKeys(KeyCode.A);
        robotKeys(KeyCode.TAB);
        robotKeys(KeyCode.B);
        robotKeys(KeyCode.SHIFT, KeyCode.TAB);
        robotKeys(KeyCode.TAB);
        assertSteps("fx_set_text {selector=first, text=a, commit=tab}",
                "fx_set_text {selector=second, text=b, commit=focus}",
                "fx_press_key {key=TAB, modifiers=SHIFT}",
                "fx_press_key {key=TAB}");
    }

    @Test
    void backspaceBelongsToTheTextAndEscapeDropsIt() throws Exception {
        showOnly(new VBox(first, second));
        TestUi.onFx(first::requestFocus);
        startRecording();
        robotKeys(KeyCode.A);
        robotKeys(KeyCode.B);
        robotKeys(KeyCode.BACK_SPACE);
        robotKeys(KeyCode.ENTER);
        robotKeys(KeyCode.C);
        robotKeys(KeyCode.ESCAPE);
        robotKeys(KeyCode.ESCAPE);
        assertSteps("fx_set_text {selector=first, text=a, commit=enter}",
                "fx_press_key {key=ESCAPE}", "fx_press_key {key=ESCAPE}");
    }

    @Test
    void aShortcutOrFunctionKeyInATextFieldCommitsTheTextFirst() throws Exception {
        showOnly(new VBox(first, second));
        TestUi.onFx(first::requestFocus);
        startRecording();
        robotKeys(KeyCode.A);
        robotKeys(KeyCode.CONTROL, KeyCode.S);
        robotKeys(KeyCode.B);
        robotKeys(KeyCode.F5);
        assertSteps("fx_set_text {selector=first, text=a, commit=focus}", "fx_hotkey {keys=CTRL+S}",
                "fx_set_text {selector=first, text=ab, commit=focus}", "fx_press_key {key=F5}");
    }

    @Test
    void anAcceleratorIsRecordedAsTheMenuEntryItFires() throws Exception {
        MenuItem nested = item("Nested", "Ctrl+1");
        MenuItem disabled = item("Disabled", "Ctrl+2");
        disabled.setDisable(true);
        MenuBar bar = new MenuBar(new Menu("File", null, new Menu("Sub", null, nested), disabled));
        bar.setId("bar");
        MenuButton more = new MenuButton("More", null, item("Extra", "Ctrl+3"));
        more.setId("more");
        first.setContextMenu(new ContextMenu(item("Context", "Ctrl+4")));
        showOnly(new VBox(bar, more, first, second));
        TestUi.onFx(second::requestFocus);
        startRecording();
        robotKeys(KeyCode.CONTROL, KeyCode.DIGIT1);
        robotKeys(KeyCode.CONTROL, KeyCode.DIGIT2);
        robotKeys(KeyCode.CONTROL, KeyCode.DIGIT3);
        TestUi.onFx(first::requestFocus);
        robotKeys(KeyCode.CONTROL, KeyCode.DIGIT4);
        assertSteps("fx_menu {selector=bar, path=File > Sub > Nested}", "fx_hotkey {keys=CTRL+DIGIT2}",
                "fx_click_menu {selector=more, path=Extra}", "fx_context_menu {selector=first, item=Context}");
    }

    @Test
    void theShortcutOfAnotherWindowsMenuStaysAHotkey() throws Exception {
        showOnly(new VBox(new MenuBar(new Menu("File", null, item("Save", "Ctrl+S")))));
        show("Second", new VBox(first), 600, 100);
        TestUi.onFx(first::requestFocus);
        startRecording();
        robotKeys(KeyCode.CONTROL, KeyCode.S);
        assertSteps("fx_hotkey {keys=CTRL+S}");
    }

    @Test
    void acceleratorsOfTabAndColumnMenusAreFound() throws Exception {
        Tab tab = new Tab("Tab", new Button("content"));
        tab.setContextMenu(new ContextMenu(item("Close tab", "Ctrl+T")));
        TableColumn<String, String> inner = new TableColumn<>("Inner");
        inner.setContextMenu(new ContextMenu(item("Hide", "Ctrl+H")));
        TableColumn<String, String> outer = new TableColumn<>("Outer");
        outer.getColumns().add(inner);
        TableView<String> table = new TableView<>();
        table.getColumns().add(outer);
        TreeTableColumn<String, String> treeColumn = new TreeTableColumn<>("Tree");
        treeColumn.setContextMenu(new ContextMenu(item("Sort", "Ctrl+R")));
        TreeTableView<String> treeTable = new TreeTableView<>();
        treeTable.getColumns().add(treeColumn);
        Node root = showOnly(new VBox(new TabPane(tab), table, treeTable)).getScene().getRoot();
        TestUi.onFx(() -> {
            assertTrue(matches(root, KeyCode.T));
            assertTrue(matches(root, KeyCode.H));
            assertTrue(matches(root, KeyCode.R));
            assertFalse(matches(root, KeyCode.X));
        });
    }

    @Test
    void keysAreClassifiedAsTextOrSpecial() {
        assertTrue(RecorderKeys.isPlainCharacterKey(KeyCode.SPACE, keyPressed(KeyCode.SPACE, " ", false, false)));
        assertTrue(RecorderKeys.isPlainCharacterKey(KeyCode.NUMPAD1, keyPressed(KeyCode.NUMPAD1, "1", false, false)));
        assertTrue(RecorderKeys.isPlainCharacterKey(KeyCode.COMMA, keyPressed(KeyCode.COMMA, ",", false, false)));
        assertFalse(RecorderKeys.isPlainCharacterKey(KeyCode.COMMA, keyPressed(KeyCode.COMMA, "", false, false)));
        assertFalse(RecorderKeys.isPlainCharacterKey(KeyCode.INSERT, keyPressed(KeyCode.INSERT, "", false, false)));
        for (KeyCode code : new KeyCode[]{KeyCode.F1, KeyCode.HOME, KeyCode.PLAY, KeyCode.DELETE, KeyCode.HELP}) {
            assertTrue(RecorderKeys.isSpecialKey(code), code.name());
        }
        assertEquals(false, RecorderKeys.isSpecialKey(KeyCode.COMMA));
    }

    private static boolean matches(Node root, KeyCode code) {
        return RecorderKeys.matchesMenuAccelerator(root.getScene(), keyPressed(code, "", false, true));
    }

    private static MenuItem item(String text, String accelerator) {
        MenuItem item = new MenuItem(text);
        item.setAccelerator(KeyCombination.keyCombination(accelerator));
        item.setOnAction(e -> { });
        return item;
    }
}
