plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.gradle) apply false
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
            initWith(getByName("debug"))
            applicationIdSuffix = ".dev"
            matchingFallbacks.add("debug")
        }
    }
    sourceSets.getByName("main").java.srcDir("build/generated/moksha/java")
    sourceSets.getByName("main").assets.srcDir("build/generated/moksha/assets")
    sourceSets.getByName("main").assets.srcDir("build/generated/flutter")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
androidComponents.beforeVariants { it.enable = it.buildType == "developer" }
dependencies {
    implementation(project(":moksha"))
    val engine = providers.gradleProperty("mokshaFlutterEngine").get()
    implementation("io.flutter:flutter_embedding_debug:1.0.0-$engine")
    runtimeOnly("io.flutter:arm64_v8a_debug:1.0.0-$engine")
    runtimeOnly("io.flutter:x86_64_debug:1.0.0-$engine")
}
