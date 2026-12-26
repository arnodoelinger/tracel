plugins {
    id("tracel.mod-conventions")
    id("net.fabricmc.fabric-loom")
}

group = "$group.mod"

dependencies {
    minecraft("com.mojang:minecraft:${target.get("minecraft")}")
    // Only for the mixins, both loaders have them
    compileOnly("net.fabricmc:fabric-loader:${target.get("fabric.loader")}")

    implementation(project(":api"))
    implementation(project(path.replace(":platform:mod:common", ":api-mod"))) { isTransitive = false }
    implementation(project(":engine"))
    implementation(project(":platform:common"))
    implementation(project(":storage"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.adventure.api)
    implementation(libs.adventure.minimessage)
    implementation(libs.adventure.plain)
    implementation(libs.adventure.gson)
}
