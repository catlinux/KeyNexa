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

rootProject.name = "KeyNexa"

include(":core:vault")
include(":core:kdbx")
include(":core:sync")
include(":core:session")
include(":core:update")
include(":core:qr")
include(":platform:jvm")
include(":platform:desktop")
include(":platform:update")
include(":platform:windows")
include(":platform:cloud")
include(":platform:android")
include(":ui:shared")
include(":apps:android")
include(":apps:desktop")
include(":kotpass")
project(":kotpass").projectDir = file("third_party/kotpass")
