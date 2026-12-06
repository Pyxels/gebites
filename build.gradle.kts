// AGP sits here with the Kotlin plugins: KGP in the root classloader must see AGP's classes, or AGP 9's
// built-in Kotlin fails to apply. Applying nothing needs no Android SDK, so the server build still works.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
