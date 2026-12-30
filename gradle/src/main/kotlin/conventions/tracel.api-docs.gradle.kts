plugins {
    id("org.jetbrains.dokka")
}

dokka {
    dokkaSourceSets.configureEach {
        sourceLink {
            localDirectory.set(rootProject.layout.projectDirectory)
            remoteUrl("https://github.com/arnodoelinger/tracel/blob/main")
            remoteLineSuffix.set("#L")
        }

        perPackageOption {
            matchingRegex.set("""com\.tracel\.api\.internal(\..*)?""")
            suppress.set(true)
        }
    }
}
