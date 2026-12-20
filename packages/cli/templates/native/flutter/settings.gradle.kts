pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
val home = file(providers.environmentVariable("MOKSHA_HOME").get())
dependencyResolutionManagement {
    repositories {
        exclusiveContent {
            forRepository { maven { url = home.resolve("target/local/android").toURI() } }
            filter { includeGroup("computer.nirvana.moksha") }
        }
        maven("https://storage.googleapis.com/download.flutter.io") { content { includeGroup("io.flutter") } }
        google()
        mavenCentral()
    }
    versionCatalogs { create("libs") { from(files(home.resolve("android/gradle/libs.versions.toml"))) } }
}
rootProject.name = "applet"
include(":moksha")
project(":moksha").projectDir = file("vendor/moksha/android")
