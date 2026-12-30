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
import javafx.event.Event;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.robot.Robot;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Recording helpers that send real input through the glass robot, so press, release and click keep their order. */
abstract class RecorderTestBase extends UiTestBase {

    static void startRecording() throws Exception {
        EndpointHttp.ok("/record/start");
    }

    static Map<String, Object> stopRecording() throws Exception {
        return map(Json.parse(EndpointHttp.ok("/record/stop")));
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object json) {
        return (Map<String, Object>) json;
    }

    /** The recorded steps as "tool {args}", which compares and reads well. */
    static List<String> steps(Map<String, Object> stopped) {
        return ((List<?>) map(stopped.get("plan")).get("steps")).stream()
                .map(s -> map(s).get("tool") + " " + map(s).get("args")).collect(Collectors.toList());
    }

    static void assertSteps(String... expected) throws Exception {
        Map<String, Object> stopped = stopRecording();
        assertEquals(List.of(expected), steps(stopped), Json.write(stopped));
        assertTrue(!stopped.containsKey("skipped"), Json.write(stopped));
    }

    static <T> T fx(Callable<T> task) throws Exception {
        List<T> out = new ArrayList<>();
        TestUi.onFx(() -> {
            try {
                out.add(task.call());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        return out.get(0);
    }

    static Node node(String selector) throws Exception {
        return fx(() -> Selectors.find(selector));
    }

    static Stage show(String title, Parent content, double x, double y) throws Exception {
        Stage stage = fx(() -> {
            Stage s = new Stage();
            s.setTitle(title);
            s.setScene(new Scene(content));
            s.setX(x);
            s.setY(y);
            s.show();
            s.requestFocus();
            return s;
        });
        settle();
        return stage;
    }

    static Stage showOnly(Parent content) throws Exception {
        TestUi.onFx(() -> new ArrayList<>(Window.getWindows()).forEach(Window::hide));
        return show("Recorder", content, 100, 100);
    }

    /** Lets queued native events, their runLater follow-ups and a layout pulse happen. */
    static void settle() throws Exception {
        for (int i = 0; i < 4; i++) {
            TestUi.onFx(() -> { });
            Thread.sleep(20);
        }
    }

    static void moveTo(Node node, double dx, double dy) throws Exception {
        Point2D p = fx(() -> {
            Bounds b = node.localToScreen(node.getBoundsInLocal());
            return new Point2D(b.getCenterX() + dx, b.getCenterY() + dy);
        });
        TestUi.onFx(() -> new Robot().mouseMove(p));
        settle();
    }

    static void press() throws Exception {
        TestUi.onFx(() -> new Robot().mousePress(MouseButton.PRIMARY));
        settle();
    }

    static void release() throws Exception {
        TestUi.onFx(() -> new Robot().mouseRelease(MouseButton.PRIMARY));
        settle();
    }

    static void robotClick(Node node) throws Exception {
        moveTo(node, 0, 0);
        press();
        release();
    }

    static void robotClick(String selector) throws Exception {
        robotClick(node(selector));
    }

    /** Two clicks fast enough for the platform's double-click time. */
    static void robotDoubleClick(Node node) throws Exception {
        moveTo(node, 0, 0);
        TestUi.onFx(() -> {
            Robot robot = new Robot();
            for (int i = 0; i < 2; i++) {
                robot.mousePress(MouseButton.PRIMARY);
                robot.mouseRelease(MouseButton.PRIMARY);
            }
        });
        settle();
    }

    static void robotKeys(KeyCode... chord) throws Exception {
        TestUi.onFx(() -> {
            Robot robot = new Robot();
            for (KeyCode code : chord) {
                robot.keyPress(code);
            }
            for (int i = chord.length - 1; i >= 0; i--) {
                robot.keyRelease(chord[i]);
            }
        });
        settle();
    }

    static KeyEvent keyPressed(KeyCode code, String text, boolean shift, boolean control) {
        return new KeyEvent(KeyEvent.KEY_PRESSED, KeyEvent.CHAR_UNDEFINED, text, code, shift, control, false, false);
    }

    /** Runs a change the way a skin does it, synchronously inside a user's mouse event. */
    static void asUser(Node target, Runnable change) throws Exception {
        TestUi.onFx(() -> {
            Event.fireEvent(target, new MouseEvent(MouseEvent.MOUSE_MOVED, 0, 0, 0, 0, MouseButton.NONE, 0,
                    false, false, false, false, false, false, false, false, false, false, null));
            change.run();
        });
        settle();
    }
}
