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

tasks.register("fabric") {
    group = "build"
    description = "Builds the Fabric mod for every Minecraft in versions.json."
    dependsOn(subprojects.filter { it.name.startsWith("fabric-") }.map { "${it.path}:shadowJar" })
}
