pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    // Versions for standalone builds; consumer apps that include this module
    // as a subproject supply their own (see build.gradle.kts).
    plugins {
        id("com.android.library") version "9.4.1"
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "shyware-sdk-android-identus"
