plugins { alias(libs.plugins.android.library) }

android {
    namespace = "computer.nirvana.moksha.provider.embedded"
    compileSdk = 37
    sourceSets.getByName("main").kotlin.srcDir("../common/src/main/kotlin")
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

for (variant in listOf("debug", "developer", "release")) {
    val suffix = variant.replaceFirstChar { it.uppercase() }
    android.sourceSets.getByName(variant).jniLibs.srcDir("../../session/build/generated/moksha/$variant/jniLibs")
    tasks.matching { it.name == "merge${suffix}JniLibFolders" }.configureEach {
        dependsOn(":runtime:buildHost$suffix")
    }
}
