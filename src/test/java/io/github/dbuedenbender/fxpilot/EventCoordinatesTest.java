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

import javafx.event.EventType;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.input.ContextMenuEvent;
import javafx.scene.input.GestureEvent;
import javafx.scene.input.InputEvent;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.Pane;
import javafx.scene.shape.Rectangle;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static io.github.dbuedenbender.fxpilot.EndpointHttp.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Coordinates of synthetic mouse, scroll and context-menu events: the local position is the center of the node, and
 * scene and screen positions belong to the window the event is delivered in.
 */
class EventCoordinatesTest extends UiTestBase {

    private static final double DELTA = 0.01;

    private Stage left;
    private Stage right;
    private final List<Seen> seen = new ArrayList<>();

    /** One event as a handler sees it. */
    private static final class Seen {
        final EventType<?> type;
        final Node node;
        final Point2D local;
        final Point2D scene;
        final Point2D screen;

        Seen(EventType<?> type, Node node, Point2D local, Point2D scene, Point2D screen) {
            this.type = type;
            this.node = node;
            this.local = local;
            this.scene = scene;
            this.screen = screen;
        }
    }

    @BeforeEach
    void showWindows() throws Exception {
        TestUi.onFx(() -> {
            // local bounds that start at 0/0, at an offset, and with a scale and a rotation on top
            Rectangle plain = rectangle("plain", 0, 0);
            Rectangle offset = rectangle("offset", 60, 20);
            Rectangle scaled = rectangle("scaled", 0, 0);
            scaled.relocate(200, 40);
            scaled.setScaleX(2);
            scaled.setScaleY(3);
            Rectangle rotated = rectangle("rotated", 30, 10);
            rotated.relocate(60, 150);
            rotated.setRotate(30);
            left = stage(150, 120, plain, offset, scaled, rotated);
            Rectangle other = rectangle("other", 25, 35);
            right = stage(700, 300, other);
        });
    }

    @AfterEach
    void closeWindows() throws Exception {
        TestUi.onFx(() -> {
            left.close();
            right.close();
        });
    }

    private Rectangle rectangle(String id, double x, double y) {
        Rectangle r = new Rectangle(x, y, 40, 20);
        r.setId(id);
        r.addEventHandler(InputEvent.ANY, e -> {
            if (e instanceof MouseEvent) {
                MouseEvent m = (MouseEvent) e;
                add(m.getEventType(), r, m.getX(), m.getY(), m.getSceneX(), m.getSceneY(), m.getScreenX(), m.getScreenY());
            } else if (e instanceof ScrollEvent) {
                GestureEvent g = (GestureEvent) e;
                add(g.getEventType(), r, g.getX(), g.getY(), g.getSceneX(), g.getSceneY(), g.getScreenX(), g.getScreenY());
            } else if (e instanceof ContextMenuEvent) {
                ContextMenuEvent c = (ContextMenuEvent) e;
                add(c.getEventType(), r, c.getX(), c.getY(), c.getSceneX(), c.getSceneY(), c.getScreenX(), c.getScreenY());
            }
        });
        return r;
    }

    private void add(EventType<?> type, Node node, double x, double y, double sceneX, double sceneY, double screenX,
            double screenY) {
        seen.add(new Seen(type, node, new Point2D(x, y), new Point2D(sceneX, sceneY), new Point2D(screenX, screenY)));
    }

    private static Stage stage(double x, double y, Node... nodes) {
        Stage stage = new Stage();
        stage.setScene(new Scene(new Pane(nodes), 400, 260));
        stage.setX(x);
        stage.setY(y);
        stage.show();
        return stage;
    }

    private static void assertPoint(Point2D expected, Point2D actual, String what) {
        assertEquals(expected.getX(), actual.getX(), DELTA, what + " x");
        assertEquals(expected.getY(), actual.getY(), DELTA, what + " y");
    }

    private static void assertCenter(Seen e) {
        String what = e.node.getId() + " " + e.type;
        Bounds b = e.node.getBoundsInLocal();
        Point2D center = new Point2D((b.getMinX() + b.getMaxX()) / 2, (b.getMinY() + b.getMaxY()) / 2);
        assertPoint(center, e.local, what + " local");
        assertPoint(e.node.localToScene(center), e.scene, what + " scene");
        assertPoint(e.node.localToScreen(center), e.screen, what + " screen");
    }

    private void assertAllAtTheCenter() throws Exception {
        TestUi.onFx(() -> {
            assertFalse(seen.isEmpty());
            seen.forEach(EventCoordinatesTest::assertCenter);
            seen.clear();
        });
    }

    @Test
    void clicksHitTheCenterOfTransformedNodes() throws Exception {
        for (String id : new String[]{"plain", "offset", "scaled", "rotated"}) {
            ok("/click", "selector", id);
            assertAllAtTheCenter();
        }
    }

    @Test
    void hoverHitsTheCenterOfTransformedNodes() throws Exception {
        for (String id : new String[]{"plain", "offset", "scaled", "rotated"}) {
            ok("/hover", "selector", id);
            assertAllAtTheCenter();
        }
    }

    @Test
    void wheelHitsTheCenterOfTransformedNodes() throws Exception {
        for (String id : new String[]{"plain", "offset", "scaled", "rotated"}) {
            ok("/exec", "op", "wheel", "selector", id, "deltaY", "40");
            assertAllAtTheCenter();
        }
    }

    @Test
    void contextMenuRequestsHitTheCenterOfTransformedNodes() throws Exception {
        for (String id : new String[]{"plain", "offset", "scaled", "rotated"}) {
            ok("/exec", "op", "contextMenu", "selector", id);
            assertAllAtTheCenter();
        }
    }

    @Test
    void dragWithinAWindowReportsScreenCoordinates() throws Exception {
        ok("/exec", "op", "drag", "selector", "offset", "target", "rotated", "steps", "4");
        assertDrag("offset", left, "rotated", left);
    }

    @Test
    void dragBetweenWindowsUsesTheSceneOfTheReceivingNode() throws Exception {
        ok("/exec", "op", "drag", "selector", "scaled", "target", "other", "steps", "4");
        assertDrag("scaled", left, "other", right);
    }

    private void assertDrag(String from, Stage source, String to, Stage target) throws Exception {
        TestUi.onFx(() -> {
            Point2D start = null;
            Point2D end = null;
            List<Point2D> dragged = new ArrayList<>();
            for (Seen e : seen) {
                Stage stage = e.node.getId().equals(from) ? source : target;
                Point2D origin = new Point2D(stage.getX() + stage.getScene().getX(), stage.getY() + stage.getScene().getY());
                assertPoint(origin, e.screen.subtract(e.scene), e.node.getId() + " " + e.type + " window origin");
                if (e.type == MouseEvent.MOUSE_PRESSED || e.type == MouseEvent.DRAG_DETECTED) {
                    assertEquals(from, e.node.getId());
                    assertCenter(e);
                    start = e.screen;
                } else if (e.type == MouseEvent.MOUSE_RELEASED) {
                    assertEquals(to, e.node.getId());
                    assertCenter(e);
                    end = e.screen;
                } else if (e.type == MouseEvent.MOUSE_DRAGGED) {
                    dragged.add(e.screen);
                }
            }
            assertEquals(4, dragged.size());
            for (int i = 0; i < 4; i++) {
                assertPoint(start.add(end.subtract(start).multiply((i + 1) / 4.0)), dragged.get(i), "step " + i);
            }
        });
    }
}
