// Standalone build for :androidApp until the shared bundle's apps/settings.gradle.kts lands.
// When it does, delete this directory (standalone/); apps/settings.gradle.kts includes apps/android as :androidApp.
pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositories {
        google(); mavenCentral()
        maven("https://repository.map.naver.com/archive/maven")
    }
}
rootProject.name = "dgbus-android"
include(":androidApp")
project(":androidApp").projectDir = file("..")
