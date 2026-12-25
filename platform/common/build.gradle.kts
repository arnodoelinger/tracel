plugins {
    id("tracel.pure-kotlin")
}

kotlin {
    compilerOptions {
        optIn.addAll("com.tracel.api.Unstable", "com.tracel.api.Internal")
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
    implementation(libs.tomlj)
    for (library in game) {
        compileOnly(library)
        testImplementation(library)
    }
}
