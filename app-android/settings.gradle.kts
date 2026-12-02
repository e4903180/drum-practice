pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "drum-practice-android"
// Shared core from the root build (drum.practice:core), see ADR-0005.
includeBuild("..")
