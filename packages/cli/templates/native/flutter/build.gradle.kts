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
        targetSdk = 37
    }
    buildTypes {
        create("developer") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".dev"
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
androidComponents.beforeVariants { it.enable = it.buildType == "developer" }
dependencies {
    implementation("computer.nirvana.moksha:diagnostics:__VERSION__")
    runtimeOnly("computer.nirvana.moksha:provider-embedded:__VERSION__")
    implementation(project(":moksha"))
    val engine = providers.gradleProperty("mokshaFlutterEngine").get()
    implementation("io.flutter:flutter_embedding_release:1.0.0-$engine")
    runtimeOnly("io.flutter:arm64_v8a_release:1.0.0-$engine")
    runtimeOnly("io.flutter:x86_64_release:1.0.0-$engine")
}
