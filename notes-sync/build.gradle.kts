plugins {
    id("flareins.android.library")
}

android {
    namespace = "com.flareins.app.notesync"

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

/**
 * Regenerates LanProtocolGenerated.kt (and the Obsidian plugin's TypeScript
 * mirror) from contract/lan-protocol-vectors.json. CI runs this and fails on a
 * non-empty diff, so the two peers cannot drift.
 */
tasks.register<Exec>("generateLanProtocol") {
    group = "build"
    description = "Regenerate LAN protocol constants from the shared contract"
    workingDir = rootProject.projectDir
    commandLine("node", "scripts/gen-lan-protocol.mjs")
}

dependencies {
    implementation(project(":notes-engine"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
