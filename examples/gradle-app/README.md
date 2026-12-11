# Gradle Java agent example

This JavaFX app has no FxPilot code or runtime dependency. Gradle downloads
the released FxPilot JAR into a separate configuration and passes it to the JVM
as a Java agent when running the app.

Use JDK 21 and a desktop display. From this directory:

```sh
./gradlew run
```

On Windows, run `gradlew.bat run` instead. A JavaFX window opens, and the
FxPilot endpoint listens on `127.0.0.1:8765`. The agent uses the default
automatic token and prints the token file's location; see
[Security](../../README.md#security) for how FxPilot clients authenticate.
Close the window to stop the app and the endpoint.
