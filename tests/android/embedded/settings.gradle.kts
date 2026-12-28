pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    versionCatalogs { create("libs") { from(files("../../../android/gradle/libs.versions.toml")) } }
    repositories { google(); mavenCentral(); }
}
rootProject.name = "embedded"
include(":browser")
project(":browser").projectDir = file("../../../runtime/android/browser/webview")
