plugins { alias(libs.plugins.android.library) }

android {
    namespace = "computer.nirvana.moksha.runtime.api"
    compileSdk = 37
    defaultConfig { minSdk = 26 }
    buildTypes { create("developer") { initWith(getByName("debug")) } }
    sourceSets.getByName("main").kotlin.srcDir("../../contracts/generated/android")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
