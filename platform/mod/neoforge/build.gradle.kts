plugins {
    id("tracel.mod-conventions")
    id("net.neoforged.moddev")
    alias(libs.plugins.shadow)
}

neoForge {
    enable {
        version = target.get("neoforge")
        isDisableRecompilation = true
    }
}

val bundled: Configuration by configurations.creating

val shared: Configuration by configurations.creating
configurations.implementation { extendsFrom(bundled, shared) }

dependencies {
    bundled(project(":api"))
    bundled(project(path.replace(":platform:mod:neoforge", ":api-mod"))) { isTransitive = false }
    bundled(project(path.replace(":platform:mod:neoforge", ":platform:mod:common"))) { isTransitive = false }
    bundled(project(":engine"))
    bundled(project(":platform:common"))
    bundled(project(":platform:game")) { isTransitive = false }
    bundled(project(":storage"))
    shared(kotlin("stdlib", kotlin.coreLibrariesVersion))
    shared(libs.kotlinx.coroutines.core)
    shared(libs.adventure.api)
    shared(libs.adventure.minimessage)
    shared(libs.adventure.plain)
    shared(libs.adventure.gson)
}

for (ours in listOf(bundled, shared)) ours.dependencies.withType<ModuleDependency>().configureEach {
    exclude(group = "org.jspecify")
    exclude(group = "com.google.code.gson")
}

val nested = shared.incoming.artifactView { }.artifacts
configurations.named("jarJar") {
    dependencies.addAllLater(
        nested.resolvedArtifacts.map { all ->
            all.map { it.id.componentIdentifier }.filterIsInstance<ModuleComponentIdentifier>()
                .filter { it.group !in listOf("com.google.code.gson", "org.jetbrains", "org.jspecify") }
                .map { project.dependencies.create("${it.group}:${it.module}:${it.version}") }
        },
    )
}

tasks {
    processResources {
        val props = mapOf(
            "version" to project.version,
            "minecraft" to target.get("neoforge.minecraft"),
        )
        inputs.properties(props)
        filesMatching("META-INF/neoforge.mods.toml") { expand(props) }
    }

    shadowJar {
        archiveBaseName.set("Tracel-NeoForge")
        archiveVersion.set("${target.name}-${project.version}")
        archiveClassifier.set("")
        destinationDirectory = layout.projectDirectory.dir("build/libs")
        configurations = listOf(bundled)
        dependencies {
            for (group in listOf("org.jetbrains.kotlin", "org.jetbrains.kotlinx", "org.jetbrains", "org.jspecify", "net.kyori")) {
                exclude(dependency("$group:.*"))
            }
        }
        from(named("jarJar"))

        relocate("com.github.benmanes.caffeine", "com.tracel.shaded.caffeine")
        relocate("org.tomlj", "com.tracel.shaded.tomlj")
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
