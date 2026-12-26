plugins {
    id("tracel.mod-conventions")
    id("net.fabricmc.fabric-loom")
    alias(libs.plugins.shadow)
}

// What goes into the jar. The game, the loader and Fabric API are there already
val bundled: Configuration by configurations.creating

// What other mods see too, through the API: jars in the jar, so that Fabric picks one of each for all mods
val shared: Configuration by configurations.creating
configurations.implementation { extendsFrom(bundled, shared) }

dependencies {
    minecraft("com.mojang:minecraft:${target.get("minecraft")}")
    implementation("net.fabricmc:fabric-loader:${target.get("fabric.loader")}")
    implementation("net.fabricmc.fabric-api:fabric-api:${target.get("fabric.api")}")

    bundled(project(":api"))
    bundled(project(path.replace(":platform:mod:fabric", ":api-mod"))) { isTransitive = false }
    bundled(project(path.replace(":platform:mod:fabric", ":platform:mod:common"))) { isTransitive = false }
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

// Fabric takes only what is named, so everything they bring along is named too
val nested = shared.incoming.artifactView { }.artifacts
configurations.named("include") {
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
            "minecraft" to target.get("fabric.minecraft"),
        )
        inputs.properties(props)
        val nestedJars = files(named("processIncludeJars"))
        inputs.files(nestedJars)
        filesMatching("fabric.mod.json") {
            val jars = nestedJars.asFileTree.files.map { it.name }.sorted()
            expand(props + ("jars" to jars.joinToString(",\n    ") { """{ "file": "META-INF/jars/$it" }""" }))
        }
    }

    shadowJar {
        archiveBaseName.set("Tracel-Fabric")
        archiveVersion.set("${target.name}-${project.version}")
        archiveClassifier.set("")
        destinationDirectory = layout.projectDirectory.dir("build/libs")
        configurations = listOf(bundled)
        dependencies {
            for (group in listOf("org.jetbrains.kotlin", "org.jetbrains.kotlinx", "org.jetbrains", "org.jspecify", "net.kyori")) {
                exclude(dependency("$group:.*"))
            }
        }
        from(named("processIncludeJars")) { into("META-INF/jars") }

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
