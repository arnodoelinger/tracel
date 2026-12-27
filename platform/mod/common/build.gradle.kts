import support.minecraft.GameLinks

plugins {
    id("tracel.mod-conventions")
    id("net.fabricmc.fabric-loom")
}

group = "$group.mod"

loom {
    runs.clear()
}

dependencies {
    minecraft("com.mojang:minecraft:${target.get("minecraft")}")
    // Only for the mixins, both loaders have them
    compileOnly("net.fabricmc:fabric-loader:${target.get("fabric.loader")}")

    implementation(project(":api"))
    implementation(project(path.replace(":platform:mod:common", ":api-mod"))) { isTransitive = false }
    implementation(project(":engine"))
    implementation(project(":platform:common"))
    implementation(project(":platform:game")) { isTransitive = false }
    implementation(project(":storage"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.adventure.api)
    implementation(libs.adventure.minimessage)
    implementation(libs.adventure.plain)
    implementation(libs.adventure.gson)
}

// The game is compiled once, for the newest Minecraft, and has to fit every other one
val game: Configuration by configurations.creating { isTransitive = false }
dependencies.add(game.name, project(":platform:game"))

val gameLinks = tasks.register<GameLinks>("gameLinks") {
    game.from(configurations.named("game"))
    minecraft.from(configurations.compileClasspath)
    report = layout.buildDirectory.file("game-links.txt")
}

tasks.jar { dependsOn(gameLinks) }
