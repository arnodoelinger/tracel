plugins {
    id("tracel.pure-kotlin")
    id("tracel.mod-conventions")
    id("net.fabricmc.fabric-loom")
}

loom {
    runs.clear()
}

dependencies {
    minecraft("com.mojang:minecraft:${target.get("minecraft")}")
    implementation(project(":api"))
    implementation(project(":engine"))
    implementation(project(":platform:common"))
    implementation(libs.caffeine)
}

// The plugin sees the game too. There is no maven it could take that from
configurations.consumable("minecraftClasses") {
    outgoing.artifacts(provider { configurations["minecraftNamedCompile"].files })
}
