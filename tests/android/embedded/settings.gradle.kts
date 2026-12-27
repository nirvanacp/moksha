pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    versionCatalogs { create("libs") { from(files("../../../android/gradle/libs.versions.toml")) } }
    repositories { google(); mavenCentral(); maven("https://maven.mozilla.org/maven2/") { content { includeGroup("org.mozilla.geckoview") } } }
}
rootProject.name = "embedded"
include(":browser", ":browser-gecko")
project(":browser-gecko").projectDir = file("../../../runtime/android/browser/gecko")
project(":browser").projectDir = file("../../../runtime/android/browser/webview")
