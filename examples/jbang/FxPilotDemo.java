///usr/bin/env jbang "$0" "$@" ; exit $?
//DESCRIPTION FxPilot demo app "Order Desk" with the FxPilot endpoint on port 8765
//JAVA 11+
//DEPS io.github.dbuedenbender:fxpilot:1.2.0
//DEPS org.openjfx:javafx-base:21.0.6:${os.detected.jfxname}
//DEPS org.openjfx:javafx-graphics:21.0.6:${os.detected.jfxname}
//DEPS org.openjfx:javafx-controls:21.0.6:${os.detected.jfxname}
//SOURCES ../demo-app/src/main/java/io/github/dbuedenbender/fxpilot/demo/ActivityLog.java
//SOURCES ../demo-app/src/main/java/io/github/dbuedenbender/fxpilot/demo/Customer.java
//SOURCES ../demo-app/src/main/java/io/github/dbuedenbender/fxpilot/demo/CustomerView.java
//SOURCES ../demo-app/src/main/java/io/github/dbuedenbender/fxpilot/demo/DashboardView.java
//SOURCES ../demo-app/src/main/java/io/github/dbuedenbender/fxpilot/demo/DemoApp.java
//SOURCES ../demo-app/src/main/java/io/github/dbuedenbender/fxpilot/demo/Launcher.java
//SOURCES ../demo-app/src/main/java/io/github/dbuedenbender/fxpilot/demo/OrderView.java
//SOURCES ../demo-app/src/main/java/io/github/dbuedenbender/fxpilot/demo/SettingsView.java
//SOURCES ../demo-app/src/main/java/io/github/dbuedenbender/fxpilot/demo/Startup.java
//JAVA_OPTIONS -Dfxpilot.port=8765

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

/** Runs the demo app from {@code examples/demo-app} with JBang; see {@code examples/jbang/README.md}. */
public class FxPilotDemo {

    public static void main(String[] args) {
        io.github.dbuedenbender.fxpilot.demo.Launcher.main(args);
    }
}
