pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    // Kotlin 2.4 needs R8 9.1.29 or newer, and AGP 8.13 brings an older one.
    buildscript {
        repositories { google() }
        dependencies { classpath("com.android.tools:r8:9.1.57") }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Natter"
include(":app")
