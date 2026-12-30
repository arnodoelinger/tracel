plugins {
    `kotlin-dsl`
}

dependencies {
    implementation(libs.build.kotlin.gradle.plugin)
    implementation(libs.build.dokka.gradle.plugin)
    implementation(libs.build.maven.publish.plugin)
}
