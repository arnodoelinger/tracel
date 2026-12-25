import support.chisel.ChiselSources
import support.minecraft.MinecraftVersions

plugins {
    id("tracel.kotlin-conventions")
    id("net.fabricmc.fabric-loom")
    alias(libs.plugins.shadow)
}

val versions = MinecraftVersions.load(rootProject.file("versions.json"))
val target = versions.version(providers.gradleProperty("minecraft").getOrElse(versions.newest))

// Versions must not see what was compiled for each other
val jars = layout.projectDirectory.dir("build/libs")
layout.buildDirectory = layout.projectDirectory.dir("build/${target.name}")

kotlin {
    compilerOptions {
        optIn.addAll("com.tracel.api.Unstable", "com.tracel.api.Internal")
    }
}

// The sources are as they are for the newest version, for the others Chisel settles them first
if (target.name != versions.newest) {
    val chisel = tasks.register<ChiselSources>("chiselSources") {
        sources = layout.projectDirectory.dir("src/main")
        minecraft = target.get("minecraft")
        output = layout.buildDirectory.dir("generated/chisel")
    }
    sourceSets.main {
        java.setSrcDirs(listOf(chisel.map { it.output.dir("java") }))
        kotlin.setSrcDirs(listOf(chisel.map { it.output.dir("kotlin") }, chisel.map { it.output.dir("java") }))
    }
}

// What goes into the jar. The game, the loader and Fabric API are there already
val bundled: Configuration by configurations.creating
configurations.implementation { extendsFrom(bundled) }

dependencies {
    minecraft("com.mojang:minecraft:${target.get("minecraft")}")
    implementation("net.fabricmc:fabric-loader:${target.get("fabric.loader")}")
    implementation("net.fabricmc.fabric-api:fabric-api:${target.get("fabric.api")}")

    bundled(project(":api"))
    bundled(project(":api-fabric")) { isTransitive = false }
    bundled(project(":engine"))
    bundled(project(":platform:common"))
    bundled(project(":storage"))
    bundled(libs.kotlinx.coroutines.core)
    bundled(libs.adventure.api)
    bundled(libs.adventure.minimessage)
    bundled(libs.adventure.plain)
    bundled(libs.adventure.gson) { exclude(group = "com.google.code.gson") }
}

tasks {
    processResources {
        val props = mapOf(
            "version" to project.version,
            "minecraft" to target.get("fabric.minecraft"),
        )
        inputs.properties(props)
        filesMatching("fabric.mod.json") {
            expand(props)
        }
    }

    shadowJar {
        archiveBaseName.set("Tracel-Fabric")
        archiveVersion.set("${target.name}-${project.version}")
        archiveClassifier.set("")
        destinationDirectory = jars
        configurations = listOf(bundled)

        relocate("com.github.benmanes.caffeine", "com.tracel.shaded.caffeine")
        relocate("org.tomlj", "com.tracel.shaded.tomlj")
        relocate("net.kyori", "com.tracel.shaded.kyori")
        mergeServiceFiles()

        listOf(
            "aix", "freebsd/i386", "linux/arm", "linux/i386", "linux/loongarch64", "linux/mips64",
            "linux/ppc64", "linux/ppc64le", "linux/riscv64", "linux/s390x", "win/x86",
        ).forEach { exclude("$it/**") }
    }

    build {
        dependsOn(shadowJar)
    }
}
