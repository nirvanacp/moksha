plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.gradle) apply false
    __COMPOSE__
}

android {
    namespace = "applet.android"
    compileSdk = 37
    defaultConfig {
        applicationId = "__APP__"
        minSdk = 26
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        targetSdk = 37
        manifestPlaceholders["labelSuffix"] = ""
    }
    flavorDimensions += "runtime"
    productFlavors {
        create("standalone") { dimension = "runtime" }
        create("lite") { dimension = "runtime"; applicationIdSuffix = ".lite" }
    }
    sourceSets.maybeCreate("liteDeveloper").assets.srcDir("build/generated/moksha/liteDeveloperAssets")
    sourceSets.maybeCreate("liteRelease").assets.srcDir("build/generated/moksha/liteReleaseAssets")
    buildTypes {
        create("developer") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".dev"
            manifestPlaceholders["labelSuffix"] = " (Dev)"
            matchingFallbacks.add("release")
        }
    }
    buildFeatures { compose = __TARGET_IS_KOTLIN__ }
    sourceSets.getByName("main").java.srcDir("build/generated/moksha/java")
    sourceSets.getByName("main").assets.srcDir("build/generated/moksha/assets")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
androidComponents.beforeVariants { it.enable = it.buildType in setOf("developer", "release") }

dependencies {
    implementation("computer.nirvana.moksha:diagnostics:__VERSION__")
    add("standaloneRuntimeOnly", "computer.nirvana.moksha:provider-embedded:__VERSION__")
    add("liteRuntimeOnly", "computer.nirvana.moksha:provider-shared:__VERSION__")
    implementation("computer.nirvana.moksha:sdk-__TARGET__:__VERSION__")
    implementation(libs.androidx.activity)
    __FOUNDATION__
}
