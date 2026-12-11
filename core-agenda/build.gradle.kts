plugins {
    id("flareins.android.compose.library")
    id("flareins.pinned-locale-tests")
}

android {
    namespace = "com.rrajath.grove.coreagenda"

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    // Public row models expose NoteMeta/UiText and OrgTimestamp types.
    api(project(":core-model"))
    api(project(":core-org"))
    api(project(":core-ui"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.runtime)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.kotlinx.collections.immutable)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
