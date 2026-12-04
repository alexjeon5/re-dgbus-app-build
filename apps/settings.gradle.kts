pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "dgbus-apps"

include(":shared")
// The Android app bundle owns apps/android; include it only once it exists.
if (file("android/build.gradle.kts").exists()) {
    include(":androidApp")
    project(":androidApp").projectDir = file("android")
}
