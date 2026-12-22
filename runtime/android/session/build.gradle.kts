import java.util.Properties

plugins { alias(libs.plugins.android.library) }

android {
    namespace = "computer.nirvana.moksha.runtime"
    compileSdk = 37
    ndkVersion = "28.2.13676358"
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }
    buildTypes {
        create("developer") { initWith(getByName("debug")) }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":runtime-api"))
    api(project(":diagnostics"))
    implementation(project(":browser"))
    implementation(libs.coroutines.android)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.savedstate)
    api(libs.androidx.lifecycle.common)
}

// A consumer of the runtime never needs the launcher, its assets or its release configuration.
abstract class BuildHost : DefaultTask() {
    @get:Input abstract val stage: Property<String>
    @get:Input abstract val variant: Property<String>
    @get:Input abstract val node: Property<String>
    @get:Input abstract val cargo: Property<String>
    @get:Input abstract val sdk: Property<String>
    @get:Internal abstract val workspace: DirectoryProperty
    @get:OutputDirectory abstract val libraries: DirectoryProperty
    @get:Inject abstract val execOperations: ExecOperations

    @TaskAction fun buildHost() {
        execOperations.exec {
            workingDir(workspace.get().asFile)
            commandLine(node.get(), "android/tools/build.mjs", "--stage", stage.get(),
                "--variant", variant.get(), "--cargo", cargo.get(), "--sdk", sdk.get())
        }
    }
}

val settings = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
val root = layout.projectDirectory.dir("../../..")
androidComponents.onVariants { variant ->
    for ((kind, module) in listOf("Host" to "session", "Local" to "providers/shared")) {
        tasks.register<BuildHost>("build$kind${variant.name.replaceFirstChar { it.uppercase() }}") {
            stage.set(if (kind == "Host") "native" else "local")
            this.variant.set(variant.name)
            workspace.set(root)
            node.set(settings.getProperty("moksha.node", settings.getProperty("hacklet.node", "node")))
            cargo.set(settings.getProperty("moksha.cargo", settings.getProperty("hacklet.cargo", "cargo")))
            sdk.set(settings.getProperty("sdk.dir") ?: providers.environmentVariable("ANDROID_HOME").orNull
                ?: providers.environmentVariable("ANDROID_SDK_ROOT").orNull ?: "")
            inputs.files(fileTree(root) {
                include("Cargo.toml", "Cargo.lock", "rust-toolchain.toml", "contracts/rust/**", "runtime/host/**", "runtime/servelet/**", "runtime/android/bindings/host/**", "runtime/android/bindings/local/**",
                    "android/tools/build.mjs", "tools/workspace.mjs", "moksha.workspace.json", "contracts/generated/**")
                exclude("**/target/**")
            })
            libraries.set(root.dir("runtime/android/$module/build/generated/moksha/${variant.name}/jniLibs"))
        }
    }
}
