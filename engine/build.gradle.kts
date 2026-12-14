plugins {
    id("tracel.pure-kotlin")
    alias(libs.plugins.atomicfu)
}

dependencies {
    api(project(":model"))
    api(project(":platform:common"))

    testImplementation(libs.kotlinx.coroutines.test)
}
