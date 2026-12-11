package com.rrajath.grove.buildlogic

import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.api.variant.BuildConfigField
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.register

/**
 * App-level build policy: variant wiring (test-hook assets, Performance build
 * identity) plus the generic Android policy in [applyFlareInsAppDefaults] (NDK
 * pin, desugaring, test/lint setup). The app module keeps only the core
 * application DSL (`namespace`/`defaultConfig`/`signingConfigs`/`buildTypes`)
 * and its dependency list.
 */
class FlareInsAppConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        val components = extensions.getByType(ApplicationAndroidComponentsExtension::class.java)

        // Generic build policy (NDK pin, desugaring, test/lint setup) lives in
        // build-logic so app/build.gradle.kts only keeps the core application DSL.
        extensions.configure(ApplicationExtension::class.java) { applyFlareInsAppDefaults(target) }

        // Variants that carry the test-only launch hooks (direct-directory vault
        // + fixture seeding): `debug` for Maestro, and the two release-shaped
        // variants the androidx.baselineprofile plugin derives.
        val testHookVariants = setOf("debug", "benchmarkRelease", "nonMinifiedRelease")

        // Both plugin-derived variants install under their own applicationId so
        // benchmarking never replaces the production com.flareins.app install.
        // Keep in sync with BenchmarkVault.TARGET_PACKAGE.
        val perfVariants = setOf("benchmarkRelease", "nonMinifiedRelease")
        val perfApplicationId = "com.rrajath.grove.perf"

        components.onVariants { variant ->
            if (variant.name in perfVariants) {
                variant.applicationId.set(perfApplicationId)
                variant.buildConfigFields?.put(
                    "ROAM_FEATURES",
                    BuildConfigField("boolean", "true", "Roam features"),
                )
            }
            val variantName = variant.name.replaceFirstChar { it.uppercase() }
            if (variant.name in testHookVariants) {
                variant.buildConfigFields?.put(
                    "TEST_HOOKS",
                    BuildConfigField("boolean", "true", "test launch hooks"),
                )
                val fixturesTask = tasks.register<CopyTestFixturesTask>("copy${variantName}TestFixtures") {
                    inputDir.set(layout.projectDirectory.dir("src/testFixtures/resources/fixtures"))
                    outputDir.set(layout.buildDirectory.dir("generated/assets/testfixtures/${variant.name}"))
                }
                variant.sources.assets?.addGeneratedSourceDirectory(fixturesTask) { it.outputDir }
            }
        }
    }
}
