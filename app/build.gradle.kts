import com.rrajath.grove.buildlogic.registerAppUtilityTasks
import com.rrajath.grove.buildlogic.resolveAppVersion
import com.rrajath.grove.buildlogic.resolveReleaseSigning

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    // Derives `benchmarkRelease` / `nonMinifiedRelease` build types off `release`
    // and wires the profile produced by :baselineprofile's BaselineProfileGenerator
    // into the release APK. Harmless while no profile exists yet.
    alias(libs.plugins.androidx.baselineprofile)
    alias(libs.plugins.roborazzi)
    id("flareins.app")
}

// Versioning, signing resolution and standalone helper tasks live in
// build-logic so this script stays focused on the Android application DSL.
// See AppVersioning.kt for the versionName/versionCode invariant.
val appVersion = resolveAppVersion()
val manualVersionName = appVersion.name
val storedVersionCode = appVersion.code

// Release signing comes from the environment (CI secrets). A missing or broken
// secret degrades to an unsigned release build instead of failing packaging.
val releaseSigning = resolveReleaseSigning()

android {
    namespace = "com.rrajath.grove"
    compileSdk {
        version = release(36)
    }
    defaultConfig {
        applicationId = "com.flareins.app"
        minSdk = 23
        targetSdk = 36
        versionCode = storedVersionCode
        versionName = manualVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Each instrumented test in its own process (see `execution` below), and
        // wipe app data (DataStore, files) between them so the Compose UI suite
        // is order-independent.
        testInstrumentationRunnerArguments["clearPackageData"] = "true"

        // Gates the test-only launch hooks (DebugTestVault: a direct-directory
        // vault + fixture seeding from intent extras). Off by default so any
        // unlisted variant is safe; turned on per build type below for `debug`
        // and `benchmark`. `release` stays false — R8 then dead-strips the hook.
        buildConfigField("boolean", "TEST_HOOKS", "false")

        // Gates every Roam surface (Settings page, master switch). On for `debug`
        // and the Performance build (see perfVariants below), so Roam can be
        // measured on near-release code; off in `release` until Roam ships.
        buildConfigField("boolean", "ROAM_FEATURES", "false")
    }

    signingConfigs {
        create("release") {
            // Wired only when the CI secrets resolve to a valid keystore + alias;
            // otherwise the config stays empty and the release builds unsigned.
            releaseSigning?.let {
                storeFile = it.storeFile
                storePassword = it.storePassword
                keyAlias = it.keyAlias
                keyPassword = it.keyPassword
            }
        }
    }

    buildTypes {
        debug {
            // Distinct applicationId so a debug build from Android Studio can be
            // installed side-by-side with the CI-signed release build on the same device.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            // en-XA (accented, ~30% longer) and ar-XB (mirrored RTL) under
            // Developer options: finds hardcoded strings and truncation.
            isPseudoLocalesEnabled = true
            buildConfigField("boolean", "TEST_HOOKS", "true")
            buildConfigField("boolean", "ROAM_FEATURES", "true")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            buildConfigField("boolean", "TEST_HOOKS", "false")
            if (releaseSigning != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        // `benchmarkRelease` (minified, profileable — what :macrobenchmark
        // measures) and `nonMinifiedRelease` (what generateBaselineProfile
        // collects from) are created by the androidx.baselineprofile plugin off
        // `release`. Both need the launch hooks on so the benchmark journeys can
        // reach a seeded home screen with no SAF picker — set below in
        // androidComponents (the plugin registers them after this block).
    }
}

composeCompiler {
    // Value types (domain models, java.time) that are immutable in practice but
    // the compiler can't verify.
    stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("app/compose_stability.conf"))
}

roborazzi {
    // Component screenshot goldens live alongside the JVM test sources.
    outputDir.set(file("src/test/snapshots/images"))
}

val pitestRuntime by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    pitestRuntime(libs.pitest.command.line)
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(libs.androidx.core.ktx)
    implementation(project(":notes-engine"))
    implementation(project(":notes-sync"))
    implementation(project(":flare-record"))
    implementation(project(":core-org"))
    implementation(project(":core-model"))
    implementation(project(":core-data"))
    implementation(project(":core-ui"))
    implementation(project(":core-agenda"))
    implementation(project(":attach"))
    implementation(project(":attach-ui"))
    implementation(project(":org-editor-ui"))
    implementation(project(":task-editor"))
    implementation(project(":feature-notes"))
    implementation(project(":feature-agenda"))
    implementation(project(":feature-widget"))
    implementation(project(":feature-checkin"))
    implementation(project(":feature-account"))
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.sqlite.bundled)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.glance.appwidget)
    // Enables CompilationMode.Partial (baseline-profile) benchmarks and installs
    // a packaged baseline profile at app startup once one is generated.
    implementation(libs.androidx.profileinstaller)
    implementation(libs.java.diff.utils)
    // Attachments: image loading (local content URIs only, no network fetcher),
    // GIF frames, zoomable viewer, EXIF orientation/tags for photo resizing.
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.telephoto.zoomable.image.coil3)
    implementation(libs.androidx.exifinterface)
    implementation(libs.zxing.android.embedded)

    // Producer of the baseline profile packaged above (see the androidx.baselineprofile
    // plugin). `./gradlew :app:generateBaselineProfile` runs the generator in
    // :baselineprofile on a connected device and writes
    // app/src/release/generated/baselineProfiles/.
    baselineProfile(project(":baselineprofile"))

    // testFixtures compiles against main only; fakes implement production
    // interfaces. androidx.test.core is `api` so the in-memory Room helper's
    // default ApplicationProvider context is visible to consumers.
    testFixturesApi(libs.androidx.test.core)
    testFixturesImplementation(project(":core-org"))
    testFixturesImplementation(project(":core-model"))
    testFixturesImplementation(project(":core-data"))
    testFixturesImplementation(project(":core-ui"))
    testFixturesImplementation(project(":attach"))
    testFixturesImplementation(project(":org-editor-ui"))
    testFixturesImplementation(project(":task-editor"))
    testFixturesImplementation(libs.kotlinx.coroutines.test)
    // The Compose compiler plugin is applied to every Kotlin compilation in this
    // module, testFixtures included, so its runtime must be on that classpath
    // even though no fixture is a @Composable.
    testFixturesImplementation(platform(libs.androidx.compose.bom))
    testFixturesImplementation(libs.androidx.compose.runtime)
    // TestClockService reads GroveDatabase's DAOs, and K2 needs RoomDatabase (its
    // supertype) on the classpath to resolve them.
    testFixturesImplementation(libs.androidx.room.runtime)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.asm)
    testImplementation(libs.turbine)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.room.testing)
    // Desktop SQLite natives so BundledSQLiteDriver (and thus GroveDatabase +
    // FTS5) works under Robolectric on the host JVM.
    testRuntimeOnly(libs.androidx.sqlite.bundled.jvm)
    // A slice of the Layer-2 Compose UI tests also runs under Robolectric
    // (@GraphicsMode NATIVE) on the per-push JVM job.
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.compose.ui.test.manifest)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
    testImplementation(testFixtures(project(":app")))

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.espresso.intents)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(testFixtures(project(":app")))
    androidTestUtil(libs.androidx.test.orchestrator)
    androidTestUtil(libs.androidx.test.services)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

registerAppUtilityTasks(appVersion, pitestRuntime)
