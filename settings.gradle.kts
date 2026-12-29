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

rootProject.name = "MusiMax"
include(":shared") // Library, sound processing and screens, for every platform.
include(":app")    // Android: playback service, widgets, file access.
include(":desktop") // Windows and Linux: playback engine, window, media keys.
