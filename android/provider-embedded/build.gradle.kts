plugins { alias(libs.plugins.android.library) }

android {
    namespace = "computer.nirvana.moksha.provider.embedded"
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
    implementation(project(":runtime"))
    implementation(project(":client"))
}
