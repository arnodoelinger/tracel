plugins {
    id("tracel.pure-kotlin")
    alias(libs.plugins.atomicfu)
}

dependencies {
    api(project(":annotations"))
    api(libs.kotlinx.coroutines.core)

    testImplementation(libs.kotlinx.coroutines.test)
}
