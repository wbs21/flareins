package com.rrajath.grove.buildlogic

import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project

/** An [AndroidLibraryConventionPlugin] module that also builds Jetpack Compose. */
class AndroidComposeLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply(AndroidLibraryConventionPlugin::class.java)
        pluginManager.apply("org.jetbrains.kotlin.plugin.compose")
        extensions.getByType(LibraryExtension::class.java).buildFeatures.compose = true
    }
}
