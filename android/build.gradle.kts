// Versions live in gradle/libs.versions.toml. The Android plugin compiles Kotlin
// itself (AGP 9), so there is no kotlin-android plugin anywhere in this build.
plugins {
    alias(libs.plugins.google.services) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}
