package com.tracel.platform.common.command.preset

import com.tracel.engine.common.io.Chore
import com.tracel.engine.common.io.orLog
import com.tracel.platform.common.Versions
import com.tracel.platform.common.command.flag.ParsedLookupArgs
import com.tracel.platform.common.command.flag.parseLookupArgs
import com.tracel.platform.common.command.tree.AddonFlag
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.text.words
import org.tomlj.Toml
import org.tomlj.TomlTable
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Level

/**
 * Flags kept as `@name`. Without an [owner] they are the whole server's.
 */
public data class Preset(val name: String, val owner: UUID?, val text: String)

/**
 * The presets of a server, in [file].
 */
public class PresetStore(
    private val file: Path,
    private val onUpdated: (version: Int) -> Unit = {},
) {
    private val presets = ConcurrentHashMap<Key, Preset>()

    init {
        runCatching { if (Files.isRegularFile(file)) load() else write() }.orLog(Keeping)
    }

    private data class Key(val owner: UUID?, val name: String)

    private object Keeping : Chore {
        override val what: String = "read or write the presets"
        override val level: Level = Level.WARNING
    }

    /**
     * The preset [name] stands for when [owner] says it: their own, else the server's.
     */
    public fun find(name: String, owner: UUID?): Preset? =
        presets[Key(owner, name.lowercase())] ?: presets[Key(null, name.lowercase())]

    /**
     * What [owner] can use, their own first.
     */
    public fun visibleTo(owner: UUID?): List<Preset> {
        val [shared, mine] = presets.values.filter { it.owner == null || it.owner == owner }.sortedBy { it.name }
            .partition { it.owner == null }
        return mine + shared.filter { preset -> mine.none { it.name == preset.name } }
    }

    /**
     * Keeps [preset], over the one of that name if there is one.
     */
    @Synchronized
    public fun save(preset: Preset) {
        presets[Key(preset.owner, preset.name)] = preset
        persist()
    }

    /**
     * Whether there was one to delete.
     */
    @Synchronized
    public fun delete(name: String, owner: UUID?): Boolean {
        val gone = presets.remove(Key(owner, name)) != null
        if (gone) persist()
        return gone
    }

    /**
     * Hands a preset over. It is refused if [to] already has one of that name.
     */
    @Synchronized
    public fun move(name: String, from: UUID?, to: UUID?): Boolean {
        val moving = presets[Key(from, name)] ?: return false
        if (presets.putIfAbsent(Key(to, name), moving.copy(owner = to)) != null) return false
        presets.remove(Key(from, name))
        persist()
        return true
    }

    private fun load() {
        val name = file.fileName.toString()
        val parsed = Toml.parse(file)
        if (parsed.hasErrors()) {
            Files.copy(file, file.resolveSibling("$name.broken"), StandardCopyOption.REPLACE_EXISTING)
            return
        }
        val version = parsed.getLong("version.version")?.toInt() ?: 0
        val backup = file.resolveSibling("$name.v$version")
        if (version > Versions.Format.PRESETS && !Files.exists(backup)) Files.copy(file, backup)
        parsed.getTable("server")?.let { read(null, it) }
        val players = parsed.getTable("players")
        for (id in players?.keySet().orEmpty()) {
            val owner = runCatching { UUID.fromString(id) }.getOrNull() ?: continue
            players?.getTable(listOf(id))?.let { read(owner, it) }
        }
        if (version < Versions.Format.PRESETS) {
            persist()
            onUpdated(Versions.Format.PRESETS)
        }
    }

    private fun read(owner: UUID?, table: TomlTable) {
        for (name in table.keySet().filter(::validName)) {
            val flags = table.getTable(listOf(name))?.getString("flags") ?: continue
            presets[Key(owner, name)] = Preset(name, owner, words(flags).joinToString(" "))
        }
    }

    private fun persist() = runCatching { write() }.orLog(Keeping)

    private fun write() {
        Files.createDirectories(file.parent)
        val temp = file.resolveSibling(file.fileName.toString() + ".tmp")
        Files.writeString(temp, render())
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun render(): String {
        val sections = presets.values.sortedWith(compareBy({ it.owner?.toString().orEmpty() }, { it.name })).map { (name, owner, text) ->
            val flags = text.replace("\\", "\\\\").replace("\"", "\\\"")
            "[${if (owner == null) "server" else "players.$owner"}.$name]\nflags = \"$flags\""
        }
        val version = "[version]\n$NOTE\nversion = ${Versions.Format.PRESETS}"
        return (listOf(HEADER.trimEnd()) + sections + version).joinToString("\n\n", postfix = "\n")
    }

    companion {
        private const val NOTE = "# Presets version. Don't change this"
        private val HEADER: String = PresetStore::class.java.getResource("/presets.toml")?.readText().orEmpty()
        private val NAME = Regex("""[a-z0-9_-]{1,24}""")

        public fun validName(name: String): Boolean = NAME matches name
    }
}

/**
 * Reads [tokens] like [parseLookupArgs] does, and fills what they leave open from
 * the presets named in them.
 */
public fun PresetStore.parse(tokens: List<String>, caller: Caller, addons: Collection<AddonFlag>): ParsedLookupArgs {
    val now = System.currentTimeMillis()
    fun read(flags: List<String>) = parseLookupArgs(
        tokens = flags,
        nowMillis = now,
        addons = addons,
        caller = caller,
    )

    val [names, typed] = tokens.partition { it.startsWith("@") && it.length > 1 }
    return names.map { it.drop(1).lowercase() }.fold(read(typed)) { args, name ->
        val preset = find(name, caller.uuid)
        if (preset != null) args.filledFrom(read(words(preset.text)))
        else args.copy(errors = args.errors + tr("preset.reason.missing", "name" to name))
    }
}
