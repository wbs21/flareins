package com.rrajath.grove.buildlogic

import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * A `:feature-*` screen module: Compose library + locale-pinned unit tests.
 * Replaces the old `gradle/feature-module.gradle` script apply.
 */
class FeatureModuleConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply(AndroidComposeLibraryConventionPlugin::class.java)
        pluginManager.apply(PinnedLocaleTestsConventionPlugin::class.java)
    }
}
