plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.kotlinAndroid)
    alias(libs.plugins.kotlinCompose)
}

android {
    namespace = "net.hanggok.dgbus.android"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.hanggok.dgbus.android"
        minSdk = 26
        targetSdk = 36
        // CI passes its run number; it is what the update check compares.
        versionCode = System.getenv("APP_BUILD")?.toIntOrNull() ?: 1
        versionName = "0.1.0"
        // Naver Maps client id: -PnaverClientId=... or env NAVER_MAP_CLIENT_ID
        val naverId = (project.findProperty("naverClientId") as String?) ?: System.getenv("NAVER_MAP_CLIENT_ID") ?: ""
        manifestPlaceholders["naverClientId"] = naverId
        buildConfigField("String", "NAVER_CLIENT_ID", "\"$naverId\"")
        // Folder with latest.json of the newest published APK; local builds (no APP_BUILD) do not check.
        val updates = if (System.getenv("APP_BUILD") == null) "" else
            "https://github.com/alexjeon5/re-dgbus-app-build/releases/download/apk-latest/"
        buildConfigField("String", "UPDATE_BASE_URL", "\"$updates\"")
    }
    // CI signs with a fixed key: Android installs an update only over an app with the same signature.
    System.getenv("DEBUG_KEYSTORE")?.let { path -> signingConfigs.getByName("debug") { storeFile = file(path) } }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    sourceSets {
        // Design tokens: apps/design/generated/Tokens.kt is compiled into :shared (DgbusTokens); ui/Tokens.kt adapts it.
        getByName("main").java.srcDir("src/main/kotlin")
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}

// Ktor 3.6 pulls okhttp 5.5.0, whose AAR demands compileSdk 37 (AGP 8.13 supports 36). 5.3.2 has no such floor.
configurations.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "com.squareup.okhttp3") useVersion("5.3.2")
    }
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2026.02.01")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.navigation:navigation-compose:2.9.8")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.browser:browser:1.9.0")
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.glance:glance-material3:1.1.1")
    implementation("androidx.work:work-runtime:2.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.naver.maps:map-sdk:3.24.1")
    implementation("com.google.android.gms:play-services-location:21.3.0")
    implementation(project(":shared"))
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}
