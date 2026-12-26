@file:Suppress("UnstableApiUsage")

import groovy.json.JsonSlurper

rootProject.name = "Tracel"

pluginManagement {
    includeBuild("gradle")
    repositories {
        mavenCentral()
        gradlePluginPortal()
        maven("https://maven.fabricmc.net/") {
            name = "fabric"
        }
        maven("https://maven.neoforged.net/releases") {
            name = "neoforge"
        }
    }
}

plugins {
    id("net.fabricmc.fabric-loom") version "1.19.7" apply false
    id("net.neoforged.moddev.repositories") version "2.0.151" apply false
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

// The mods are built for one Minecraft, like -Pminecraft=26.4, or for all of them by the tasks "fabric" and "neoforge".
// Without either there is only the plugin, but IDEA always sees them, for the newest version
val loaders = listOf("fabric", "neoforge")
val asked = loaders.filter { it in gradle.startParameter.taskNames }
val mods = asked.isNotEmpty() || providers.gradleProperty("minecraft").isPresent || providers.systemProperty("idea.active").orNull == "true"

apply(plugin = "net.fabricmc.fabric-loom-repositories")
if (mods) apply(plugin = "net.neoforged.moddev.repositories")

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
    "platform:game",
    "platform:paper",
    "annotations",
    "storage",
    "codegen",
)

val shared = listOf("api-mod", "platform:mod:common")
if (asked.isNotEmpty()) {
    val versions = JsonSlurper().parse(file("versions.json")) as Map<*, *>
    for (version in (versions["versions"] as Map<*, *>).keys) for (module in shared + asked.map { "platform:mod:$it" }) {
        include("$module-$version")
        project(":$module-$version").projectDir = file(module.replace(':', '/'))
    }
} else if (mods) include(shared + loaders.map { "platform:mod:$it" })
