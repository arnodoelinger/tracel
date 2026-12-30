plugins {
    id("tracel.pure-kotlin")
    id("tracel.api-publish")
}

kotlin {
    compilerOptions {
        optIn.add("com.tracel.api.Experimental")
    }
}

dependencies {
    api(project(":api"))
    compileOnly(libs.paper.api)
    compileOnly(libs.kotlinx.coroutines.core)
}

mavenPublishing {
    pom {
        name.set("Tracel API for Paper")
        description.set("Tracel API with the blocks, players and items of Paper.")
    }
}
