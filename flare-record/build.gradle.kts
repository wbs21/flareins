plugins {
    id("flareins.android.library")
}

android {
    namespace = "com.flareins.record"

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(project(":core-org"))
    implementation(project(":notes-engine"))
    // `RecordMerger` is the sync-side port this module implements.
    implementation(project(":notes-sync"))
    testImplementation(libs.junit)
}
