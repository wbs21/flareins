plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.rrajath.grove.core.org"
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
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            // Same locale pin as :app: weekday/month names follow the device
            // locale (orgLocale()), so assertions must not depend on the host.
            all {
                it.systemProperty("user.language", "en")
                it.systemProperty("user.country", "US")
                it.systemProperty("user.script", "Latn")
            }
        }
    }
}

dependencies {
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.collections.immutable)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
}
