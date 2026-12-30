plugins {
    id("tracel.pure-kotlin")
    id("tracel.api-docs")
    `maven-publish`
}

kotlin {
    compilerOptions {
        optIn.add("com.tracel.api.Experimental")
    }
}

java {
    withSourcesJar()
}

dependencies {
    api(project(":api"))
    compileOnly(libs.paper.api)
    compileOnly(libs.kotlinx.coroutines.core)
}

publishing {
    publications {
        create<MavenPublication>("api") {
            artifactId = "tracel-api-paper"
            from(components["java"])
            pom {
                name.set("Tracel API for Paper")
                description.set("Tracel API with the blocks, players and items of Paper.")
            }
        }
    }
}
