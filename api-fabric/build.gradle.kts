import support.minecraft.MinecraftVersions

plugins {
    id("tracel.pure-kotlin")
    id("net.fabricmc.fabric-loom")
    `maven-publish`
}

val versions = MinecraftVersions.load(rootProject.file("versions.json"))
val target = versions.version(providers.gradleProperty("minecraft").getOrElse(versions.newest))

// Versions must not see what was compiled for each other
layout.buildDirectory = layout.projectDirectory.dir("build/${target.name}")

kotlin {
    compilerOptions {
        optIn.add("com.tracel.api.Unstable")
    }
}

java {
    withSourcesJar()
}

dependencies {
    minecraft("com.mojang:minecraft:${target.get("minecraft")}")
    compileOnly("net.fabricmc:fabric-loader:${target.get("fabric.loader")}")
    api(project(":api"))
    compileOnly(libs.kotlinx.coroutines.core)
}

publishing {
    publications {
        create<MavenPublication>("api") {
            artifactId = "tracel-api-fabric"
            from(components["java"])
            pom {
                name.set("Tracel API for Fabric")
                description.set("Tracel API with the blocks, players and items of Fabric.")
            }
        }
    }
}
