plugins {
    `kotlin-dsl`
}

dependencies {
    implementation("com.android.tools.build:gradle:9.0.1")
    implementation("org.jetbrains.kotlin:compose-compiler-gradle-plugin:2.2.10")
}

gradlePlugin {
    plugins {
        create("androidLibrary") {
            id = "flareins.android.library"
            implementationClass = "com.rrajath.grove.buildlogic.AndroidLibraryConventionPlugin"
        }
        create("androidComposeLibrary") {
            id = "flareins.android.compose.library"
            implementationClass = "com.rrajath.grove.buildlogic.AndroidComposeLibraryConventionPlugin"
        }
        create("pinnedLocaleTests") {
            id = "flareins.pinned-locale-tests"
            implementationClass = "com.rrajath.grove.buildlogic.PinnedLocaleTestsConventionPlugin"
        }
        create("featureModule") {
            id = "flareins.feature"
            implementationClass = "com.rrajath.grove.buildlogic.FeatureModuleConventionPlugin"
        }
        create("appModule") {
            id = "flareins.app"
            implementationClass = "com.rrajath.grove.buildlogic.FlareInsAppConventionPlugin"
        }
    }
}
