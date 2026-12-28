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
        // GeckoView, Firefox's engine, which Moksha carries for its own websites and for applets.
        maven("https://maven.mozilla.org/maven2/") {
            content { includeGroup("org.mozilla.geckoview") }
        }
    }
}

rootProject.name = "Moksha"
include(":app", ":client", ":sdk-kotlin", ":sdk-java", ":runtime-api", ":diagnostics", ":runtime", ":provider-embedded", ":browser", ":browser-engine", ":browser-gecko")
include(":runtime-ipc", ":provider-shared")
project(":sdk-java").projectDir = file("../sdk/java")
project(":sdk-kotlin").projectDir = file("../sdk/kotlin")
project(":runtime-api").projectDir = file("../runtime/android/api")
project(":runtime").projectDir = file("../runtime/android/session")
project(":browser").projectDir = file("../runtime/android/browser/webview")
project(":browser-engine").projectDir = file("../runtime/android/browser/engine")
project(":browser-gecko").projectDir = file("../runtime/android/browser/gecko")
project(":runtime-ipc").projectDir = file("../runtime/android/ipc")
project(":client").projectDir = file("../runtime/android/client")
project(":diagnostics").projectDir = file("../runtime/android/diagnostics")
project(":provider-embedded").projectDir = file("../runtime/android/providers/embedded")
project(":provider-shared").projectDir = file("../runtime/android/providers/shared")
project(":app").projectDir = file("../apps/moksha")
