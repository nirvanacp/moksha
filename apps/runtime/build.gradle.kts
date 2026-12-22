plugins { alias(libs.plugins.android.application) }

val appBuild = providers.fileContents(rootProject.layout.projectDirectory.file("../apps/manager/build.gradle.kts")).asText.get()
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
    sourceSets.getByName("main").kotlin.srcDir("../../runtime/android/bindings/host/renderer")
    for (variant in listOf("developer", "release")) {
        sourceSets.getByName(variant).jniLibs.srcDir("../../runtime/android/session/build/generated/moksha/$variant/jniLibs")
    }
    buildFeatures { resValues = true }
    testBuildType = "developer"
}
androidComponents.beforeVariants { it.enable = it.buildType != "debug" }
dependencies {
    implementation(project(":runtime-ipc"))
    implementation(project(":runtime-api"))
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
}

for (variant in listOf("Developer", "Release")) {
    tasks.matching { it.name == "merge${variant}JniLibFolders" }.configureEach {
        dependsOn(":runtime:buildHost$variant")
    }
}
