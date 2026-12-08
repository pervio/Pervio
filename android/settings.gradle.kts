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
        // The formula library (AndroidMath, MIT; the Android port of iosMath, which the iOS app's SwiftMath also comes from)
        // is published only here. Nothing else may come from this source.
        maven("https://jitpack.io") { content { includeGroup("com.github.gregcockroft") } }
    }
}

rootProject.name = "Pervio"
include(":app", ":core")
