import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    kotlin("jvm")
}

private val versions = extensions.getByType<VersionCatalogsExtension>().named("libs")

kotlin {
    jvmToolchain(25)
}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        allWarningsAsErrors.set(true)
        extraWarnings.set(true)
        progressiveMode.set(true)

        freeCompilerArgs.addAll(
            "-Xjsr305=strict",
            "-Xcollection-literals",
            "-Xcompanion-blocks",
            "-Xname-based-destructuring=complete",
            "-Xstrict-equality-for-structural-classes",
            "-Xreturn-value-checker=check",
        )
    }
}

dependencies {
    add("testImplementation", platform(versions.findLibrary("junit-bom").get()))
    add("testImplementation", versions.findLibrary("junit-jupiter").get())
    add("testRuntimeOnly", versions.findLibrary("junit-platform-launcher").get())
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    System.getProperties().forEach { (key, value) ->
        val name = key.toString()
        if (!name.startsWith("tracel.")) return@forEach
        systemProperty(name, value.toString())
        inputs.property(name, value.toString())
    }
    testLogging {
        events("failed")
        showStandardStreams = System.getProperty("tracel.bench") != null
        exceptionFormat = TestExceptionFormat.FULL
    }
}
