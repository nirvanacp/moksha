pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    versionCatalogs { create("libs") { from(files("../../../android/gradle/libs.versions.toml")) } }
    repositories { google(); mavenCentral() }
}
rootProject.name = "provider-probe"
include(":client", ":service")
