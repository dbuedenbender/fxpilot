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

import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CustomMenuItem;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuButton;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.robot.Robot;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static io.github.dbuedenbender.fxpilot.EndpointHttp.status;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Mouse recording with real press, release and click events: a button fires on release, before the click event. */
class HumanRecorderMouseTest extends RecorderTestBase {

    private static final String OK = "dialogOk";

    /** The OK button of the open alert, with an id because the fixture window has an OK button too. */
    private static Node dialogOk() throws Exception {
        return fx(() -> {
            Node ok = Window.getWindows().stream().map(w -> w.getScene().getRoot())
                    .filter(r -> r instanceof DialogPane).map(r -> ((DialogPane) r).lookupButton(ButtonType.OK))
                    .findFirst().orElseThrow();
            ok.setId("dialogOk");
            return ok;
        });
    }

    private static VBox box(Node... children) {
        VBox box = new VBox(20, children);
        box.setPadding(new Insets(40));
        return box;
    }

    private static Button button(String id, Runnable action) {
        Button button = new Button(id);
        button.setId(id);
        button.setOnAction(e -> action.run());
        return button;
    }

    private static Region region(String id) {
        Region region = new Region();
        region.setId(id);
        region.setMinSize(120, 60);
        region.setMaxSize(120, 60);
        return region;
    }

    @Test
    void aModalAlertAnsweredByMouseRecordsBothClicksInOrder() throws Exception {
        startRecording();
        robotClick("openAlert");
        robotClick(dialogOk());
        assertEquals("alert ok", status());
        assertSteps("fx_click {selector=openAlert}", "fx_click {selector=" + OK + "}");
    }

    @Test
    void theOpeningClickComesBeforeTheStepsInsideTheDialog() throws Exception {
        Alert[] alert = new Alert[1];
        Button inner = button("inner", () -> { });
        showOnly(box(button("open", () -> {
            alert[0] = new Alert(Alert.AlertType.INFORMATION, "", ButtonType.OK);
            alert[0].getDialogPane().setContent(inner);
            alert[0].showAndWait();
        })));
        startRecording();
        robotClick("open");
        robotClick(inner);
        TestUi.onFx(() -> alert[0].close());
        settle();
        assertSteps("fx_click {selector=open}", "fx_click {selector=inner}");
    }

    @Test
    void aButtonThatClosesItsOwnWindowIsRecordedAfterTheTextItSaves() throws Exception {
        Stage[] stage = new Stage[1];
        TextField field = new TextField();
        field.setId("closingField");
        stage[0] = showOnly(box(field, button("saveAndClose", () -> stage[0].close())));
        startRecording();
        robotClick(field);
        robotKeys(KeyCode.A);
        robotClick("saveAndClose");
        assertFalse(fx(() -> stage[0].isShowing()));
        assertSteps("fx_set_text {selector=closingField, text=a, commit=focus}", "fx_click {selector=saveAndClose}");
    }

    @Test
    void aCustomNodeThatClosesItsWindowOnReleaseIsRecorded() throws Exception {
        Stage[] stage = new Stage[1];
        Region tile = region("tile");
        tile.setOnMouseReleased(e -> stage[0].close());
        stage[0] = showOnly(box(tile));
        startRecording();
        robotClick(tile);
        assertFalse(fx(() -> stage[0].isShowing()));
        assertSteps("fx_click {selector=tile, mode=mouse}");
    }

    @Test
    void aPressReleasedOutsideTheButtonIsNoClick() throws Exception {
        AtomicInteger fired = new AtomicInteger();
        Button button = button("armed", fired::incrementAndGet);
        showOnly(box(button, region("empty")));
        startRecording();
        moveTo(button, 0, 0);
        press();
        moveTo(button, 0, 60);
        release();
        assertEquals(0, fired.get());
        assertTrue(steps(stopRecording()).stream().noneMatch(s -> s.startsWith("fx_click")));

        // outside of the window there is no node under the pointer at all
        startRecording();
        moveTo(button, 0, 0);
        press();
        moveTo(button, 0, 900);
        release();
        assertEquals(0, fired.get());
        assertTrue(steps(stopRecording()).stream().noneMatch(s -> s.startsWith("fx_click")));

        // back on the button it is armed again, and fires
        startRecording();
        moveTo(button, 0, 0);
        press();
        moveTo(button, 0, 60);
        moveTo(button, 0, 0);
        release();
        assertEquals(1, fired.get());
        assertSteps("fx_click {selector=armed}");
    }

    @Test
    void aClickWithASmallMouseMovementIsAClickAndNoDrag() throws Exception {
        AtomicInteger fired = new AtomicInteger();
        Button button = button("jitter", fired::incrementAndGet);
        button.setMinSize(120, 60);
        ToggleButton toggle = new ToggleButton("toggle");
        toggle.setId("toggle");
        toggle.setMinSize(120, 60);
        showOnly(box(button, toggle));
        startRecording();
        for (Node node : new Node[]{button, toggle}) {
            moveTo(node, 0, 0);
            press();
            moveTo(node, 8, 8);
            release();
        }
        assertEquals(1, fired.get());
        assertSteps("fx_click {selector=jitter}", "fx_set_checked {selector=toggle, checked=true}");
    }

    @Test
    void aDoubleClickReplaysWithAsManyFiresAsItHad() throws Exception {
        AtomicInteger fired = new AtomicInteger();
        Button button = button("twice", fired::incrementAndGet);
        showOnly(box(button));
        startRecording();
        robotDoubleClick(button);
        assertEquals(2, fired.get());
        assertSteps("fx_click {selector=twice, clicks=2}");
        EndpointHttp.ok("/exec", "op", "click", "selector", "twice", "clicks", "2");
        assertEquals(4, fired.get());
    }

    @Test
    void realTableDoubleClickKeepsSelectionAndCellClick() throws Exception {
        TableView<?> table = (TableView<?>) node("customers");
        AtomicInteger opened = new AtomicInteger();
        TestUi.onFx(() -> table.setOnMouseClicked(e -> opened.addAndGet(e.getClickCount() == 2 ? 1 : 0)));
        Node cell = fx(() -> table.lookupAll(".table-cell").stream()
                .filter(n -> n instanceof TableCell && ((TableCell<?, ?>) n).getIndex() == 1
                        && n.getParent() instanceof TableRow).findFirst().orElseThrow());
        startRecording();
        robotDoubleClick(cell);
        assertEquals(1, opened.get());
        assertSteps("fx_table {selector=customers, action=select, row=Name=Acme}",
                "fx_table {selector=customers, action=click, row=Name=Acme, column=Name, clicks=2}");
    }

    @Test
    void togglesCanvasAndModifierClicksAreRecordedOnce() throws Exception {
        Canvas canvas = new Canvas(100, 60);
        canvas.setId("canvas");
        Button button = button("mod", () -> { });
        ToggleButton toggle = new ToggleButton("toggle");
        toggle.setId("toggle");
        showOnly(box(toggle, canvas, button));
        startRecording();
        robotClick(toggle);
        robotClick(canvas);
        TestUi.onFx(() -> new Robot().keyPress(KeyCode.SHIFT));
        robotClick(button);
        TestUi.onFx(() -> new Robot().keyRelease(KeyCode.SHIFT));
        settle();
        assertSteps("fx_set_checked {selector=toggle, checked=true}",
                "fx_canvas {selector=canvas, action=click, x=50, y=30}",
                "fx_click {selector=mod, modifiers=SHIFT}");
    }

    @Test
    void realMenuClicksAreRecordedOnce() throws Exception {
        CustomMenuItem stay = new CustomMenuItem(new Label("stay here"), false);
        stay.setText("Stay");
        AtomicInteger fired = new AtomicInteger();
        stay.setOnAction(e -> fired.incrementAndGet());
        MenuButton more = new MenuButton("More", null, stay);
        more.setId("more");
        show("Menus", box(more), 1500, 100);
        startRecording();
        MenuBar bar = (MenuBar) node("menuBar");
        robotClick(fx(() -> bar.lookupAll(".menu").iterator().next()));
        robotClick(popupItem(0));
        assertEquals("fx_menu", steps(peek()).get(0).split(" ")[0]);
        robotClick(more);
        robotClick(popupItem(0));
        assertEquals(1, fired.get());
        java.util.Map<String, Object> stopped = stopRecording();
        assertEquals(List.of("fx_click_menu {selector=more, path=Stay}"), steps(stopped), stopped.toString());
    }

    private static java.util.Map<String, Object> peek() throws Exception {
        java.util.Map<String, Object> stopped = stopRecording();
        assertEquals(1, steps(stopped).size(), stopped.toString());
        startRecording();
        return stopped;
    }

    private static Node popupItem(int index) throws Exception {
        return fx(() -> Window.getWindows().stream().filter(w -> w instanceof javafx.stage.PopupWindow)
                .flatMap(w -> w.getScene().getRoot().lookupAll(".menu-item").stream())
                .skip(index).findFirst().orElseThrow());
    }

    @Test
    void aRealDragIsOneDragStep() throws Exception {
        Region source = region("source");
        Region target = region("target");
        showOnly(box(source, target));
        startRecording();
        moveTo(source, 0, 0);
        press();
        moveTo(source, 10, 10);
        moveTo(target, 0, 0);
        release();
        assertSteps("fx_drag {selector=source, target=target}");
    }

    @Test
    void userInputInADialogOpenedByTheEndpointIsRecorded() throws Exception {
        startRecording();
        assertTrue(EndpointHttp.ok("/click", "selector", "openAlert").contains("pending"));
        robotClick(dialogOk());
        assertEquals("alert ok", status());
        // the endpoint's own clicks inside a dialog stay unrecorded
        assertTrue(EndpointHttp.ok("/click", "selector", "openAlert").contains("pending"));
        dialogOk();
        EndpointHttp.ok("/click", "selector", OK);
        settle();
        // mode=mouse sends a click event after the release that opened the dialog; it is not the user's either
        assertTrue(EndpointHttp.ok("/exec", "op", "click", "selector", "openAlert", "mode", "mouse").contains("pending"));
        robotClick(dialogOk());
        assertSteps("fx_click {selector=" + OK + "}", "fx_click {selector=" + OK + "}");
    }
}
