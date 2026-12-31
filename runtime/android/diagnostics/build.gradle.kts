plugins { alias(libs.plugins.android.library) }

android {
    namespace = "computer.nirvana.moksha.diagnostics"
    compileSdk = 37
    defaultConfig { minSdk = 26 }
    buildTypes { create("developer") { initWith(getByName("debug")) } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation(libs.junit)
    api(project(":runtime-api"))
    implementation(libs.androidx.lifecycle.common)
    implementation(libs.androidx.core)
    implementation(project(":browser"))
    implementation(project(":browser-engine"))
}
