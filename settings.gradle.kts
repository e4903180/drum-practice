pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        maven("https://maven.google.com")
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        maven("https://maven.google.com")
    }
}
rootProject.name = "drum-practice"
include(":core")

// The Android app is a separate build (app-android/) that includes this one,
// so core builds and tests without the Android SDK (cloud, CI).
