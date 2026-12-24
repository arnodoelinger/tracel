plugins {
    id("tracel.pure-kotlin")
    id("java-test-fixtures")
}

dependencies {
    api(project(":engine"))
    api(libs.kotlinx.coroutines.test)
    api(libs.konsist)
    api(libs.hdrhistogram)

    testFixturesImplementation(libs.kotlinx.collections.immutable)
}

tasks.test {
    inputs.files(
        rootProject.layout.projectDirectory.asFileTree.matching {
            include("*/src/**/*.kt", "platform/*/src/**/*.kt")
            exclude("**/build/**")
        }
    ).withPropertyName("projectSources").withPathSensitivity(PathSensitivity.RELATIVE)
}
