plugins { alias(libs.plugins.android.library) }

android {
    namespace = "computer.nirvana.moksha.browser.engine"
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
    api(project(":runtime-ipc"))
}
