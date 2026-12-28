package com.tracel.platform.common.config

import com.tracel.engine.common.io.messageOrName
import org.tomlj.Toml
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.*
import java.util.logging.Logger

private const val SECTION = "version"

private const val KEY = "version"

/**
 * Brings a TOML file a person edits up to date with the build that reads it,
 * without touching what they wrote: their values, comments, and order stay
 * as they are, new options are added, renamed ones are renamed.
 */
public object TomlMigrator {
    /**
     * The version [text] says it is, `0` if it says none, or `null` if it is
     * not TOML that can be read.
     */
    public fun versionOf(text: String): Int? {
        val parsed = Toml.parse(text)
        if (parsed.hasErrors()) return null
        return parsed.getLong("$SECTION.$KEY")?.toInt() ?: 0
    }

    /**
     * [text] brought to [current] by the [steps] after the version it is at;
     * unchanged if it is there or past it.
     */
    public fun migrate(text: String, current: Int, steps: List<FileStep>): Migrated {
        val from = versionOf(text) ?: return Migrated(text, 0, 0)
        if (from >= current) return Migrated(text, from, from)

        val newline = if (text.contains("\r\n")) "\r\n" else "\n"
        val lines = text.lines().toMutableList()
        for (step in steps.filter { it.to in (from + 1)..current }.sortedBy { it.to }) {
            for (change in step.changes) when (change) {
                is Change.AddKey -> addKey(lines, change)
                is Change.AddNote -> addNote(lines, change)
                is Change.DropNote -> dropNote(lines, change)
                is Change.ListToSections -> listToSections(lines, change)
                is Change.RenameKey -> renameKey(lines, change)
                is Change.NewDefault -> newDefault(lines, change)
                is Change.Reword -> reword(lines, change)
            }
        }
        stamp(lines, current)
        return Migrated(lines.joinToString(newline), from, current)
    }

    /**
     * Migrates [file] in place and says so in one line. A file newer than
     * [current] is left alone with a warning: what it has that this build
     * does not know is ignored.
     */
    public fun migrateFile(file: Path, current: Int, steps: List<FileStep>, log: Logger, announce: Boolean = true) {
        if (!Files.isRegularFile(file)) return
        val name = file.fileName
        try {
            val migrated = migrate(Files.readString(file), current, steps)
            if (!migrated.changed) {
                if (migrated.from > current) {
                    log.warning("$name is version ${migrated.from}, newer than the $current this Tracel reads. Unknown settings are ignored.")
                }
                return
            }
            val temp = file.resolveSibling("$name.tmp")
            Files.writeString(temp, migrated.text)
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING)
            if (announce) log.info("Updated $name to version ${migrated.to}.")
        } catch (failure: java.io.IOException) {
            log.warning("Could not update $name (${failure.messageOrName()}).")
        }
    }

    private fun addKey(lines: MutableList<String>, change: Change.AddKey) {
        val header = sectionAt(lines, change.section)
        if (header < 0) {
            val above = change.before?.let { sectionAt(lines, it) }?.takeIf { it >= 0 }
                ?: sectionAt(lines, SECTION).takeIf { it >= 0 } ?: run {
                while (lines.isNotEmpty() && lines.last().isBlank()) lines.removeLast()
                lines.size
            }
            val block = buildList {
                addAll(listOf("[${change.section}]"))
                addAll(change.comment)
                add("${change.key} = ${change.literal}")
            }
            if (above == lines.size) {
                if (lines.isNotEmpty()) lines += ""
                lines += block
                lines += ""
            } else {
                lines.addAll(above, block + "")
            }
            return
        }
        val end = sectionEnd(lines, header)
        if ((header + 1 until end).any { keyOf(lines[it]) == change.key }) return
        val block = change.comment + "${change.key} = ${change.literal}"
        var next = change.beforeKey?.let { key -> (header + 1 until end).firstOrNull { keyOf(lines[it]) == key } } ?: -1
        if (next >= 0) {
            while (next > header + 1 && lines[next - 1].trim().startsWith("#")) next--
            lines.addAll(next, if (change.comment.isEmpty()) block else block + "")
            return
        }
        lines.addAll(contentEnd(lines, header), if (change.comment.isEmpty()) block else listOf("") + block)
    }

    private fun addNote(lines: MutableList<String>, change: Change.AddNote) {
        val header = sectionAt(lines, change.section)
        if (header < 0 || change.lines.first() in lines) return
        lines.addAll(contentEnd(lines, header), listOf("") + change.lines)
    }

    private fun dropNote(lines: MutableList<String>, change: Change.DropNote) {
        val at = Collections.indexOfSubList(lines, change.lines)
        if (at < 0) return
        val first = if (at > 0 && lines[at - 1].isBlank()) at - 1 else at
        lines.subList(first, at + change.lines.size).clear()
    }

    private fun contentEnd(lines: List<String>, header: Int): Int {
        var at = sectionEnd(lines, header)
        while (at > header + 1 && lines[at - 1].isBlank()) at--
        return at
    }

    private fun listToSections(lines: MutableList<String>, change: Change.ListToSections) {
        val header = sectionAt(lines, change.section)
        if (header < 0) return
        val at = (header + 1 until sectionEnd(lines, header)).firstOrNull { keyOf(lines[it]) == change.key } ?: return
        val last = (at until lines.size).firstOrNull { ']' in lines[it].substringBefore('#') } ?: return
        val names = Toml.parse(lines.subList(at, last + 1).joinToString("\n")).getArray(change.key)?.toList().orEmpty()
        var first = at
        while (first > header + 1 && lines[first - 1].trim().startsWith("#")) first--
        if (lines[first - 1].isBlank()) first--
        lines.subList(first, last + 1).clear()
        val sections = names.flatMap { listOf("", "[${Toml.joinKeyPath(listOf(change.section, it.toString()))}]", change.line) }
        lines.addAll(contentEnd(lines, header), sections)
    }

    private fun newDefault(lines: MutableList<String>, change: Change.NewDefault) {
        val header = sectionAt(lines, change.section)
        if (header < 0) return
        val at = (header + 1 until sectionEnd(lines, header)).firstOrNull { keyOf(lines[it]) == change.key } ?: return
        if (lines[at].substringAfter('=').trim() != change.from) return
        lines[at] = "${lines[at].substringBefore('=')}= ${change.to}"
    }

    private fun reword(lines: MutableList<String>, change: Change.Reword) {
        val header = sectionAt(lines, change.section)
        if (header < 0) return
        for (i in header + 1 until sectionEnd(lines, header)) if (lines[i] == change.from) lines[i] = change.to
    }

    private fun renameKey(lines: MutableList<String>, change: Change.RenameKey) {
        val header = sectionAt(lines, change.section)
        if (header < 0) return
        val range = header + 1 until sectionEnd(lines, header)
        if (range.any { keyOf(lines[it]) == change.to }) return
        val at = range.firstOrNull { keyOf(lines[it]) == change.from } ?: return
        val line = lines[at]
        val indent = line.length - line.trimStart().length
        lines[at] = line.substring(0, indent) + change.to + line.substring(
            line.indexOf(
                change.from,
                indent
            ) + change.from.length
        )
    }

    private fun stamp(lines: MutableList<String>, current: Int) {
        val header = sectionAt(lines, SECTION)
        if (header < 0) {
            while (lines.isNotEmpty() && lines.last().isBlank()) lines.removeLast()
            if (lines.isNotEmpty()) lines += ""
            lines += "[$SECTION]"
            lines += FileVersions.NOTE
            lines += "$KEY = $current"
            lines += ""
            return
        }
        val range = header + 1 until sectionEnd(lines, header)
        val at = range.firstOrNull { keyOf(lines[it]) == KEY }
        if (at != null) lines[at] = "$KEY = $current" else lines.add(header + 1, "$KEY = $current")
    }

    private fun sectionAt(lines: List<String>, name: String): Int = lines.indexOfFirst { it.trim() == "[$name]" }

    private fun sectionEnd(lines: List<String>, header: Int): Int {
        for (i in header + 1 until lines.size) if (lines[i].trim().startsWith("[")) return i
        return lines.size
    }

    private fun keyOf(line: String): String? {
        val text = line.trim()
        if (text.isEmpty() || text.startsWith("#") || text.startsWith("[")) return null
        return text.substringBefore('=').trim().takeIf { '=' in text }
    }
}

/**
 * What a version of a TOML file changed in the one before it.
 */
public sealed interface Change {
    public class AddKey(
        public val section: String,
        public val key: String,
        public val literal: String,
        public val comment: List<String> = emptyList(),
        public val before: String? = null,
        public val beforeKey: String? = null,
    ) : Change

    public class AddNote(public val section: String, public val lines: List<String>) : Change

    public class DropNote(public val lines: List<String>) : Change

    public class ListToSections(public val section: String, public val key: String, public val line: String) : Change

    public class RenameKey(public val section: String, public val from: String, public val to: String) : Change

    public class NewDefault(public val section: String, public val key: String, public val from: String, public val to: String) : Change

    public class Reword(public val section: String, public val from: String, public val to: String) : Change
}

/**
 * The changes that take a file to version [to] from the one before.
 */
public class FileStep(public val to: Int, public val changes: List<Change>)

/**
 * [text] after migrating: [from] is [to] when nothing was done to it.
 */
public class Migrated(public val text: String, public val from: Int, public val to: Int) {
    public val changed: Boolean get() = from != to
}

/**
 * What the config files changed from one version to the next.
 */
public object FileVersions {
    public val CONFIG_STEPS: List<FileStep> = listOf(
        FileStep(
            to = 2,
            changes = listOf(
                Change.AddKey(
                    "api", "grants", "{}",
                    listOf(
                        "# What other plugins may do through the Tracel API, by plugin name",
                        "# By default, every plugin may do everything, but a plugin listed here may do",
                        "# only what its list names",
                        "# rollback = roll back, preview and undo",
                        "# attribute = change blocks, give items and record events",
                        "# quiet = change the world without logging it",
                        "# e.g., grants = { Arena = [\"attribute\"], Shop = [] }",
                    ),
                    before = "advanced",
                ),
                Change.AddKey(
                    "api", "excuse-slowpokes", "[]",
                    listOf(
                        "# Addons that keep running however slow they are, by addon ID",
                        "# Normally an addon that keeps Tracel waiting over a second, or hangs for five, is",
                        "# thrown out until the next restart; one listed here is only named in the log",
                        "# For when the addon is slow and its author is slower",
                        "# e.g., excuse-slowpokes = [\"backpacks\"]",
                    ),
                ),
                Change.AddKey("logging", "unseen", "true"),
                Change.AddKey("logging", "before-tracel", "true"),
                Change.AddKey(
                    "api", "allow-destructive", "false",
                    listOf(
                        "# Lets plugins purge or replace your history through the API. There is no undoing it",
                    ),
                ),
            ),
        ),
        FileStep(
            to = 3,
            changes = listOf(
                Change.DropNote(
                    listOf(
                        "# Block changes the server never reports: other plugins, datapacks, command blocks",
                        "# Tracel notices them on its own and shows them with a \"?\". Yes, it's possible",
                    ),
                ),
                Change.DropNote(listOf("# Block changes before Tracel was installed")),
                Change.DropNote(listOf("# Blocks changed before Tracel was installed")),
                Change.AddKey(
                    "logging", "ignored-blocks", "[]",
                    listOf(
                        "# What is never recorded: blocks and items by ID, players by name or UUID",
                        "# e.g., ignored-blocks = [\"minecraft:fire\", \"minecraft:short_grass\"]",
                    ),
                ),
                Change.AddKey("logging", "ignored-items", "[]"),
                Change.AddKey("logging", "ignored-players", "[]"),
                Change.AddNote(
                    "logging",
                    listOf(
                        "# To log a world differently, add a section with its name; what it does not set stays as above",
                        "# enabled = false turns logging off there, e.g., for minigame arenas that reset themselves",
                        "#",
                        "# [logging.world_nether]",
                        "# items = false",
                        "#",
                        "# [logging.bedwars]",
                        "# enabled = false",
                    ),
                ),
                Change.ListToSections("logging", "unseen-ignored-worlds", "unseen = false"),
                Change.AddKey(
                    "rollback", "block-confirm-limit", "128000",
                    listOf(
                        "# A rollback or undo that changes more blocks than this asks for confirmation",
                        "# 0 = always ask, \"unlimited\" = never ask",
                    ),
                    beforeKey = "entity-restore-limit",
                ),
                Change.AddKey(
                    "rollback", "undo-depth", "16",
                    listOf("# How many rollbacks each admin can still undo"),
                    beforeKey = "min-tick-time",
                ),
                Change.AddKey(
                    "lookup", "near-radius", "16",
                    listOf("# How far /tracel near looks, in blocks, unless a radius is given"),
                    before = "purge",
                ),
                Change.NewDefault("rollback", "min-tick-time", "\"5ms\"", "\"10ms\""),
                Change.NewDefault("rollback", "max-tick-time", "\"35ms\"", "\"40ms\""),
                Change.Reword(
                    "rollback",
                    "# How long a rollback or undo may run in one tick, e.g., 4ms, 10ms, 20ms",
                    "# How long a rollback or undo may run in one tick, e.g., 30ms, 40ms",
                ),
                Change.NewDefault("paste", "paste-expire", "\"3day\"", "\"3d\""),
                Change.Reword(
                    "paste",
                    "# How long an uploaded paste stays online, e.g., 1day, 3day, 1week",
                    "# How long an uploaded paste stays online, e.g., 1d, 3d, 1w",
                ),
                Change.AddKey(
                    "startup", "developer-mode", "false",
                    listOf(
                        "# Lets a development build start. Such builds may lose history; not for production",
                    ),
                    before = "advanced",
                ),
                Change.AddKey(
                    "startup", "forward-compatibility-mode", "false",
                    listOf(
                        "# Lets Tracel start on a Minecraft newer than it was tested on",
                        "# Usually works fine, only brand-new things may go unrecorded until Tracel is updated",
                    ),
                ),
                Change.AddKey(
                    "advanced", "encryption", "false",
                    listOf(
                        "# Encrypts the history on disk",
                        "# Whoever takes the whole plugin folder takes the key too, unless you move it with key-file",
                    ),
                ),
                Change.AddKey(
                    "advanced", "key-file", "\"\"",
                    listOf(
                        "# Where the key is kept; empty = \"tracel.key\" next to this file",
                        "# Keep a copy somewhere safe: without the key nobody can read the history, not even you",
                        "# To protect the history from theft, keep it on another disk",
                    ),
                ),
                Change.AddKey(
                    "advanced", "mirror", "\"\"",
                    listOf(
                        "# Keeps a second copy of the database in this folder, always up to date; empty = no copy",
                        "# Best on another disk. If the database is lost or damaged, Tracel brings it back from there",
                        "# The key is copied there too, unless you set key-file yourself",
                        "# e.g., mirror = \"/mnt/backup/tracel\"",
                    ),
                ),
            ),
        ),
        FileStep(
            to = 4,
            changes = listOf(
                Change.AddKey("logging", "worldedit", "true", beforeKey = "unseen"),
                Change.AddKey("logging", "positions", "true", beforeKey = "worldedit"),
            ),
        ),
    )

    public const val NOTE: String = "# Config version. Don't change this"
}
