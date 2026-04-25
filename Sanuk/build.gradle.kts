// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    id("com.android.legacy-kapt") version "9.2.0" apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.objectbox) apply false
}
