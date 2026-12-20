plugins { alias(libs.plugins.android.library) }

android {
    namespace = "computer.nirvana.moksha.browser"
    compileSdk = 37
    defaultConfig { minSdk = 26 }
    buildTypes { create("developer") { initWith(getByName("debug")) } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(libs.androidx.lifecycle.common)
    implementation(libs.androidx.webkit)
}
