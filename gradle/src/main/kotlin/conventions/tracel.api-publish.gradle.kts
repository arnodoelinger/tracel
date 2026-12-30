import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.KotlinJvm

plugins {
    id("tracel.api-docs")
    id("com.vanniktech.maven.publish")
}

mavenPublishing {
    configure(KotlinJvm(javadocJar = JavadocJar.Dokka("dokkaGeneratePublicationHtml")))
    publishToMavenCentral(automaticRelease = true)
    if (providers.gradleProperty("signingInMemoryKey").isPresent) signAllPublications()

    coordinates("com.arnodoelinger", "tracel-$name", version.toString())

    pom {
        url.set("https://github.com/arnodoelinger/tracel")
        licenses {
            license {
                name.set("LGPL-3.0 License")
                url.set("https://www.gnu.org/licenses/lgpl-3.0.html")
            }
        }
        developers {
            developer {
                id.set("arnodoelinger")
                name.set("Arno Dölinger")
            }
        }
        scm {
            url.set("https://github.com/arnodoelinger/tracel")
            connection.set("scm:git:https://github.com/arnodoelinger/tracel.git")
            developerConnection.set("scm:git:ssh://git@github.com/arnodoelinger/tracel.git")
        }
    }
}
