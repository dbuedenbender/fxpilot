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

import javafx.geometry.NodeOrientation;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;

import static io.github.dbuedenbender.fxpilot.EndpointHttp.assertError;
import static io.github.dbuedenbender.fxpilot.EndpointHttp.ok;
import static io.github.dbuedenbender.fxpilot.EndpointHttp.post;
import static io.github.dbuedenbender.fxpilot.EndpointHttp.read;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code label=} with setLabelFor(), and the assignment inferred from the layout where forms leave it out. */
class LabelSelectorTest extends UiTestBase {

    private void show(Parent root) throws Exception {
        TestUi.onFx(() -> {
            Stage extra = new Stage();
            extra.setScene(new Scene(root, 500, 400));
            extra.show();
        });
    }

    private static <T extends Node> T id(String id, T node) {
        node.setId(id);
        return node;
    }

    private static TextField field(String id) {
        return id(id, new TextField());
    }

    /** The fx:id of the only match, "" without a match. */
    private static String found(String selector) throws Exception {
        String body = read("/matches", "selector", selector);
        if (body.contains("\"count\":0,")) {
            return "";
        }
        assertTrue(body.contains("\"count\":1,"), selector + ": " + body);
        return FxThread.query(() -> Selectors.find(selector).getId());
    }

    private static Node at(Node node, double x, double y) {
        node.setLayoutX(x);
        node.setLayoutY(y);
        return node;
    }

    // ---- setLabelFor()

    @Test
    void aLinkedLabelIsFoundWithoutColonAndMnemonic() throws Exception {
        Label street = new Label("_Street:");
        street.setMnemonicParsing(true);
        TextField field = field("street");
        street.setLabelFor(field);
        // the link counts, not the position
        show(new VBox(field, new Button("between"), street));
        for (String selector : new String[]{"label=Street", "label=Street:", "label=_Street:", "label*=Stre"}) {
            assertEquals("street", found(selector), selector);
        }
        assertFalse(read("/matches", "selector", "label=Street").contains("labelInferred"));
        assertEquals("", found("label=treet"));
    }

    @Test
    void aLinkedLabelWinsOverAnInferredOne() throws Exception {
        Label linked = new Label("City:");
        TextField far = field("far");
        linked.setLabelFor(far);
        show(new VBox(new HBox(new Label("City"), field("near")), linked, new Button("x"), far));
        assertEquals("far", found("label=City"));
        // a lock covers both, because both fields can be meant
        DenyList.setDenyPatterns(java.util.List.of("label=City"));
        assertError(post("/setText", "selector", "far", "text", "x"), 403, "NODE_DENIED");
        assertError(post("/setText", "selector", "near", "text", "x"), 403, "NODE_DENIED");
    }

    // ---- inferred

    @Test
    void theFieldNextToTheLabelIsFoundAndMarked() throws Exception {
        show(new VBox(new HBox(5, new Label("Street:"), field("street"), new Label("No."), field("number")),
                new HBox(new Label("Country"), id("land", new ComboBox<String>())),
                new HBox(new Label("Born"), id("born", new DatePicker()))));
        assertEquals("street", found("label=Street"));
        assertEquals("street", found("label=Street:"));
        assertEquals("number", found("label=No."));
        assertEquals("land", found("label=Country"));
        assertEquals("born", found("label*=Bor"));
        assertTrue(read("/matches", "selector", "label=Street").contains("\"labelInferred\":true"));
        assertTrue(read("/node", "selector", "label=Street").contains("\"labelInferred\":true"));
        String done = ok("/setText", "selector", "label=Street", "text", "Main St");
        assertTrue(done.contains("\"labelInferred\":true") && done.contains("setLabelFor"), done);
        assertEquals("Main St", TestEndpoint.text("street"));
        assertFalse(ok("/setText", "selector", "street", "text", "x").contains("labelInferred"));
    }

    @Test
    void keysAndDragsReportAnInferredFieldToo() throws Exception {
        show(new VBox(new HBox(new Label("Street"), field("street")), new HBox(new Label("City"), field("city"))));
        String key = ok("/key", "selector", "label=Street", "key", "HOME");
        assertTrue(key.contains("\"labelInferred\":true") && key.contains("setLabelFor"), key);
        String drag = ok("/exec", "op", "drag", "selector", "street", "target", "label=City");
        assertTrue(drag.contains("\"targetLabelInferred\":true"), drag);
        assertFalse(drag.contains("\"labelInferred\""), drag);
    }

    @Test
    void inAGridTheRowDecidesThenTheCellBelow() throws Exception {
        GridPane grid = new GridPane();
        grid.setHgap(150);
        grid.addRow(0, new Label("Street"), field("street"));
        grid.addRow(1, new Label("City"), field("city"));
        grid.addRow(2, new Label("From"), new Label("To"));
        grid.addRow(3, field("from"), field("to"));
        grid.add(new Label("Alone"), 0, 5);
        grid.add(field("farAway"), 3, 5);
        show(grid);
        assertEquals("street", found("label=Street"));
        assertEquals("city", found("label=City"));
        assertEquals("from", found("label=From"));
        assertEquals("to", found("label=To"));
        assertEquals("", found("label=Alone"));
    }

    @Test
    void theFieldBelowIsUsedInAColumn() throws Exception {
        show(new VBox(4, new Label("Surname"), field("surname"), new Label("Street"), field("street"),
                new Label("Section"), new Label("Mail"), field("mail")));
        assertEquals("surname", found("label=Surname"));
        // the name field above is as close, but a label stands before its field
        assertEquals("street", found("label=Street"));
        assertEquals("mail", found("label=Mail"));
        assertEquals("", found("label=Section"));
    }

    @Test
    void rightToLeftFormsAreMirrored() throws Exception {
        HBox row = new HBox(5, new Label("Street"), field("street"), new Label("City"), field("city"));
        row.setNodeOrientation(NodeOrientation.RIGHT_TO_LEFT);
        GridPane grid = new GridPane();
        grid.setNodeOrientation(NodeOrientation.RIGHT_TO_LEFT);
        grid.addRow(0, new Label("Zip"), field("zip"), new Label("Land"), field("land"));
        show(new VBox(row, grid));
        assertTrue(FxThread.query(() -> x("street") > x("city")), "the form is drawn from right to left");
        assertEquals("street", found("label=Street"));
        assertEquals("city", found("label=City"));
        assertEquals("zip", found("label=Zip"));
        assertEquals("land", found("label=Land"));
    }

    private static double x(String selector) {
        Node node = Selectors.find(selector);
        return node.localToScene(node.getLayoutBounds()).getMinX();
    }

    @Test
    void doubtMeansNoMatch() throws Exception {
        TextField hidden = field("hidden");
        hidden.setVisible(false);
        TextField owned = field("owned");
        Label owner = new Label("Owner");
        owner.setLabelFor(owned);
        show(new VBox(80,
                // too far away
                new Pane(at(new Label("Far"), 0, 0), at(field("far"), 300, 0)),
                // two fields on top of each other
                new Pane(at(new Label("Twice"), 0, 0), at(field("one"), 60, 0), at(field("two"), 62, 0)),
                // something else comes first
                new HBox(new Label("Blocked"), new Button("..."), field("blocked")),
                new HBox(new Label("Gone"), hidden),
                // the field belongs to another label
                new HBox(new Label("Free"), owned, owner),
                // another container
                new HBox(new Label("Nested"), new HBox(field("nested")))));
        for (String text : new String[]{"Far", "Twice", "Blocked", "Gone", "Free", "Nested"}) {
            assertEquals("", found("label=" + text), text);
        }
    }

    @Test
    void aFieldThatTwoLabelsClaimBelongsToTheOneBesideIt() throws Exception {
        show(new VBox(60,
                new Pane(at(new Label("A very long title"), 0, 0), at(new Label("Zip"), 0, 22), at(field("zip"), 60, 22)),
                new Pane(at(new Label("Upper"), 0, 0), at(new Label("Lower"), 0, 6), at(field("both"), 60, 0))));
        assertEquals("zip", found("label=Zip"));
        assertEquals("", found("label*=long title"));
        assertEquals("", found("label=Upper"));
        assertEquals("", found("label=Lower"));
    }

    @Test
    void strictSelectorsDoNotGuess() throws Exception {
        show(new HBox(new Label("Street"), field("street")));
        System.setProperty("fxpilot.strictSelectors", "true");
        assertEquals("", found("label=Street"));
        assertError(post("/setText", "selector", "label=Street", "text", "x"), 404, "NODE_NOT_FOUND");
        assertEquals("nameField", found("label=Name"));
    }

    // ---- locks

    @Test
    void aLockUsesTheSameAssignment() throws Exception {
        TextField tabbed = field("tabbed");
        TabPane tabs = new TabPane(new Tab("First", new Label("x")),
                new Tab("Second", new HBox(new Label("Pin:"), tabbed)));
        show(new VBox(new HBox(new Label("Street:"), field("street")), field("free"), tabs));
        DenyList.setDenyPatterns(java.util.List.of("label=Street", "label*=Pin"));
        // strict selectors guess nothing, but a lock must not depend on that
        for (String strict : new String[]{"false", "true"}) {
            System.setProperty("fxpilot.strictSelectors", strict);
            assertError(post("/setText", "selector", "street", "text", "x"), 403, "NODE_DENIED");
            // the field of a tab that is not selected can be set too
            assertError(post("/setText", "selector", "tabbed", "text", "x"), 403, "NODE_DENIED");
            ok("/setText", "selector", "free", "text", "x");
        }
    }

    @Test
    void theHumanRecorderDoesNotStoreAGuess() throws Exception {
        TextField plain = new TextField();
        show(new HBox(new Label("Street"), plain));
        String selector = FxThread.query(() -> RecorderSelector.resolve(plain));
        assertTrue(selector.startsWith("ref="), selector);
    }
}
