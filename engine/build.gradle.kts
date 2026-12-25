plugins {
    id("tracel.pure-kotlin")
    alias(libs.plugins.atomicfu)
    id("java-test-fixtures")
}

kotlin {
    compilerOptions {
        optIn.add("kotlin.ExperimentalStdlibApi") // JvmExposeBoxed
    }
}

dependencies {
    api(project(":annotations"))
    api(libs.kotlinx.coroutines.core)

    testFixturesApi(libs.kotlinx.coroutines.test)
    testFixturesImplementation(libs.kotlinx.collections.immutable)

    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.konsist)
}

tasks.test {
    inputs.files(
        rootProject.layout.projectDirectory.asFileTree.matching {
            include("*/src/**/*.kt", "platform/*/src/**/*.kt")
            exclude("**/build/**")
        }
    ).withPropertyName("projectSources").withPathSensitivity(PathSensitivity.RELATIVE)
}
