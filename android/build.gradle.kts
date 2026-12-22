// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.compose) apply false
    // Align the compiler used by built-in Kotlin with the shell dependency graph.
    alias(libs.plugins.kotlin.gradle) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
}

// Export Android libraries into this checkout only. Toolkit applications use
// their own Android plugin, wrapper and Kotlin compiler.
val toolkitLibraries = listOf("browser", "runtime-api", "diagnostics", "runtime", "provider-embedded", "provider-shared", "runtime-ipc", "client", "sdk-kotlin", "sdk-java")
val sdkVersion = groovy.json.JsonSlurper().parseText(
    providers.fileContents(layout.projectDirectory.file("../package.json")).asText.get()
).let { (it as Map<*, *>)["version"].toString() }
val exportAndroidSdk = tasks.register("exportAndroidSdk")
val exportEmbeddedSdk = tasks.register("exportEmbeddedSdk")
val exportSharedSdk = tasks.register("exportSharedSdk")
toolkitLibraries.forEach { module ->
    val library = project(":$module")
    library.group = "computer.nirvana.moksha"
    library.version = sdkVersion
    library.pluginManager.apply("maven-publish")
    library.plugins.withId("com.android.library") {
        library.extensions.configure<com.android.build.api.dsl.LibraryExtension> {
            publishing.singleVariant("release")
        }
    }
    library.extensions.configure<PublishingExtension> {
        repositories.maven {
            name = "workspace"
            url = uri(rootProject.layout.projectDirectory.dir("../target/local/android"))
        }
        publications.create<MavenPublication>("sdk") {
            val publication = this
            library.components.all {
                if (name == "release") publication.from(this)
            }
        }
    }
    val publish = ":$module:publishSdkPublicationToWorkspaceRepository"
    exportAndroidSdk.configure { dependsOn(publish) }
    if (module !in listOf("provider-shared", "runtime-ipc")) exportEmbeddedSdk.configure { dependsOn(publish) }
    if (module != "provider-embedded") exportSharedSdk.configure { dependsOn(publish) }
}
