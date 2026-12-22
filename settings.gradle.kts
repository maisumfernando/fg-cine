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

rootProject.name = "fgcine"

include(":app")
include(":designsystem")

include(":core:capabilities")
include(":core:camera")
include(":core:pipeline")
include(":core:color")
include(":core:encoder")
include(":core:audio")
include(":core:ml")
include(":core:storage")
include(":core:thermal")
include(":core:help")
include(":core:monitor")

include(":feature:video")
include(":feature:teleprompter")
