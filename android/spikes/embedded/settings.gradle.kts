pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    versionCatalogs { create("libs") { from(files("../../gradle/libs.versions.toml")) } }
    repositories { google(); mavenCentral() }
}
rootProject.name = "embedded"
include(":browser")
project(":browser").projectDir = file("../../browser")
