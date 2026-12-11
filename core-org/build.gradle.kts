plugins {
    // `core-org` is pure Kotlin: org parsing, vault interfaces and change
    // models. It still ships to Android consumers, which consume the plain
    // JVM jar directly; keeping it off the Android plugin means it cannot
    // accidentally reach for Android APIs again.
    id("org.jetbrains.kotlin.jvm")
    id("flareins.pinned-locale-tests")
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
    }
}

dependencies {
    // Public types (StateFlow/SharedFlow, ImmutableList) appear in this
    // module's API, so consumers need these on their compile classpath.
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.collections.immutable)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
