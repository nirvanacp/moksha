plugins { alias(libs.plugins.android.library) }

android {
    namespace = "computer.nirvana.moksha.browser.gecko"
    compileSdk = 37
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }
    buildTypes { create("developer") { initWith(getByName("debug")) } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":browser"))
    api(libs.geckoview)
    // The version that GeckoView brings. ScreenCount drives it.
    implementation("androidx.lifecycle:lifecycle-process")
}
