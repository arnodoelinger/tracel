plugins {
    id("tracel.pure-kotlin")
    id("tracel.mod-conventions")
    id("net.fabricmc.fabric-loom")
    id("tracel.api-docs")
    `maven-publish`
}

java {
    withSourcesJar()
}

loom {
    runs.clear()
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
            artifactId = "tracel-api-mod"
            from(components["java"])
            pom {
                name.set("Tracel API for mods")
                description.set("Tracel API with the blocks, players and items of the game, for Fabric and NeoForge alike.")
            }
        }
    }
}
