plugins { alias(libs.plugins.android.application) }

android {
    namespace = "computer.nirvana.moksha.probe.service"
    compileSdk = 37
    sourceSets.getByName("main").kotlin.srcDir("../../../../runtime/android/bindings/host/renderer")
    defaultConfig {
        minSdk = 26
        targetSdk = 37
        applicationId = "computer.nirvana.moksha.probe.service.dev"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    sourceSets.getByName("main").jniLibs.srcDir("../../../../runtime/android/session/build/generated/moksha/developer/jniLibs")
}
androidComponents.beforeVariants { it.enable = it.buildType == "debug" }
dependencies {
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
