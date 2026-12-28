plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.gradle) apply false
}

android {
    namespace = "computer.nirvana.moksha.probe.embedded"
    compileSdk = 37
    sourceSets.getByName("main").kotlin.srcDir("../../../contracts/generated/android")
    sourceSets.getByName("main").kotlin.srcDir("../../../runtime/android/api/src/main/kotlin")
    sourceSets.getByName("main").kotlin.srcDir("../../../runtime/android/diagnostics/src/main/kotlin")
    sourceSets.getByName("main").kotlin.srcDir("../../../runtime/android/session/src/main/kotlin")
    sourceSets.getByName("main").kotlin.srcDir("../../../runtime/android/providers/common/src/main/kotlin")
    sourceSets.getByName("main").kotlin.srcDir("../../../runtime/android/providers/embedded/src/main/kotlin")
    sourceSets.getByName("main").resources.srcDir("../../../runtime/android/providers/embedded/src/main/resources")
    sourceSets.getByName("main").kotlin.srcDir("../../../runtime/android/browser/engine/src/main/kotlin")
    sourceSets.getByName("main").kotlin.srcDir("../../../runtime/android/ipc/src/main/kotlin")
    sourceSets.getByName("main").kotlin.srcDir("../../../runtime/android/client/src/main/kotlin")
    sourceSets.getByName("main").kotlin.srcDir("../../../sdk/kotlin/src/main/kotlin")
    sourceSets.getByName("main").kotlin.srcDir("../../../sdk/java/src/main/kotlin")
    sourceSets.getByName("main").jniLibs.srcDir("../../../runtime/android/session/build/generated/moksha/developer/jniLibs")
    sourceSets.getByName("androidTest").assets.srcDir("../../../contracts/test/traces")
    sourceSets.getByName("androidTest").assets.srcDir("build/probe-adapter")
    sourceSets.getByName("androidTest").assets.srcDir("../../../runtime/android/session/src/main/assets")
    sourceSets.getByName("main").assets.srcDir("build/probe-adapter")
    sourceSets.getByName("main").assets.srcDir("../../../runtime/android/session/src/main/assets")
    defaultConfig {
        applicationId = "computer.nirvana.moksha.probe.embedded.dev"
        minSdk = 26
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
androidComponents.beforeVariants { it.enable = it.buildType == "debug" }
dependencies {
    implementation(project(":browser"))
    implementation(libs.coroutines.android)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.webkit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
