plugins { alias(libs.plugins.android.library) }

android {
    namespace = "computer.nirvana.moksha.runtime.api"
    compileSdk = 37
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }
    buildTypes { create("developer") { initWith(getByName("debug")) } }
    sourceSets.getByName("main").kotlin.srcDir("../../../contracts/generated/android")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
