plugins {
    id("tracel.pure-kotlin")
    alias(libs.plugins.atomicfu)
}

kotlin {
    compilerOptions {
        optIn.add("kotlin.ExperimentalStdlibApi") // JvmExposeBoxed
    }
}

dependencies {
    api(project(":annotations"))
    api(libs.kotlinx.coroutines.core)

    testImplementation(libs.kotlinx.coroutines.test)
}
