plugins { id("com.android.application") version "9.1.1" }

android {
    namespace = "computer.nirvana.moksha.probe.embedded"
    compileSdk = 37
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
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test:runner:1.5.2")
}
