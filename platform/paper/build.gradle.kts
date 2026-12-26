import io.papermc.hangarpublishplugin.model.Platforms
import xyz.jpenilla.runtask.task.AbstractRun

plugins {
    id("tracel.kotlin-conventions")
    alias(libs.plugins.shadow)
    alias(libs.plugins.run.paper)
    alias(libs.plugins.hangar.publish)
    alias(libs.plugins.ksp)
}

kotlin {
    compilerOptions {
        optIn.addAll("com.tracel.api.Unstable", "com.tracel.api.Internal")
    }
}

dependencies {
    implementation(project(":api"))
    implementation(project(":api-paper"))
    implementation(project(":engine"))
    implementation(project(":platform:common"))
    implementation(project(":platform:game")) { isTransitive = false }
    implementation(project(":storage"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.caffeine)
    implementation(libs.tomlj)
    implementation(libs.bstats)
    ksp(project(":codegen"))

    compileOnly(libs.paper.api)
    compileOnly(project(":platform:game", "minecraftClasses"))
    compileOnly(libs.luckperms.api)
    compileOnly(libs.worldguard.core) { isTransitive = false }
    compileOnly(libs.fawe.core) { exclude(group = "net.kyori") }
    testImplementation(libs.paper.api)
    testImplementation(testFixtures(project(":engine")))
    testImplementation(libs.sqlite.jdbc)
}

tasks {
    shadowJar {
        archiveBaseName.set("Tracel")
        archiveClassifier.set("")

        relocate("com.github.benmanes.caffeine", "com.tracel.shaded.caffeine")
        relocate("org.tomlj", "com.tracel.shaded.tomlj")
        relocate("org.bstats", "com.tracel.shaded.bstats")
        mergeServiceFiles()

        listOf(
            "aix", "freebsd/i386", "linux/arm", "linux/i386", "linux/loongarch64", "linux/mips64",
            "linux/ppc64", "linux/ppc64le", "linux/riscv64", "linux/s390x", "win/x86",
        ).forEach { exclude("$it/**") }
    }

    build {
        dependsOn(shadowJar)
    }

    processResources {
        val props = mapOf("version" to project.version)
        filesMatching("paper-plugin.yml") {
            expand(props)
        }
    }

    withType<AbstractRun>().configureEach {
        jvmArgs("-Dtracel.developer=true")
    }

    runServer {
        minecraftVersion("26.4.1")
        jvmArgs(
            "-Xms128M",
            "-Xmx4G",
            "-XX:+UseG1GC",
        )
    }
}

runPaper {
    folia {
        registerTask()
    }
}

hangarPublish {
    publications.register("plugin") {
        version.set(project.version.toString())
        id.set("Tracel")
        channel.set(providers.environmentVariable("HANGAR_CHANNEL").orElse("Release"))
        changelog.set(providers.environmentVariable("CHANGELOG_FILE").map { file(it).readText() }.orElse(""))
        apiKey.set(providers.environmentVariable("HANGAR_API_TOKEN"))
        platforms {
            register(Platforms.PAPER) {
                url.set("https://github.com/arnodoelinger/tracel/releases/download/v${project.version}/Tracel-${project.version}.jar")
                platformVersions.set(listOf("26.1", "26.1.1", "26.1.2", "26.2", "26.3", "26.4", "26.4.1"))
                dependencies {
                    url("WorldEdit", "https://enginehub.org/worldedit") { required.set(false) }
                    url("FastAsyncWorldEdit", "https://www.spigotmc.org/resources/13932/") { required.set(false) }
                    url("LuckPerms", "https://luckperms.net") { required.set(false) }
                }
            }
        }
    }
}
