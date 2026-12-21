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
        targetSdk = 37
    }
    buildTypes {
        create("developer") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".dev"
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
    runtimeOnly("computer.nirvana.moksha:provider-embedded:__VERSION__")
    implementation("computer.nirvana.moksha:sdk-__TARGET__:__VERSION__")
    implementation(libs.androidx.activity)
    __FOUNDATION__
}
