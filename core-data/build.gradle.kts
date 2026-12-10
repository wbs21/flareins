plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.rrajath.grove.coredata"
    compileSdk {
        version = release(36)
    }

    defaultConfig {
        minSdk = 23
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
        // Index columns carry java.time-derived strings, and FavoriteNote is
        // serialized with kotlinx.serialization; keep desugaring consistent with
        // the app module that consumes this library.
        isCoreLibraryDesugaringEnabled = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    // Public API exposes OrgHeadline (FavoriteNote.matches) and NoteMeta/NoteIndex.
    api(project(":core-org"))
    api(project(":core-model"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    // Bundled SQLite ships FTS5 (NotesFts) and BundledSQLiteDriver.
    implementation(libs.androidx.sqlite.bundled)
    ksp(libs.androidx.room.compiler)
}
