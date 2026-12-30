import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation

plugins {
    id("tracel.pure-kotlin")
    id("tracel.api-publish")
}

kotlin {
    compilerOptions {
        optIn.addAll("com.tracel.api.Experimental", "com.tracel.api.Internal")
    }

    @OptIn(ExperimentalAbiValidation::class)
    abiValidation()
}

dependencies {
    compileOnly(libs.adventure.api)
    compileOnly(libs.kotlinx.coroutines.core)
}

mavenPublishing {
    pom {
        name.set("Tracel API")
        description.set("Public API for integrating with Tracel.")
    }
}
