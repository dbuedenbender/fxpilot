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
import javafx.geometry.Point2D;
import javafx.scene.Node;

/** The point synthetic mouse events aim at: the center of a node, in its scene and on the screen. */
final class NodeCenter {

    final Point2D scene;
    /** Equal to {@link #scene} while the node is in no showing window. */
    final Point2D screen;

    private NodeCenter(Point2D scene, Point2D screen) {
        this.scene = scene;
        this.screen = screen;
    }

    static NodeCenter of(Node node) {
        // the local center, because scaled, rotated and offset nodes have other bounds in the scene
        Bounds b = node.getBoundsInLocal();
        double x = b.getMinX() + b.getWidth() / 2;
        double y = b.getMinY() + b.getHeight() / 2;
        Point2D scene = node.localToScene(x, y);
        Point2D screen = node.localToScreen(x, y);
        return new NodeCenter(scene, screen == null ? scene : screen);
    }
}
