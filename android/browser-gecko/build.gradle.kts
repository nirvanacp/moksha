plugins { alias(libs.plugins.android.library) }

android {
    namespace = "computer.nirvana.moksha.browser.gecko"
    compileSdk = 37
    defaultConfig { minSdk = 26 }
    buildTypes { create("developer") { initWith(getByName("debug")) } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":browser"))
    api(libs.geckoview)
}
