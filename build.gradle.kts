plugins {
    id("tracel.kotlin-conventions") apply false
    kotlin("jvm") version "2.5.0"
}

subprojects {
    group = rootProject.group
    version = rootProject.version
}
dependencies {
    testImplementation(kotlin("test"))
}
kotlin {
    jvmToolchain(8)
}

for ((task, loader) in mapOf("fabric" to "Fabric", "neoforge" to "NeoForge")) tasks.register(task) {
    group = "build"
    description = "Builds the $loader mod for every Minecraft in versions.json."
    dependsOn(subprojects.filter { it.name.startsWith("$task-") }.map { "${it.path}:shadowJar" })
}
