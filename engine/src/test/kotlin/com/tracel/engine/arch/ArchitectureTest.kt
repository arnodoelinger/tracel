package com.tracel.engine.arch

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.declaration.KoFunctionDeclaration
import com.lemonappdev.konsist.api.ext.list.withAnnotationOf
import com.lemonappdev.konsist.api.provider.KoAnnotationProvider
import com.lemonappdev.konsist.api.verify.assertFalse
import com.lemonappdev.konsist.api.verify.assertTrue
import com.tracel.annotations.*
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ArchitectureTest {
    private fun sourceFiles() = Konsist.scopeFromProject()
        .files
        .filterNot { it.name == "ArchitectureTest" }

    private fun engineScope() = Konsist.scopeFromProduction("engine")

    @Test
    fun `no code touches BukkitScheduler`() {
        sourceFiles().assertFalse(testName = "no BukkitScheduler") { file ->
            file.text.contains("BukkitScheduler") || file.text.contains("getScheduler()")
        }
    }

    @Test
    fun `no code blocks a thread with runBlocking`() {
        sourceFiles()
            .filterNot { it.name == "CrashHarness" }
            .assertFalse(testName = "no runBlocking") { file -> file.text.contains("runBlocking") }
    }

    @Test
    fun `no plugin code waits on a future or sleeps a thread`() {
        platformFiles()
            .assertFalse(testName = "no blocking waits in plugin") { file ->
                file.text.contains("Thread.sleep") ||
                        file.text.contains(".getNow(") ||
                        Regex("""\bfutures?\.get\(""").containsMatchIn(file.text) ||
                        file.text.contains("CountDownLatch")
            }
    }

    @Test
    fun `everything public in the api is unstable or internal`() {
        val api = Konsist.scopeFromModule("api")
        val stability = setOf("Unstable", "Internal")
        val declarations = (api.classes(includeNested = false) + api.interfaces(includeNested = false) +
                api.objects(includeNested = false) + api.functions(includeNested = false) +
                api.properties(includeNested = false))
            .filter { it.path.contains("/src/main/") }
            .filter { it.hasPublicOrDefaultModifier }
            .filterNot { it.name in stability }
        check(declarations.isNotEmpty()) { "no declarations in the api module; the filter is wrong" }
        declarations.assertTrue(testName = "api declarations are marked") { declaration ->
            declaration.annotations.any { it.name in stability }
        }
    }

    @Test
    fun `capture listeners do not open a unit of work on the event thread`() {
        val handlers = Konsist.scopeFromModule("platform/paper")
            .files
            .filter { it.path.contains("/listener/") }
            .flatMap { it.functions() }
            .filter { it.annotations.any { annotation -> annotation.name == "Observes" } }
        check(handlers.isNotEmpty()) { "no @Observes handlers in plugin/listener — the filter is wrong" }
        handlers.assertFalse(testName = "no inline unit of work in an event handler") { function ->
            function.text.contains("atomically") && !function.text.contains("launch")
        }
    }

    @Test
    fun `engine never claims REGION`() {
        engineScope()
            .classes()
            .withAnnotationOf(RunsOn::class)
            .assertFalse(testName = "no REGION in engine") { klass ->
                klass.annotations.any { it.text.contains("REGION") }
            }
        engineScope()
            .functions()
            .withAnnotationOf(RunsOn::class)
            .assertFalse(testName = "no REGION functions in engine") { function ->
                function.annotations.any { it.text.contains("REGION") }
            }
    }

    @Test
    fun `REGION code never waits for storage`() {
        val storageOnly = functionsOn("STORAGE").filter { "/storage/src/main/" in it.path }.map { it.name }.toSet()
        check(storageOnly.isNotEmpty()) { "no @RunsOn(STORAGE) functions; the filter is wrong" }
        val opens = Regex("""\b(atomically|batched|storage\.(read|write))\b""")
        val calls = Regex("""\b(${storageOnly.joinToString("|")})\(""")
        val region = functionsOn("REGION")
        check(region.isNotEmpty()) { "no @RunsOn(REGION) functions; the filter is wrong" }
        region.assertFalse(testName = "REGION waits for storage") { function ->
            val code = codeOf(function.text)
            opens.containsMatchIn(code) && "launch" !in code || calls.containsMatchIn(code)
        }
    }

    @Test
    fun `REGION code in storage takes no lock`() {
        functionsOn("REGION")
            .filter { "/storage/src/main/" in it.path }
            .also { check(it.isNotEmpty()) { "no capture path in storage; the filter is wrong" } }
            .assertFalse(testName = "REGION takes a lock") { takesLock(it.text) }
    }

    @Test
    fun `SingleWriter types take no lock of their own`() {
        val types = Konsist.scopeFromProduction().classes().withAnnotationOf(SingleWriter::class)
        check(types.isNotEmpty()) { "no @SingleWriter classes; the filter is wrong" }
        types.assertFalse(testName = "@SingleWriter takes a lock") { takesLock(it.text) }
    }

    @Test
    fun `Locked bodies are called only by their generated twins`() {
        val main = Konsist.scopeFromProduction()
        val bodies = main.functions(includeNested = true).withAnnotationOf(Locked::class).map { it.name }.toSet()
        assertTrue(bodies.isNotEmpty())
        val named = Regex("""(?<!\bfun )(?<!> )\b(${bodies.joinToString("|")})\b""")
        main.files
            .filter { "/build/" !in it.path }
            .assertFalse(testName = "@Locked body called without its lock") { named.containsMatchIn(codeOf(it.text)) }
    }

    @Test
    fun `enums read back by their place are Stored and pinned`() {
        val read = Regex("""\b([A-Z]\w+)\.entries(\[|\.getOrNull\()|\benum\(([A-Z]\w+)\.entries\)""")
        val used = Konsist.scopeFromProduction().files
            .filter { "/storage/src/main/" in it.path }
            .flatMap { read.findAll(codeOf(it.text)).map { found -> found.groupValues[1] + found.groupValues[3] } }
            .filter { it.isNotEmpty() }
            .toSet()
        check(used.isNotEmpty()) { "no enum is read by its place; the filter is wrong" }
        val stored = Konsist.scopeFromProduction().classes().withAnnotationOf(Stored::class).map { it.name }.toSet()
        assertEquals(emptySet<String>(), used - stored, "read from disk by place, but not @Stored")
        val goldens = Konsist.scopeFromProject().files.single { it.name == "CodecGoldensTest" }.text
        assertEquals(emptyList<String>(), stored.filter { "$it.entries to " !in goldens }, "@Stored, but CodecGoldensTest does not pin it")
    }

    @Test
    fun `engine knows no game`() {
        val game = Regex(
            """minecraft|bukkit|folia|spigot|vanilla|\bnbt\b|chest|piston|painting|item_frame|falling_block|lava""",
            RegexOption.IGNORE_CASE,
        )
        engineScope().files.assertFalse(testName = "engine mentions a game") { game.containsMatchIn(it.text) }
    }

    @Test
    fun `platforms reach storage only where they are wired together`() {
        platformFiles()
            .filterNot { Regex("/com/tracel/platform/(paper|fabric)/startup/").containsMatchIn(it.path) }
            .assertFalse(testName = "plugin code outside startup imports storage") {
                Regex("""^import com\.tracel\.storage\.""", RegexOption.MULTILINE).containsMatchIn(it.text)
            }
    }

    private fun platformFiles() = Konsist.scopeFromProduction().files.filter { "/platform/" in it.path && "/src/main/" in it.path }

    private fun functionsOn(thread: String): List<KoFunctionDeclaration> {
        val main = Konsist.scopeFromProduction()
        val on = { it: KoAnnotationProvider -> it.annotations.any { a -> a.name == "RunsOn" && a.text.contains(thread) } }
        return main.functions().filter(on) + main.classes().filter(on).flatMap { it.functions() }
    }

    private fun takesLock(text: String) =
        Regex("""\bwithLock\b|\bsynchronized\(|@Synchronized|@Locked|\.lock\(\)""").containsMatchIn(codeOf(text))

    private fun codeOf(text: String): String =
        text.replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "").replace(Regex("""//.*"""), "")
}
