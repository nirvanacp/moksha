import java.util.Properties

plugins {
    alias(libs.plugins.compose)
    alias(libs.plugins.android.application)
}

val workspaceRoot = rootProject.layout.projectDirectory.dir("..").asFile
val localSettings = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
// moksha.node and moksha.cargo in android/local.properties; hacklet.node and hacklet.cargo, their names before
// the app was renamed, still work.
fun localSetting(name: String, default: String): String =
    localSettings.getProperty("moksha.$name") ?: localSettings.getProperty("hacklet.$name", default)
val configuredNode = localSetting("node", "node")

// Release signing: each value comes from an environment variable, or else from a Gradle property
// such as one in ~/.gradle/gradle.properties, never from a file in the repository. Without all
// four, release builds stay unsigned.
fun signingValue(environment: String, property: String): String? =
    providers.environmentVariable(environment).orNull?.takeIf { it.isNotBlank() }
        ?: providers.gradleProperty(property).orNull?.takeIf { it.isNotBlank() }
val signingKeystore = signingValue("MOKSHA_KEYSTORE_FILE", "moksha.keystore.file")
val signingKeystorePassword = signingValue("MOKSHA_KEYSTORE_PASSWORD", "moksha.keystore.password")
val signingKeyAlias = signingValue("MOKSHA_KEY_ALIAS", "moksha.key.alias")
val signingKeyPassword = signingValue("MOKSHA_KEY_PASSWORD", "moksha.key.password")
val releaseSigned = listOf(signingKeystore, signingKeystorePassword, signingKeyAlias, signingKeyPassword).all { it != null }

// OAuth application client IDs for "Sign in with a code" (device flow). Each comes from an
// environment variable, a Gradle property or android/local.properties; without one, Moksha signs
// in to that provider with a pasted token only. A client ID is public, never a secret.
fun clientId(environment: String, property: String): String =
    (providers.environmentVariable(environment).orNull?.takeIf { it.isNotBlank() }
        ?: providers.gradleProperty(property).orNull?.takeIf { it.isNotBlank() }
        ?: localSettings.getProperty(property)?.takeIf { it.isNotBlank() }
        ?: "").trim().replace("\\", "").replace("\"", "")
val githubClientId = clientId("MOKSHA_GITHUB_CLIENT_ID", "moksha.githubClientId")
val gitlabClientId = clientId("MOKSHA_GITLAB_CLIENT_ID", "moksha.gitlabClientId")

abstract class MokshaBuild : DefaultTask() {
    @get:Input abstract val variant: Property<String>
    @get:Input abstract val nodeExecutable: Property<String>
    @get:Internal abstract val workspace: DirectoryProperty
    @get:OutputDirectory abstract val assetsDirectory: DirectoryProperty
    /** App drawer entries of bundled applets: their labels, colors and icons. */
    @get:OutputDirectory abstract val resDirectory: DirectoryProperty
    /** The manifest overlay with their aliases. AGP chooses its location. */
    @get:OutputFile abstract val manifestFile: RegularFileProperty
    @get:Inject abstract val execOperations: ExecOperations

    @TaskAction fun generate() {
        val result = try {
            execOperations.exec {
                isIgnoreExitValue = true
                workingDir(workspace.get().asFile)
                commandLine(nodeExecutable.get(), "android/tools/build.mjs", "--stage", "assets", "--variant", variant.get(),
                    "--manifest", manifestFile.get().asFile.absolutePath)
            }
        } catch (error: org.gradle.process.internal.ExecException) {
            throw GradleException("Cannot start Node 24.15.0. Set moksha.node to its absolute executable path in android/local.properties.", error)
        }
        result.assertNormalExitValue()
    }
}

android {
    namespace = "computer.nirvana.moksha"
    // Instrument only the isolated Dev application, including from Android Studio.
    testBuildType = "developer"
    compileSdk = 37
    buildToolsVersion = "36.0.0"
    ndkVersion = "28.2.13676358"
    defaultConfig {
        applicationId = providers.gradleProperty("moksha.applicationId").getOrElse("computer.nirvana.moksha")
        minSdk = 26
        targetSdk = 37
        versionCode = 12
        versionName = "0.10.0"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "GITHUB_CLIENT_ID", "\"$githubClientId\"")
        buildConfigField("String", "GITLAB_CLIENT_ID", "\"$gitlabClientId\"")
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    signingConfigs {
        if (releaseSigned) {
            create("release") {
                storeFile = file(signingKeystore!!)
                storePassword = signingKeystorePassword
                keyAlias = signingKeyAlias
                keyPassword = signingKeyPassword
            }
        }
    }
    buildTypes {
        debug { isMinifyEnabled = false }
        release {
            isMinifyEnabled = false
            if (releaseSigned) signingConfig = signingConfigs.getByName("release")
        }
        // The debuggable build for applet builders: the release's native
        // library under its own applicationId, so it installs beside the release app. It signs
        // with the release key when one is set, and with the debug key otherwise.
        create("developer") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            isDebuggable = true
            matchingFallbacks += "debug"
            if (releaseSigned) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

val mokshaBuild = tasks.register("mokshaBuild") {
    group = "build"
    description = "Build Moksha manager assets for all application variants."
}
androidComponents {
    onVariants(selector().all()) { variant ->
        val suffix = variant.name.replaceFirstChar { it.uppercase() }
        val producer = tasks.register<MokshaBuild>("mokshaBuild$suffix") {
            group = "build"
            this.variant.set(variant.name)
            nodeExecutable.set(configuredNode)
            workspace.set(workspaceRoot)
            inputs.files(fileTree(workspaceRoot) {
                include(".nvmrc", "tools/**", "android/tools/**", "moksha.workspace.json")
                exclude("**/node_modules/**", "**/target/**")
            })
            inputs.files(fileTree(workspaceRoot) {
                include("contracts/**", "sdk/**", "cli/**", "package.json", "package-lock.json", "tsconfig.base.json")
                exclude("**/node_modules/**", "**/dist/**", "**/build/**")
            })
            assetsDirectory.set(layout.buildDirectory.dir("generated/moksha/${variant.name}/assets"))
            resDirectory.set(layout.buildDirectory.dir("generated/moksha/${variant.name}/res"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(producer, MokshaBuild::assetsDirectory)
        variant.sources.res?.addGeneratedSourceDirectory(producer, MokshaBuild::resDirectory)
        variant.sources.manifests.addGeneratedManifestFile(producer, MokshaBuild::manifestFile)
        mokshaBuild.configure { dependsOn(producer) }
    }
}

dependencies {
    implementation(libs.androidx.activity)
    implementation(libs.compose.foundation)
    implementation(project(":browser"))
    implementation(project(":runtime"))
    implementation(project(":runtime-ipc"))
    implementation(project(":runtime-api"))
    implementation(libs.androidx.core)
    implementation(libs.androidx.webkit)
    implementation(project(":browser-gecko"))
    implementation(libs.material)
    implementation(libs.androidx.work.runtime)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}

for (variant in listOf("debug", "developer", "release")) {
    val suffix = variant.replaceFirstChar { it.uppercase() }
    android.sourceSets.getByName(variant).jniLibs.srcDir("../../runtime/android/session/build/generated/moksha/$variant/jniLibs")
    tasks.matching { it.name == "merge${suffix}JniLibFolders" }.configureEach {
        dependsOn(":runtime:buildHost$suffix")
    }
}
