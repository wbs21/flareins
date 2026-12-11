package com.rrajath.grove.buildlogic

import org.gradle.api.Project

/** Version values shared by the Android DSL and the release helper tasks. */
data class AppVersion(val name: String, val code: Int)

/**
 * Reads the manually bumped SemVer `versionName` from gradle.properties and
 * derives `versionCode` as MAJOR * 10000 + MINOR * 100 + PATCH. The stored
 * `versionCode` literal must agree so F-Droid's checkupdates regex and the APK
 * stamp cannot silently drift apart.
 */
fun Project.resolveAppVersion(): AppVersion {
    val name = providers.gradleProperty("versionName").get()
    val derivedCode = run {
        val segments = name.trim().split(".")
        require(segments.size == 3) { "versionName '$name' must be MAJOR.MINOR.PATCH" }
        val (major, minor, patch) = segments.map {
            it.toIntOrNull() ?: error("versionName '$name' has a non-numeric segment: '$it'")
        }
        require(minor in 0..99 && patch in 0..99) {
            "versionName '$name': minor and patch must each be 0-99 " +
                "(they occupy two decimal digits each in versionCode)"
        }
        major * 10000 + minor * 100 + patch
    }

    val raw = providers.gradleProperty("versionCode").get()
    val storedCode = raw.trim().toIntOrNull()
        ?: error("versionCode '$raw' in gradle.properties is not a number")
    require(storedCode == derivedCode) {
        "versionCode=$storedCode in gradle.properties doesn't match versionName $name " +
            "(expected $derivedCode). Use scripts/release.sh to bump versions."
    }
    return AppVersion(name = name, code = storedCode)
}
