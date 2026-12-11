package com.rrajath.grove.buildlogic

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.testing.Test

/**
 * Pins unit tests to en/US/Latn so date and weekday formatting is identical on
 * every machine. Modules with locale-sensitive tests apply this.
 */
class PinnedLocaleTestsConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        tasks.withType(Test::class.java).configureEach {
            systemProperty("user.language", "en")
            systemProperty("user.country", "US")
            systemProperty("user.script", "Latn")
        }
    }
}
