pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
val home = file(".moksha/sdk")
dependencyResolutionManagement {
    repositories {
        if (home.resolve("android").isDirectory) exclusiveContent {
            forRepository { maven { url = home.resolve("android").toURI() } }
            filter { includeGroup("computer.nirvana.moksha") }
        }
        maven("https://storage.googleapis.com/download.flutter.io") { content { includeGroup("io.flutter") } }
        google()
        mavenCentral()
    }
    versionCatalogs { create("libs") { from(files(home.resolve("libs.versions.toml"))) } }
}
rootProject.name = "applet"
include(":moksha")
project(":moksha").projectDir = file("vendor/moksha/android")
