plugins {
    id("tracel.pure-kotlin")
}

kotlin {
    compilerOptions {
        optIn.addAll("com.tracel.api.Experimental", "com.tracel.api.Internal")
        optIn.add("kotlin.ExperimentalStdlibApi") // JvmExposeBoxed
    }
}

// Every Minecraft server brings these along
val game = listOf(
    libs.brigadier,
    libs.adventure.api,
    libs.adventure.minimessage,
    libs.adventure.plain,
    libs.gson,
)

dependencies {
    api(project(":api"))
    api(project(":engine"))
    api(libs.kotlinx.coroutines.core)
    api(libs.caffeine)
    implementation(libs.tomlj)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(testFixtures(project(":engine")))
    for (library in game) {
        compileOnly(library)
        testImplementation(library)
    }
}
