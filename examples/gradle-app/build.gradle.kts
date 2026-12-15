plugins {
    application
    id("org.openjfx.javafxplugin") version "0.1.0"
}

repositories {
    mavenCentral()
}

javafx {
    version = "21.0.6"
    modules("javafx.controls")
}

application {
    mainClass.set("example.Launcher")
}

val fxpilotAgent by configurations.creating

dependencies {
    fxpilotAgent("io.github.dbuedenbender:fxpilot:1.2.0")
}

tasks.named<JavaExec>("run") {
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf("-javaagent:${fxpilotAgent.singleFile}=port=8765")
    })
}
