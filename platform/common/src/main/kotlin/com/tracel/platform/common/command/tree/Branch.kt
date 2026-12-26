package com.tracel.platform.common.command.tree

import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.text.words
import net.kyori.adventure.text.Component

/**
 * What an argument takes.
 */
public enum class Takes {
    WORD,
    TEXT,
    THE_REST,
    NUMBER,
    JOB,
}

/**
 * One run of a command: who ran it and what they typed.
 */
public class Call(public val caller: Caller, private val typed: Map<String, Any>) {
    public fun text(name: String): String = typed.getValue(name) as String

    public fun number(name: String): Int = typed.getValue(name) as Int

    public fun long(name: String): Long = typed.getValue(name) as Long

    public fun words(name: String): List<String> = words(typed[name] as String?)
}

/**
 * A word of a command, or an argument if it [takes] one, with all that may follow it.
 *
 * Commands are described with these and know nothing of the game's own command
 * library, see [brigadier].
 */
public class Branch internal constructor(
    public val name: String,
    internal val tooltip: Component? = null,
    internal val permission: Permission? = null,
    internal val takes: Takes? = null,
    internal val suggest: ((caller: Caller, typed: String) -> List<Suggestion>)? = null,
    internal val open: () -> Boolean = { true },
) {
    internal val children: List<Branch>; field = ArrayList<Branch>()
    internal var work: ((Call) -> Unit)? = null; private set

    /**
     * The next word, with the tooltip `command.<key>`. It is there only while [open] says so.
     */
    public fun word(
        name: String,
        key: String,
        open: () -> Boolean = { true },
        build: Branch.() -> Unit,
    ) {
        children += Branch(name, tr("command.$key"), open = open).apply(build)
    }

    /**
     * An argument, completed by [suggest].
     */
    public fun argument(
        name: String,
        takes: Takes,
        suggest: ((caller: Caller, typed: String) -> List<Suggestion>)? = null,
        build: Branch.() -> Unit,
    ) {
        children += Branch(
            name = name,
            takes = takes,
            suggest = suggest,
        ).apply(build)
    }

    /**
     * What happens when the command ends here.
     */
    public fun run(work: (Call) -> Unit) {
        this.work = work
    }

    internal fun visible(may: (Permission) -> Boolean): Boolean = open() && (permission == null || may(permission))

    internal fun at(path: List<String>): Branch? =
        path.fold(this as Branch?) { branch, name -> branch?.children?.firstOrNull { it.name == name } }

    internal operator fun plusAssign(child: Branch) {
        children += child
    }
}

/**
 * A command right under `/tracel`, for whoever has [permission].
 */
public fun command(
    name: String,
    permission: Permission? = null,
    build: Branch.() -> Unit,
): Branch = Branch(name, tr("command.$name"), permission).apply(build)
