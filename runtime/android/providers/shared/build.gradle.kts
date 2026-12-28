plugins { alias(libs.plugins.android.library) }

android {
    namespace = "computer.nirvana.moksha.provider.shared"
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

// GeckoView needs these entries in the applet. They stay out of :runtime, which Moksha uses as well.
androidComponents.onVariants {
    it.sources.manifests.addStaticManifestFile("../common/src/main/AndroidManifest.xml")
}

dependencies {
    implementation(libs.androidx.activity)
    implementation(project(":runtime-ipc"))
    implementation(project(":browser-engine"))
    implementation(project(":runtime"))
    implementation(project(":client"))
}

for (variant in listOf("debug", "developer", "release")) {
    val suffix = variant.replaceFirstChar { it.uppercase() }
    android.sourceSets.getByName(variant).jniLibs.srcDir("build/generated/moksha/$variant/jniLibs")
    tasks.matching { it.name == "merge${suffix}JniLibFolders" }.configureEach {
        dependsOn(":runtime:buildLocal$suffix")
    }
}
