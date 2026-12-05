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
        maven("https://repository.map.naver.com/archive/maven") {
            content { includeGroup("com.naver.maps") }
        }
    }
}

rootProject.name = "dgbus-apps"

include(":shared")
// The Android app bundle owns apps/android; include it only once it exists.
if (file("android/build.gradle.kts").exists()) {
    include(":androidApp")
    project(":androidApp").projectDir = file("android")
}
