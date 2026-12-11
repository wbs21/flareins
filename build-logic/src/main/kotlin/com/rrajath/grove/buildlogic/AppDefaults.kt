package com.rrajath.grove.buildlogic

import com.android.build.api.dsl.ApplicationExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.tasks.testing.logging.TestExceptionFormat

/**
 * App-wide build policy that is not part of the core application DSL
 * (`namespace`, `defaultConfig`, `signingConfigs`, `buildTypes`). Keeping it in
 * `build-logic` shrinks `app/build.gradle.kts` and keeps the reproducible-build
 * and test-infrastructure rules in one place.
 */
internal fun ApplicationExtension.applyFlareInsAppDefaults(project: Project) {
    // Pinned so every build environment strips prebuilt native libs (from
    // dependencies like androidx.datastore/androidx.sqlite-bundled) with the
    // same NDK, byte-for-byte — otherwise an unpinned/auto-selected NDK differs
    // between CI and F-Droid's build server, breaking F-Droid's reproducible
    // comparison against the CI-published APK even though FlareIns has no native
    // source of its own. Keep in sync with fdroiddata's `ndk:` build entry.
    ndkVersion = "27.3.13750724"

    // AGP embeds a "Dependency metadata" block in the APK Signing Block by
    // default (Play Console dependency transparency). F-Droid's scanner rejects
    // any such non-standard signing block, so disable it for APK and AAB.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
        // minSdk 23 puts java.time (LocalDate/Instant/DayOfWeek/DateTimeFormatter,
        // used throughout the org date-parsing/scheduling code) below its native
        // floor of API 26; desugaring backports it to API 21+ instead.
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Translations (Weblate). generateLocaleConfig writes android:localeConfig
    // from the values-xx folders (base language from res/resources.properties),
    // so Android 13+ lists FlareIns under Settings > System > Languages > App
    // languages.
    androidResources {
        generateLocaleConfig = true
    }

    // Shared test fakes/fixtures (FakeFileStore, FakeSettingsRepository,
    // OrgFixtures, TestVaultSeeder, in-memory Room helper) live in
    // src/testFixtures and feed both the JVM and instrumented suites.
    testFixtures {
        enable = true
    }

    testOptions {
        unitTests {
            // Robolectric integration tests need real merged resources and
            // non-throwing stubs for un-shadowed android.* calls.
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
            all {
                // Day/month names follow the device locale (orgLocale()); pin it
                // so tests asserting "Mon"/"October" pass on any machine.
                it.systemProperty("user.language", "en")
                it.systemProperty("user.country", "US")
                // The host's script extension (e.g. Hans on a Chinese macOS)
                // would otherwise leak into the JVM locale (en_US_#Hans), where
                // JDK 25's CLDR abbreviates weekday/month names and breaks the
                // date assertions. Pin the Latin script explicitly.
                it.systemProperty("user.script", "Latn")
                // Slow, opt-in tests (e.g. the 2k-file cold re-index):
                // -Pgrove.slowTests=true. release.sh turns them on.
                it.systemProperty(
                    "grove.slowTests",
                    project.providers.gradleProperty("grove.slowTests").getOrElse("false"),
                )
                // CI logs are the only record of a CI-only failure: print the
                // message, cause chain and stack, not just "AssertionError at :67".
                it.testLogging {
                    events("failed")
                    exceptionFormat = TestExceptionFormat.FULL
                    showCauses = true
                    showStackTraces = true
                }
            }
        }
        // Run each instrumented test in an isolated process via AndroidX Test
        // Orchestrator — the Layer-2 Compose UI suite otherwise flakes on a
        // leaked Choreographer looper once ~30 test activities share one process.
        execution = "ANDROIDX_TEST_ORCHESTRATOR"
    }

    lint {
        // Version-availability nags, not defects: informational only, depend on
        // a network lookup, and go stale on their own. Bumping AGP/Kotlin/
        // Compose/libraries is a deliberate, separately-tested change.
        disable += setOf(
            "GradleDependency",
            "NewerVersionAvailable",
            "AndroidGradlePluginVersion",
            "OldTargetApi",
        )
        // Translations ship partial by design (untranslated strings fall back to
        // English per string), so a missing translation is not an error.
        informational += "MissingTranslation"
        // What does break a translated build: a broken or mismatched
        // placeholder, a key the English file no longer has, missing plurals.
        error += setOf(
            "ExtraTranslation",
            "StringFormatInvalid",
            "StringFormatMatches",
            "StringFormatCount",
            "MissingQuantity",
            "ImpliedQuantity",
            // Released resources that no production code reads: release-only
            // duplicates otherwise accumulate after a feature module move.
            "UnusedResources",
        )
    }
}
