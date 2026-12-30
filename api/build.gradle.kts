import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation

plugins {
    id("tracel.pure-kotlin")
    id("tracel.api-docs")
    `maven-publish`
}

kotlin {
    compilerOptions {
        optIn.addAll("com.tracel.api.Experimental", "com.tracel.api.Internal")
    }

    @OptIn(ExperimentalAbiValidation::class)
    abiValidation()
}

java {
    withSourcesJar()
}

dependencies {
    compileOnly(libs.adventure.api)
    compileOnly(libs.kotlinx.coroutines.core)
}

publishing {
    publications {
        create<MavenPublication>("api") {
            artifactId = "tracel-api"
            from(components["java"])
            pom {
                name.set("Tracel API")
                description.set("Public API for integrating with Tracel.")
            }
        }
    }
}
