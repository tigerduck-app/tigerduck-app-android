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
        // live-updates-compat, which JitPack builds from its tags in tigerduck-app's own repo; it
        // takes no uploads. Exclusive both ways: nothing else resolves from JitPack, and the group
        // from nowhere else, so another repository cannot stand in for it. F-Droid's scanner
        // allows jitpack.io.
        exclusiveContent {
            forRepository { maven("https://jitpack.io") }
            filter { includeGroup("com.github.tigerduck-app") }
        }
    }
}

rootProject.name = "TigerDuck"
include(":app", ":wear", ":shared")
