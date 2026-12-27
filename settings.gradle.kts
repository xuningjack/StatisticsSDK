pluginManagement {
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

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "StatisticsSDK"

include(
    ":statistics-api",
    ":statistics-core",
    ":plugin-autotrack",
    ":plugin-autotrack-compose",
    ":plugin-apm",
    ":plugin-netcheck",
    ":plugin-webview-bridge",
    ":statistics-debug",
    ":sample-android"
)
