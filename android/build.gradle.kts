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
val toolkitLibraries = mapOf(
    "browser-gecko" to "GeckoView sessions and page extension",
    "browser" to "WebView contexts and browser input",
    "runtime-api" to "Session and renderer interfaces",
    "diagnostics" to "Local diagnostics for Android applets",
    "runtime" to "Applet execution, website sessions and action receipts",
    "provider-embedded" to "Embedded renderer for Standalone applets",
    "provider-shared" to "Shared renderer client for Lite applets",
    "runtime-ipc" to "Binder transport between Lite applets and Moksha",
    "client" to "Session lifecycle and feed delivery",
    "sdk-kotlin" to "Kotlin coroutine bindings for Android applets",
    "sdk-java" to "Java bindings for Android applets",
)
val central = providers.gradleProperty("mokshaCentral").orNull == "true"
val sdkVersion = groovy.json.JsonSlurper().parseText(
    providers.fileContents(layout.projectDirectory.file("../package.json")).asText.get()
).let { (it as Map<*, *>)["version"].toString() }
val exportAndroidSdk = tasks.register("exportAndroidSdk")
val exportEmbeddedSdk = tasks.register("exportEmbeddedSdk")
val exportSharedSdk = tasks.register("exportSharedSdk")
toolkitLibraries.forEach { (module, description) ->
    val library = project(":$module")
    library.group = "computer.nirvana.moksha"
    library.version = sdkVersion
    library.pluginManager.apply("maven-publish")
    library.plugins.withId("com.android.library") {
        library.extensions.configure<com.android.build.api.dsl.LibraryExtension> {
            publishing.singleVariant("release") {
                if (central) {
                    withSourcesJar()
                    if (!module.startsWith("sdk-")) withJavadocJar()
                }
            }
        }
    }
    library.extensions.configure<PublishingExtension> {
        repositories.maven {
            name = "workspace"
            val destination = if (central) "release/maven" else "local/android"
            url = uri(rootProject.layout.projectDirectory.dir("../target/$destination"))
        }
        publications.create<MavenPublication>("sdk") {
            pom {
                name.set("Moksha $module")
                this.description.set(description)
                url.set("https://github.com/nirvanacp/moksha")
                licenses {
                    license {
                        name.set("MIT License")
                        url.set("https://opensource.org/license/mit")
                    }
                }
                developers {
                    developer {
                        id.set("nirvanacp")
                        name.set("Moksha contributors")
                        url.set("https://github.com/nirvanacp")
                    }
                }
                scm {
                    url.set("https://github.com/nirvanacp/moksha")
                    connection.set("scm:git:https://github.com/nirvanacp/moksha.git")
                    developerConnection.set("scm:git:ssh://git@github.com/nirvanacp/moksha.git")
                }
            }
            // The bundled Dokka cannot read sealed JVM 17 interfaces on the client classpath.
            if (central && module.startsWith("sdk-")) {
                val docs = library.layout.buildDirectory.dir("reference")
                val reference = library.tasks.register<Exec>("generateSdkReference") {
                    workingDir(rootProject.projectDir.parentFile)
                    commandLine("node", "tools/release/android-reference.mjs",
                        module.removePrefix("sdk-"), docs.get().asFile.absolutePath)
                    outputs.dir(docs)
                    outputs.upToDateWhen { false }
                }
                artifact(library.tasks.register<Jar>("sdkReferenceJar") {
                    dependsOn(reference)
                    from(docs)
                    archiveClassifier.set("javadoc")
                })
            }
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
