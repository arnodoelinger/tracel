plugins {
    id("tracel.pure-kotlin")
}

dependencies {
    api(project(":engine"))
    api(libs.kotlinx.coroutines.core)
}
