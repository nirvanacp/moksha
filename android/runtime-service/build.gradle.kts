plugins { alias(libs.plugins.android.application) }

val appBuild = providers.fileContents(rootProject.layout.projectDirectory.file("app/build.gradle.kts")).asText.get()
android {
    namespace = "computer.nirvana.moksha.service"
    compileSdk = 37
    defaultConfig {
        applicationId = "computer.nirvana.moksha.runtime"
        minSdk = 26
        targetSdk = 37
        versionCode = Regex("""versionCode = (\d+)""").find(appBuild)!!.groupValues[1].toInt()
        versionName = appBuild.substringAfter("versionName = \"").substringBefore('"')
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        create("developer") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            resValue("string", "runtime_name", "Moksha Runtime Dev")
        }
        getByName("release") { resValue("string", "runtime_name", "Moksha Runtime") }
    }
    buildFeatures { resValues = true }
    testBuildType = "developer"
}
androidComponents.beforeVariants { it.enable = it.buildType != "debug" }
dependencies {
    implementation(project(":runtime-api"))
    implementation(project(":runtime-ipc"))
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
