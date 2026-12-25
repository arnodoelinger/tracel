@file:Suppress("UnstableApiUsage")

rootProject.name = "Tracel"

pluginManagement {
    includeBuild("gradle")
    repositories {
        mavenCentral()
        gradlePluginPortal()
        maven("https://maven.fabricmc.net/") {
            name = "fabric"
        }
    }
}

plugins {
    id("net.fabricmc.fabric-loom") version "1.19.7" apply false
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

// The mods are built for one Minecraft at a time, like -Pminecraft=26.4. Without it there is only the plugin,
// but IDEA always sees them, for the newest version
val mods = providers.gradleProperty("minecraft").isPresent || providers.systemProperty("idea.active").orNull == "true"
if (mods) apply(plugin = "net.fabricmc.fabric-loom-repositories")

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
        maven("https://repo.papermc.io/repository/maven-public/") {
            name = "papermc"
        }
        maven("https://maven.enginehub.org/repo/") {
            name = "enginehub"
        }
    }
}

include(
    "api",
    "api-paper",
    "engine",
    "platform:common",
    "platform:paper",
    "annotations",
    "storage",
    "codegen",
)

if (mods) include("api-fabric", "platform:fabric")
