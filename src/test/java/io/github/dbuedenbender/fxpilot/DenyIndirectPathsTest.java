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
import javafx.scene.control.Accordion;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.control.RadioButton;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.List;

import static io.github.dbuedenbender.fxpilot.EndpointHttp.assertError;
import static io.github.dbuedenbender.fxpilot.EndpointHttp.ok;
import static io.github.dbuedenbender.fxpilot.EndpointHttp.post;
import static io.github.dbuedenbender.fxpilot.EndpointHttp.status;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Indirect paths to a denied control: skin nodes, open menus, keys that select a neighbour, dialogs and robot. */
class DenyIndirectPathsTest extends UiTestBase {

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
            extra.setScene(new Scene(root, 300, 300));
            extra.show();
            extra.requestFocus();
        });
    }

    private static HttpResponse<String> key(String selector, String key, String modifiers) throws Exception {
        return post("/key", "selector", selector, "key", key, "modifiers", modifiers);
    }

    private static void focus(String selector) throws Exception {
        TestUi.onFx(() -> Selectors.find(selector).requestFocus());
    }

    private static String selectedTab(String selector) throws Exception {
        return FxThread.query(() -> ((TabPane) Selectors.find(selector)).getSelectionModel().getSelectedItem().getText());
    }

    // ---- menus

    @Test
    void menuWithoutSelectorChecksTheMenuBar() throws Exception {
        deny("#menuBar");
        assertDenied(post("/exec", "op", "menu", "path", "File > Save"));
        assertDenied(post("/exec", "op", "menu", "path", "File"));
        assertDenied(post("/menu", "menu", "File", "item", "Save"));
        assertEquals("", status());
    }

    @Test
    void aDeniedTopLevelMenuIsNotOpened() throws Exception {
        deny("text=Danger");
        assertDenied(post("/menu", "menu", "Danger"));
        ok("/menu", "menu", "File");
    }

    @Test
    void clickingTheSkinNodeOfADeniedContextMenuItemIsDenied() throws Exception {
        deny("text=Wipe");
        ok("/exec", "op", "contextMenu", "selector", "nameField");
        for (String mode : new String[]{"mouse", "fire"}) {
            assertDenied(post("/exec", "op", "click", "selector", ".menu-item", "nth", "1", "mode", mode));
        }
        assertDenied(post("/exec", "op", "drag", "selector", ".menu-item", "target", ".menu-item", "targetNth", "1"));
        assertEquals("", status());
        ok("/exec", "op", "click", "selector", ".menu-item", "nth", "0", "mode", "mouse");
        assertEquals("Shouted", status());
    }

    @Test
    void enterAndSpaceInAnOpenMenuCannotChooseADeniedItem() throws Exception {
        deny("text=Wipe");
        focus("nameField");
        ok("/exec", "op", "contextMenu", "selector", "nameField");
        // whether the first DOWN starts at the first or moves to the second item depends on when the menu got the focus
        ok("/key", "selector", "nameField", "key", "DOWN");
        if (!"Wipe".equals(focusedMenuItem())) {
            ok("/key", "selector", "nameField", "key", "DOWN");
        }
        assertDenied(key("nameField", "ENTER", ""));
        assertDenied(key("nameField", "SPACE", ""));
        assertDenied(key(".context-menu", "ENTER", ""));
        assertEquals("", status());
        ok("/key", "selector", "nameField", "key", "UP");
        TestUi.onFx(() -> ((Button) Selectors.find("deleteAll")).setDefaultButton(false));
        ok("/key", "selector", "nameField", "key", "ENTER");
        assertEquals("Shouted", status());
    }

    private static String focusedMenuItem() throws Exception {
        return FxThread.query(() -> {
            for (Window w : Window.getWindows()) {
                if (w instanceof ContextMenu) {
                    for (MenuItem item : ((ContextMenu) w).getItems()) {
                        if (item.getStyleableNode() == w.getScene().getFocusOwner()) {
                            return item.getText();
                        }
                    }
                }
            }
            return null;
        });
    }

    @Test
    void itemsOfAMenuAreDeniedThroughTheirParentMenuAndOwner() throws Exception {
        MenuItem leaf = new MenuItem("Leaf");
        Menu sub = new Menu("Sub", null, leaf);
        sub.setId("sub");
        Label owner = new Label("owner");
        owner.setId("owner");
        owner.setContextMenu(new ContextMenu(sub));
        showExtra(new VBox(owner));
        TestUi.onFx(() -> owner.getContextMenu().show(owner, 10, 10));
        deny("#owner");
        assertDenied(post("/exec", "op", "contextMenuItem", "item", "Leaf"));
        assertDenied(post("/exec", "op", "click", "selector", ".menu-item", "mode", "mouse"));
        deny("#sub");
        assertDenied(post("/exec", "op", "click", "selector", ".menu-item", "mode", "mouse"));
        assertDenied(post("/exec", "op", "contextMenuItem", "item", "Leaf"));
    }

    @Test
    void itemsOfAnOpenTabContextMenuAreDeniedThroughTheirTab() throws Exception {
        Tab tab = new Tab("One");
        tab.setId("one");
        tab.setContextMenu(new ContextMenu(new MenuItem("Rename")));
        TabPane pane = new TabPane(tab);
        pane.setId("pane");
        showExtra(pane);
        TestUi.onFx(() -> tab.getContextMenu().show(pane.lookup(".tab"), 10, 10));
        deny("#one");
        assertDenied(post("/exec", "op", "contextMenuItem", "item", "Rename"));
        assertDenied(post("/exec", "op", "click", "selector", ".menu-item", "mode", "mouse"));
    }

    @Test
    void clickingADeniedMenuInTheMenuBarIsDenied() throws Exception {
        Menu menu = new Menu("Tools", null, new MenuItem("Any"));
        menu.setId("toolsMenu");
        menu.getStyleClass().add("risky");
        MenuBar bar = new MenuBar(menu);
        bar.setId("extraBar");
        showExtra(new VBox(bar));
        for (String pattern : new String[]{"#toolsMenu", ".risky", "text=Tools", "Menu"}) {
            deny(pattern);
            assertDenied(post("/exec", "op", "click", "selector", ".menu-button", "within", "extraBar", "mode", "mouse"));
        }
        deny("#other");
        ok("/exec", "op", "click", "selector", ".menu-button", "within", "extraBar", "mode", "mouse");
    }

    @Test
    void cellsInThePopupOfADeniedComboBoxAreDenied() throws Exception {
        TestUi.onFx(() -> ((ComboBox<?>) Selectors.find("country")).show());
        deny("#country");
        assertDenied(post("/exec", "op", "click", "selector", "text=CH", "within", ".combo-box-popup",
                "mode", "mouse"));
        deny("#other");
        ok("/exec", "op", "click", "selector", "text=CH", "within", ".combo-box-popup", "mode", "mouse");
    }

    @Test
    void cellsInTheCalendarOfADeniedDatePickerAreDenied() throws Exception {
        TestUi.onFx(() -> ((DatePicker) Selectors.find("date")).show());
        deny("#date");
        assertDenied(post("/exec", "op", "click", "selector", ".day-cell", "nth", "10", "mode", "mouse"));
    }

    @Test
    void typedCharactersCannotFireADeniedAcceleratorWithoutModifiers() throws Exception {
        TestUi.onFx(() -> ((MenuBar) Selectors.find("menuBar")).getMenus().get(1).getItems().get(0)
                .setAccelerator(KeyCombination.keyCombination("X")));
        deny("#wipeItem");
        assertDenied(post("/type", "selector", "nameField", "text", "axe"));
        assertEquals("", status());
        ok("/type", "selector", "nameField", "text", "abc");
        assertEquals("abc", TestEndpoint.text("nameField"));
    }

    // ---- tabs, toggles, accordion

    @Test
    void clickingTheHeaderOfADeniedTabIsDenied() throws Exception {
        TestUi.onFx(() -> ((TabPane) Selectors.find("tabs")).getTabs().get(4).getStyleClass().add("risky"));
        for (String pattern : new String[]{"#lockedTab", "text=Locked", ".risky"}) {
            deny(pattern);
            assertDenied(post("/exec", "op", "click", "selector", ".tab", "within", "tabs", "nth", "4", "mode", "mouse"));
            assertDenied(post("/exec", "op", "click", "selector", ".tab-close-button", "within", "tabs", "nth", "4",
                    "mode", "mouse"));
        }
        assertEquals("General", selectedTab("tabs"));
        ok("/exec", "op", "click", "selector", ".tab", "within", "tabs", "nth", "1", "mode", "mouse");
        assertEquals("Advanced", selectedTab("tabs"));
    }

    @Test
    void keysCannotSelectADeniedTab() throws Exception {
        deny("#lockedTab");
        focus("tabs");
        // Locked is the last tab and General is selected, so going back wraps around to it
        for (String key : new String[]{"LEFT", "UP", "END"}) {
            assertDenied(key("tabs", key, ""));
        }
        assertDenied(key("tabs", "PAGE_UP", "CTRL"));
        assertDenied(key("tabs", "TAB", "CTRL+SHIFT"));
        // the same keys bubble up from the content of the selected tab
        assertDenied(key("generalContent", "LEFT", ""));
        assertDenied(key("generalContent", "PAGE_UP", "CTRL"));
        assertEquals("General", selectedTab("tabs"));

        ok("/key", "selector", "tabs", "key", "RIGHT");
        assertEquals("Advanced", selectedTab("tabs"));
        ok("/key", "selector", "tabs", "key", "TAB", "modifiers", "CTRL");
        ok("/key", "selector", "tabs", "key", "PAGE_DOWN", "modifiers", "CTRL");
        assertEquals("Fixed", selectedTab("tabs"));
        assertDenied(key("tabs", "RIGHT", ""));
        assertDenied(key("tabs", "TAB", "CTRL"));
        ok("/key", "selector", "tabs", "key", "HOME");
        assertEquals("General", selectedTab("tabs"));
    }

    @Test
    void keysThatAControlInTheTabUsesItselfStayAllowed() throws Exception {
        TextField field = new TextField("text");
        field.setId("inTab");
        ListView<String> list = new ListView<>();
        list.setId("listInTab");
        list.getItems().addAll("a", "b");
        Tab locked = new Tab("Locked");
        TabPane pane = new TabPane(new Tab("Open", new VBox(field, list)), locked);
        pane.setId("pane");
        showExtra(pane);
        deny("text=Locked");
        for (String key : new String[]{"LEFT", "RIGHT", "UP", "DOWN", "HOME", "END"}) {
            ok("/key", "selector", "inTab", "key", key);
        }
        ok("/key", "selector", "listInTab", "key", "DOWN");
        assertEquals("Open", selectedTab("pane"));
        assertDenied(key("inTab", "PAGE_DOWN", "CTRL"));
        assertEquals("Open", selectedTab("pane"));
    }

    @Test
    void theOverflowMenuOfATabPaneCannotSelectADeniedTab() throws Exception {
        TabPane pane = new TabPane();
        for (int i = 0; i < 12; i++) {
            pane.getTabs().add(new Tab("Tab number " + i, new Label("content")));
        }
        pane.getTabs().get(3).setId("third");
        pane.setId("many");
        showExtra(pane);
        TestUi.onFx(() -> {
            pane.applyCss();
            pane.layout();
        });
        ok("/exec", "op", "click", "selector", ".tab-down-button", "within", "many", "mode", "mouse");
        assertTrue(FxThread.query(() -> Window.getWindows().stream().anyMatch(ContextMenu.class::isInstance)));
        deny("#third");
        assertDenied(post("/exec", "op", "click", "selector", ".menu-item", "nth", "3", "mode", "mouse"));
        assertDenied(post("/exec", "op", "contextMenuItem", "item", "Tab number 3"));
        ok("/exec", "op", "contextMenuItem", "item", "Tab number 5");
        assertEquals("Tab number 5", selectedTab("many"));
    }

    @Test
    void arrowKeysCannotSelectADeniedToggle() throws Exception {
        ToggleGroup radios = new ToggleGroup();
        RadioButton a = radio("radioA", radios);
        RadioButton off = radio("radioOff", radios);
        off.setDisable(true);
        RadioButton b = radio("radioB", radios);
        RadioButton c = radio("radioC", radios);
        a.setSelected(true);
        ToggleGroup toggles = new ToggleGroup();
        ToggleButton one = new ToggleButton("one");
        one.setId("one");
        ToggleButton two = new ToggleButton("two");
        two.setId("two");
        toggles.getToggles().addAll(one, two);
        showExtra(new VBox(a, off, b, c, one, two));
        deny("#radioB", "#two");
        focus("radioA");
        assertDenied(key("radioA", "DOWN", ""));
        assertDenied(key("radioA", "RIGHT", ""));
        assertDenied(key("one", "RIGHT", ""));
        assertTrue(FxThread.query(a::isSelected));
        assertFalse(FxThread.query(two::isSelected));
        ok("/key", "selector", "radioA", "key", "UP");
        assertTrue(FxThread.query(c::isSelected));
        assertDenied(key("radioC", "LEFT", ""));
        ok("/key", "selector", "radioC", "key", "DOWN");
        assertTrue(FxThread.query(a::isSelected));
    }

    private static RadioButton radio(String id, ToggleGroup group) {
        RadioButton button = new RadioButton(id);
        button.setId(id);
        button.setToggleGroup(group);
        return button;
    }

    @Test
    void aDeniedAccordionPaneIsNotExpanded() throws Exception {
        deny("text=Second");
        assertDenied(post("/exec", "op", "accordion", "selector", "accordion", "pane", "Second"));
        assertDenied(post("/exec", "op", "accordion", "selector", "accordion", "index", "1"));
        focus("text=First");
        assertDenied(key("text=First", "PAGE_DOWN", ""));
        assertDenied(key("text=First", "END", ""));
        assertDenied(key("text=First", "TAB", "CTRL"));
        assertEquals(null, FxThread.query(() -> ((Accordion) Selectors.find("accordion")).getExpandedPane()));
        ok("/exec", "op", "accordion", "selector", "accordion", "pane", "First");
        TitledPane expanded = FxThread.query(() -> ((Accordion) Selectors.find("accordion")).getExpandedPane());
        assertEquals("First", expanded.getText());
    }

    // ---- guarantees documented before

    @Test
    void escapeThatWouldFireADeniedCancelButtonIsDenied() throws Exception {
        Button cancel = new Button("Discard");
        cancel.setId("discard");
        cancel.setCancelButton(true);
        cancel.setOnAction(e -> cancel.setText("discarded"));
        TextField field = new TextField();
        field.setId("extraField");
        showExtra(new VBox(field, cancel));
        deny("#discard");
        assertDenied(key("extraField", "ESCAPE", ""));
        assertEquals("Discard", TestEndpoint.text("discard"));
        deny("#other");
        ok("/key", "selector", "extraField", "key", "ESCAPE");
        assertEquals("discarded", TestEndpoint.text("discard"));
    }

    @Test
    void robotClickOnADeniedNodeOfAnotherWindowAtThatPointIsDenied() throws Exception {
        Button above = new Button("Above");
        above.setId("above");
        above.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
        showExtra(above);
        double[] point = FxThread.query(() -> {
            Window main = Selectors.windows().get(0);
            extra.setX(main.getX() + 50);
            extra.setY(main.getY() + 50);
            Bounds b = above.localToScreen(above.getBoundsInLocal());
            return new double[]{b.getCenterX() - main.getX() - main.getScene().getX(),
                    b.getCenterY() - main.getY() - main.getScene().getY()};
        });
        deny("#above");
        assertDenied(post("/robotClick", "window", "0", "x", String.valueOf(point[0]), "y", String.valueOf(point[1])));
    }

    @Test
    void styleClassAndTypePatternsMatch() throws Exception {
        deny(".danger");
        assertDenied(post("/click", "selector", "deleteAll"));
        ok("/click", "selector", "dupA");
        assertEquals("dupA", status());
        deny("CheckBox");
        assertDenied(post("/check", "selector", "agree", "checked", "true"));
        ok("/click", "selector", "dupB");
        assertEquals("dupB", status());
        deny("MenuItem");
        assertDenied(post("/menu", "menu", "File", "item", "Save"));
    }

    @Test
    void acceleratorsInTabAndColumnContextMenusAreDenied() throws Exception {
        Tab tab = new Tab("One");
        tab.setContextMenu(new ContextMenu(item("tabItem", "Ctrl+J")));
        TableView<String> table = new TableView<>();
        table.setId("menuTable");
        TableColumn<String, String> outer = new TableColumn<>("Outer");
        TableColumn<String, String> inner = new TableColumn<>("Inner");
        inner.setContextMenu(new ContextMenu(item("columnItem", "Ctrl+K")));
        outer.getColumns().add(inner);
        table.getColumns().add(outer);
        showExtra(new VBox(new TabPane(tab), table));
        deny("#tabItem", "#columnItem");
        assertDenied(key("menuTable", "J", "CTRL"));
        assertDenied(key("menuTable", "K", "CTRL"));
        ok("/key", "selector", "menuTable", "key", "L", "modifiers", "CTRL");
    }

    private static MenuItem item(String id, String accelerator) {
        MenuItem item = new MenuItem(id);
        item.setId(id);
        item.setAccelerator(KeyCombination.keyCombination(accelerator));
        return item;
    }

    @Test
    void deniedDialogButtonsAreNotFiredByAcceptAndDismiss() throws Exception {
        Dialog<ButtonType> dialog = FxThread.query(() -> {
            Dialog<ButtonType> d = new Dialog<>();
            d.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
            Node accept = d.getDialogPane().lookupButton(ButtonType.OK);
            accept.setId("dialogOk");
            d.getDialogPane().lookupButton(ButtonType.CANCEL).setId("dialogCancel");
            d.show();
            return d;
        });
        deny("#dialogOk", "#dialogCancel");
        assertDenied(post("/exec", "op", "window", "action", "accept"));
        assertDenied(post("/exec", "op", "window", "action", "dismiss"));
        assertTrue(FxThread.query(dialog::isShowing));
        deny("#dialogOk");
        ok("/exec", "op", "window", "action", "dismiss");
        assertFalse(FxThread.query(dialog::isShowing));
    }

    @Test
    void clickingADeniedTableCellIsDenied() throws Exception {
        TestUi.onFx(() -> {
            for (Node cell : Selectors.find("customers").lookupAll(".table-cell")) {
                cell.getStyleClass().add("risky");
            }
        });
        deny(".risky");
        assertDenied(post("/exec", "op", "tableClick", "selector", "customers", "row", "0", "column", "Name"));
    }
}
