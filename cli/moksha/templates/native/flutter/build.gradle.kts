plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.gradle) apply false
}
val flutterAssets by tasks.registering(Sync::class) {
    from("build/generated/aot") { include("flutter_assets/**") }
    into("build/generated/flutterRelease/assets")
}
val flutterLibraries by tasks.registering(Sync::class) {
    from("build/generated/aot") {
        include("arm64-v8a/app.so", "x86_64/app.so")
        rename("app.so", "libapp.so")
    }
    into("build/generated/flutterRelease/jni")
}
android {
    namespace = "applet.android"
    compileSdk = 37
    defaultConfig {
        applicationId = "__APP__"
        minSdk = 26
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        targetSdk = 37
        manifestPlaceholders["labelSuffix"] = ""
    }
    flavorDimensions += "runtime"
    productFlavors {
        create("standalone") { dimension = "runtime" }
        create("lite") { dimension = "runtime"; applicationIdSuffix = ".lite" }
    }
    sourceSets.maybeCreate("liteDeveloper").assets.srcDir("build/generated/moksha/liteDeveloperAssets")
    sourceSets.maybeCreate("liteRelease").assets.srcDir("build/generated/moksha/liteReleaseAssets")
    buildTypes {
        create("developer") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".dev"
            manifestPlaceholders["labelSuffix"] = " (Dev)"
            matchingFallbacks.add("release")
        }
    }
    sourceSets.getByName("main").java.srcDir("build/generated/moksha/java")
    sourceSets.getByName("main").assets.srcDir("build/generated/moksha/assets")
    sourceSets.getByName("main").assets.srcDir("build/generated/flutterRelease/assets")
    sourceSets.getByName("main").jniLibs.srcDir("build/generated/flutterRelease/jni")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
tasks.named("preBuild") { dependsOn(flutterAssets, flutterLibraries) }
androidComponents.beforeVariants { it.enable = it.buildType in setOf("developer", "release") }
dependencies {
    implementation("computer.nirvana.moksha:diagnostics:__VERSION__")
    add("standaloneRuntimeOnly", "computer.nirvana.moksha:provider-embedded:__VERSION__")
    add("liteRuntimeOnly", "computer.nirvana.moksha:provider-shared:__VERSION__")
    implementation(project(":moksha"))
    val engine = providers.gradleProperty("mokshaFlutterEngine").get()
    implementation("io.flutter:flutter_embedding_release:1.0.0-$engine")
    runtimeOnly("io.flutter:arm64_v8a_release:1.0.0-$engine")
    runtimeOnly("io.flutter:x86_64_release:1.0.0-$engine")
}
