plugins {
    id("tracel.kotlin-conventions")
    alias(libs.plugins.ksp)
}

dependencies {
    implementation(project(":model"))
    implementation(project(":engine"))
    implementation(project(":platform:common"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.caffeine)
    implementation(libs.zstd)
    ksp(project(":codegen"))

    compileOnly(libs.fastutil)

    testImplementation(libs.fastutil)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.hdrhistogram)
    testImplementation(libs.lincheck)
    testImplementation(testFixtures(project(":tests")))
}

tasks.test {
    maxHeapSize = "3g"
}
