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

rootProject.name = "TigerDuck"
include(":app", ":wear", ":shared")
// libVLC's libraries apart from the app, for the bundle Google Play gets: app/build.gradle.kts says more.
if (providers.gradleProperty("decoderOnDemand").isPresent) include(":decoder")
