package com.rrajath.grove.buildlogic

import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * Baseline for FlareIns Android library modules: SDK levels, Java/desugaring
 * and consumer ProGuard rules that every module repeats.
 */
class AndroidLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("com.android.library")
        val android = extensions.getByType(LibraryExtension::class.java)
        android.compileSdk = 36
        android.defaultConfig.minSdk = 23
        android.defaultConfig.consumerProguardFiles("consumer-rules.pro")
        android.compileOptions.sourceCompatibility = JavaVersion.VERSION_11
        android.compileOptions.targetCompatibility = JavaVersion.VERSION_11
        android.compileOptions.isCoreLibraryDesugaringEnabled = true
    }
}
