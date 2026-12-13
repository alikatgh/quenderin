// Root Gradle build file: declare shared AGP and Kotlin plugin versions once so
// subprojects (:app, :quenderin-core, :remote-crypto) cannot load duplicate or
// mismatched plugin classpaths (required by Kotlin 2.5.0+).
plugins {
    id("com.android.application") version "8.13.2" apply false
    id("com.android.library") version "8.13.2" apply false
    kotlin("android") version "2.5.0" apply false
    kotlin("jvm") version "2.5.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
}
