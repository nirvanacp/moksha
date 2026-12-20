// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.compose) apply false
    // Align the compiler used by built-in Kotlin with the shell dependency graph.
    alias(libs.plugins.kotlin.gradle) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
}