pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "FlareIns"
include(":app")
include(":macrobenchmark")
include(":baselineprofile")
include(":notes-engine")
include(":notes-sync")
include(":flare-record")
include(":core-org")
include(":core-model")
include(":core-data")
include(":core-ui")
include(":core-agenda")
include(":attach")
include(":attach-ui")
include(":org-editor-ui")
include(":task-editor")
include(":feature-notes")
include(":feature-agenda")
include(":feature-widget")
include(":feature-checkin")
include(":feature-account")
