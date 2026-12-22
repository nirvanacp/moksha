plugins { alias(libs.plugins.android.application) }

android {
    namespace = "computer.nirvana.moksha.probe.client"
    compileSdk = 37
    sourceSets.getByName("main").kotlin.srcDir("../../../../runtime/android/bindings/host/renderer")
    sourceSets.getByName("androidTest").kotlin.srcDirs(
        "../../../../runtime/android/ipc/src/main/kotlin", "../../../../contracts/generated/android")
    defaultConfig {
        minSdk = 26
        targetSdk = 37
        applicationId = "computer.nirvana.moksha.probe.client.dev"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    flavorDimensions += "identity"
    productFlavors {
        create("control") { dimension = "identity"; applicationIdSuffix = ".control" }
        create("untrusted") { dimension = "identity"; applicationIdSuffix = ".untrusted" }
        create("first") { dimension = "identity"; applicationIdSuffix = ".first" }
        create("second") { dimension = "identity"; applicationIdSuffix = ".second" }
    }
    sourceSets.getByName("untrusted").assets.srcDir("../../../../apps/manager/src/developer/assets")
    sourceSets.getByName("control").jniLibs.srcDir("../../../../runtime/android/session/build/generated/moksha/developer/jniLibs")
}
androidComponents.beforeVariants { it.enable = it.buildType == "debug" }
dependencies {
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
