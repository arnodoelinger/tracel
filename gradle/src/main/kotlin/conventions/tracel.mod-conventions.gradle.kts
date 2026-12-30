import support.chisel.ChiselSources
import support.minecraft.MinecraftVersions

plugins {
    id("tracel.kotlin-conventions")
}

private val versions = MinecraftVersions.load(rootProject.file("versions.json"))

val target = versions.of(name, providers.gradleProperty("minecraft").orNull)
extensions.add("target", target)

layout.buildDirectory = layout.projectDirectory.dir("build/${target.name}")

kotlin {
    compilerOptions {
        optIn.addAll("com.tracel.api.Experimental", "com.tracel.api.Internal")
    }
}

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
