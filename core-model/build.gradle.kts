plugins {
    id("flareins.android.library")
}

android {
    namespace = "com.rrajath.grove.coremodel"

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    // The org/vault domain primitives (OrgTimestamp, OrgTags, ClockOutPolicy,
    // VaultGate) live in the pure-Kotlin :core-org module. Settings expose
    // them, so :core-model builds on top of that module rather than the other
    // way around.
    api(project(":core-org"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.collections.immutable)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
