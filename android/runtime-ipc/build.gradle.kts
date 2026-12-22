plugins { alias(libs.plugins.android.library) }
android {
    namespace = "computer.nirvana.moksha.ipc"
    compileSdk = 37
    defaultConfig { minSdk = 26 }
    buildTypes { create("developer") { initWith(getByName("debug")) } }
}
dependencies { implementation(project(":runtime-api")) }
