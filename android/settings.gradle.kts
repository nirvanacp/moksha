pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // GeckoView, Firefox's engine, which an applet can choose for its websites.
        maven("https://maven.mozilla.org/maven2/") {
            content { includeGroup("org.mozilla.geckoview") }
        }
    }
}

rootProject.name = "Moksha"
include(":app", ":client", ":sdk-kotlin", ":sdk-java", ":runtime-api", ":diagnostics", ":runtime", ":provider-embedded", ":browser", ":browser-gecko")
include(":runtime-service")
include(":runtime-ipc", ":provider-shared")
project(":sdk-java").projectDir = file("../sdk/applet/java")
project(":sdk-kotlin").projectDir = file("../sdk/applet/kotlin")
