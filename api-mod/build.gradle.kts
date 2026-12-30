plugins {
    id("tracel.pure-kotlin")
    id("tracel.mod-conventions")
    id("net.fabricmc.fabric-loom")
    id("tracel.api-publish")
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

mavenPublishing {
    pom {
        name.set("Tracel API for mods")
        description.set("Tracel API with the blocks, players and items of the game, for Fabric and NeoForge alike.")
    }
}
