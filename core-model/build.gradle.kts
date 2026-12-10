plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.rrajath.grove.coremodel"
    compileSdk {
        version = release(36)
    }

    defaultConfig {
        minSdk = 23
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
        // java.time (clock start stamps, week starts) is below its API 26 floor
        // when minSdk is 23; backport it so the library's own lint is clean.
        isCoreLibraryDesugaringEnabled = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    // NoteMeta exposes OrgTimestamp in its public API.
    api(project(":core-org"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.collections.immutable)
}
