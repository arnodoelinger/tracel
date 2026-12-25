plugins {
    id("tracel.kotlin-conventions") apply false
    kotlin("jvm") version "2.5.0"
}

subprojects {
    group = rootProject.group
    version = rootProject.version
}
dependencies {
    testImplementation(kotlin("test"))
}
kotlin {
    jvmToolchain(8)
}