package com.tracel.tests.arch

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.declaration.KoFunctionDeclaration
import com.lemonappdev.konsist.api.ext.list.modifierprovider.withPublicOrDefaultModifier
import com.lemonappdev.konsist.api.ext.list.withAnnotationOf
import com.lemonappdev.konsist.api.provider.KoAnnotationProvider
import com.lemonappdev.konsist.api.verify.assertFalse
import com.lemonappdev.konsist.api.verify.assertTrue
import com.tracel.annotations.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ArchitectureTest {
    private fun sourceFiles() = Konsist.scopeFromProject()
        .files
        .filterNot { it.name == "ArchitectureTest" }

    private fun engineScope() = Konsist.scopeFromModule("engine")

    private fun domainScope() = Konsist.scopeFromModule("model") + engineScope()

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
    fun `storage never touches Bukkit`() {
        Konsist.scopeFromModule("storage")
            .files
            .assertFalse(testName = "no Bukkit in storage") { file ->
                file.text.contains("org.bukkit") || file.text.contains("io.papermc")
            }
    }

    @Test
    fun `no plugin code waits on a future or sleeps a thread`() {
        Konsist.scopeFromModule("platform/paper")
            .files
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
    fun `Observes functions declare exactly one event parameter`() {
        val observed = Konsist.scopeFromProject()
            .functions()
            .withAnnotationOf(Observes::class)
        check(observed.isNotEmpty()) { "no @Observes functions — the annotation is unused decoration" }
        observed.assertTrue(testName = "single event parameter") { it.parameters.size == 1 }
    }

    @Test
    fun `no handler is registered by reflection any more`() {
        Konsist.scopeFromModule("platform/paper")
            .functions()
            .assertFalse(testName = "no @EventHandler") { function ->
                function.annotations.any { it.name == "EventHandler" }
            }
    }

    @Test
    fun `InMemory ports are SingleWriter STORAGE`() {
        val ports = Konsist.scopeFromProject(moduleName = "tests", sourceSetName = "testFixtures")
            .classes()
            .filter { it.name.startsWith("InMemory") }
        check(ports.isNotEmpty()) { "no InMemory* classes in the test fixtures" }
        ports.assertTrue(testName = "InMemory is @SingleWriter") { it.hasAnnotationOf(SingleWriter::class) }
        ports.assertTrue(testName = "InMemory is @RunsOn(STORAGE)") { klass ->
            klass.hasAnnotationOf(RunsOn::class) &&
                    klass.annotations.any { it.text.contains("STORAGE") }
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
    fun `STORAGE types never mention Bukkit`() {
        engineScope()
            .classes()
            .withAnnotationOf(RunsOn::class)
            .filter { klass -> klass.annotations.any { it.text.contains("STORAGE") } }
            .assertFalse(testName = "STORAGE has no Bukkit") { klass ->
                klass.containingFile.text.contains("org.bukkit") ||
                        klass.containingFile.text.contains("io.papermc")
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

    private fun functionsOn(thread: String): List<KoFunctionDeclaration> {
        val main = Konsist.scopeFromProduction()
        val on = { it: KoAnnotationProvider -> it.annotations.any { a -> a.name == "RunsOn" && a.text.contains(thread) } }
        return main.functions().filter(on) + main.classes().filter(on).flatMap { it.functions() }
    }

    private fun takesLock(text: String) =
        Regex("""\bwithLock\b|\bsynchronized\(|@Synchronized|@Locked|\.lock\(\)""").containsMatchIn(codeOf(text))

    private fun codeOf(text: String): String =
        text.replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "").replace(Regex("""//.*"""), "")

    @Test
    fun `model and engine properties are never var`() {
        domainScope()
            .properties()
            .withPublicOrDefaultModifier()
            .assertFalse(testName = "no var properties") { it.isVar }
    }

    @Test
    fun `model and engine properties are never lateinit`() {
        domainScope()
            .properties()
            .assertFalse(testName = "no lateinit properties") { it.hasLateinitModifier }
    }

    @Test
    fun `model and engine never use the not-null assertion operator`() {
        domainScope()
            .files
            .assertFalse(testName = "no !!") { it.text.contains("!!") }
    }

    @Test
    fun `public functions in model and engine never return a mutable collection type`() {
        domainScope()
            .functions()
            .withPublicOrDefaultModifier()
            .assertFalse(testName = "no mutable return type") { isMutableCollection(it.returnType?.name) }
    }

    @Test
    fun `public function parameters in model and engine never accept a mutable collection type`() {
        domainScope()
            .functions()
            .withPublicOrDefaultModifier()
            .flatMap { it.parameters }
            .assertFalse(testName = "no mutable parameter type") { isMutableCollection(it.type.name) }
    }

    @Test
    fun `public properties in model and engine never expose a mutable collection type`() {
        domainScope()
            .properties()
            .withPublicOrDefaultModifier()
            .assertFalse(testName = "no mutable property type") { isMutableCollection(it.type?.name) }
    }

    // Konsist 1.0 counts arrays and any class with a var as mutable. Arrays are how hot paths stay
    // fast; the rule is about collections someone else can grow behind your back.
    private val mutableCollections = Regex(
        """^(Mutable\w+|ArrayList|LinkedList|HashMap|HashSet|LinkedHashMap|LinkedHashSet|TreeMap|TreeSet|ArrayDeque)(<.*)?\??$""",
    )

    private fun isMutableCollection(type: String?): Boolean = type != null && mutableCollections.matches(type)

    private fun rollbackLayer(layer: String) = Konsist.scopeFromModule("platform/paper")
        .files
        .filter { Regex("""/src/main/kotlin/com/tracel/platform/paper/(bukkit/)?rollback/$layer/""").containsMatchIn(it.path) }

    private fun importsRollback(text: String, vararg layers: String) = layers.any { layer ->
        Regex("""^import com\.tracel\.platform\.paper\.(bukkit\.)?rollback\.$layer\.""", RegexOption.MULTILINE)
            .containsMatchIn(text)
    }

    @Test
    fun `rollback imports no server API`() {
        val server = Regex(
            """^import (static )?(org\.bukkit|io\.papermc|com\.destroystokyo|net\.kyori|co\.aikar)\.""",
            RegexOption.MULTILINE,
        )
        Konsist.scopeFromModule("platform/paper")
            .files
            .filter { "/src/main/kotlin/com/tracel/platform/paper/rollback/" in it.path }
            .assertFalse(testName = "rollback imports the server API") { server.containsMatchIn(it.text) }
    }

    @Test
    fun `rollback structure and material halves never import each other`() {
        rollbackLayer("structure").assertFalse(testName = "structure imports material") {
            importsRollback(
                it.text,
                "material"
            )
        }
        rollbackLayer("material").assertFalse(testName = "material imports structure") {
            importsRollback(
                it.text,
                "structure"
            )
        }
    }

    @Test
    fun `rollback planning results and trace stay out of both halves`() {
        rollbackLayer("planning").assertFalse(testName = "planning imports a half") {
            importsRollback(it.text, "structure", "material")
        }
        (rollbackLayer("result") + rollbackLayer("trace")).assertFalse(testName = "result or trace imports a layer above") {
            importsRollback(it.text, "structure", "material", "planning")
        }
    }

    @Test
    fun `outside rollback only the wiring touches structure and planning`() {
        Konsist.scopeFromModule("platform/paper")
            .files
            .filter { "/src/main/kotlin/" in it.path && "/com/tracel/platform/paper/rollback/" !in it.path }
            .filterNot { "/com/tracel/platform/paper/bukkit/rollback/" in it.path }
            .filterNot { it.name == "TracelStartup" }
            .assertFalse(testName = "rollback internals leak out") { importsRollback(it.text, "structure", "planning") }
    }

    @Test
    fun `model and engine know no game`() {
        val game = Regex(
            """minecraft|bukkit|folia|spigot|vanilla|\bnbt\b|chest|piston|painting|item_frame|falling_block|lava""",
            RegexOption.IGNORE_CASE,
        )
        domainScope().files.assertFalse(testName = "model or engine mentions a game") { game.containsMatchIn(it.text) }
    }

    @Test
    fun `the plugin reaches storage only where it is wired together`() {
        Konsist.scopeFromModule("platform/paper").files
            .filter { "/platform/paper/src/main/kotlin/" in it.path && "/com/tracel/platform/paper/services/startup/" !in it.path }
            .assertFalse(testName = "plugin code outside services/startup imports storage") {
                Regex("""^import com\.tracel\.storage\.""", RegexOption.MULTILINE).containsMatchIn(it.text)
            }
    }

    @Test
    fun `nobody hands the whole plugin around`() {
        // A class says in its constructor what it needs; one object that has everything hides it.
        Konsist.scopeFromModule("platform/paper").classes()
            .filter { "/platform/paper/src/main/kotlin/" in it.path }
            .assertFalse(testName = "a class named like a bag of everything") {
                it.name.endsWith("Services") || it.name.endsWith("Service")
            }
    }

    @Test
    fun `nothing below storage knows about it`() {
        (Konsist.scopeFromModule("model") + Konsist.scopeFromModule("platform/common") + engineScope()).files
            .assertFalse(testName = "a lower layer imports storage") {
                Regex("""^import com\.tracel\.storage\.""", RegexOption.MULTILINE).containsMatchIn(it.text)
            }
    }

    @Test
    fun `the plugin keeps only what needs the game`() {
        // A file that imports neither Bukkit nor other plugin code and says nothing about the game belongs in
        // engine, model or platform. These were found when the rule was written; the list only shrinks.
        val grandfathered = setOf(
        "ActionAliases.kt", "AddonGuard.kt", "AddonsInstalled.kt", "HandlerBinder.kt", "TomlMigrator.kt", "ActionArgument.kt", "ActionFilter.kt", "ActorHolders.kt", "ActorWrites.kt",
        "AddonMethods.kt", "BlockAction.kt", "BlockDetail.kt", "Borrows.kt", "Bytes.kt",
        "Causes.kt", "Checkpoint.kt", "ChunkKeys.kt", "ClickGate.kt", "CommandOrigin.kt", "ConfigEdit.kt",
        "ContainerAction.kt", "CoreProtectDatabase.kt", "CoreProtectLocation.kt", "CoreProtectStream.kt",
        "CoreProtectTables.kt", "DetachedConnection.kt", "DiskMirror.kt", "Durations.kt", "EditGroup.kt",
        "EntityWhereabouts.kt", "ExpiringMap.kt", "ExpiringSet.kt", "ExplosionOrigin.kt", "Failures.kt",
        "FlagCatalog.kt", "FlagGroup.kt", "FlagKind.kt", "FlagProfile.kt", "FlagToken.kt", "Glyphs.kt",
        "GroundWhereabouts.kt", "Hotspot.kt", "ImportTally.kt", "ItemAction.kt", "LegacyCatType.kt",
        "LegacyFrogVariant.kt", "LegacyVillagerProfession.kt", "LegacyVillagerType.kt", "LineKey.kt",
        "LineStack.kt", "LookupFeed.kt", "LookupScope.kt", "LookupSuggestContext.kt", "MaterialDeltas.kt",
        "Outline.kt", "Owned.kt", "Packed.kt", "CommitQueue.kt", "Preset.kt", "Presets.kt",
        "PrivateBin.kt", "PseudoUsers.kt", "PurgeGate.kt", "RefCount.kt", "RegionKeys.kt", "RowWalk.kt",
        "ScopeArgument.kt", "ScopeValue.kt", "SessionAction.kt", "Shelf.kt", "Shutdown.kt", "SignAction.kt",
        "SignGlow.kt", "Skipped.kt", "SourceRow.kt", "SourceTable.kt", "StackGhosts.kt", "Stackable.kt",
        "Standing.kt", "StepLog.kt", "Taken.kt", "TimeExpr.kt", "UndoHulls.kt",
        "Version.kt",
        )
        val server = Regex("""^import (org\.bukkit|io\.papermc|com\.destroystokyo|net\.kyori|com\.sk89q|com\.fastasyncworldedit|net\.luckperms|org\.spigotmc|com\.mojang|net\.minecraft|org\.bstats|com\.tracel\.platform\.paper)""", RegexOption.MULTILINE)
        val game = Regex(
            """minecraft|bukkit|folia|spigot|vanilla|\bnbt\b|chest|piston|painting|item_frame|falling_block|lava|org\.bukkit|io\.papermc""",
            RegexOption.IGNORE_CASE,
        )
        Konsist.scopeFromModule("platform/paper").files
            .filter { "/platform/paper/src/main/kotlin/" in it.path && it.nameWithExtension !in grandfathered }
            .assertFalse(testName = "a plugin file that needs nothing of the game or the plugin") {
                !server.containsMatchIn(it.text) && !game.containsMatchIn(it.text)
            }
    }
}
